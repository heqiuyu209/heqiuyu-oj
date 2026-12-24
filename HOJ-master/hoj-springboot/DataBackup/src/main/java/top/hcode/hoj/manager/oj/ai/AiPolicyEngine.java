package top.hcode.hoj.manager.oj.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.UserApiTokenManager;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class AiPolicyEngine {
    private static final Logger LOG = LoggerFactory.getLogger(AiPolicyEngine.class);

    @Autowired(required = false) private AiAccessGuard accessGuard;
    @Autowired(required = false) private AiEndpointPolicy endpointPolicy;
    @Autowired(required = false) private AiSharedModelService sharedModelService;
    @Autowired(required = false) private AiCbmPolicyService cbmPolicyService;
    @Autowired(required = false) private UserApiTokenManager tokenManager;
    @Autowired(required = false) private AiPolicyRegistry policyRegistry;
    @Autowired(required = false) private AiTraceService traceService;
    @Autowired(required = false) private StringRedisTemplate redis;

    private static final class IdentityResult {
        final String uid;
        final PolicyDecision denial;

        IdentityResult(String uid, PolicyDecision denial) {
            this.uid = uid;
            this.denial = denial;
        }
    }

    public PolicyDecision evaluate(PolicyRequest req) {
        if (req == null) {
            PolicyDecision d = PolicyDecision.deny("INVALID_REQUEST", "策略请求不能为空", 400);
            recordDecision(null, "CHAT", d);
            return d;
        }
        String scene = req.getScene();
        IdentityResult identity = checkIdentity(req, scene);
        if (identity.denial != null) {
            return identity.denial;
        }
        String uid = identity.uid;

        PolicyDecision contestDenial = checkContestFence(req, uid, scene);
        if (contestDenial != null) {
            return contestDenial;
        }
        PolicyDecision endpointDenial = checkEndpoint(req, uid, scene);
        if (endpointDenial != null) {
            return endpointDenial;
        }
        PolicyDecision quotaDecision = checkQuotaAndRate(req, uid, scene);
        if (quotaDecision != null) {
            return quotaDecision;
        }
        return checkCbmFrequency(req, uid, scene);
    }

    private IdentityResult checkIdentity(PolicyRequest req, String scene) {
        String uid = req.getUid();
        if (req.getMcpTokenHeader() != null) {
            if (tokenManager == null) {
                PolicyDecision d = PolicyDecision.deny("AUTH_CHECK_FAILED", "令牌校验服务不可用", 403);
                recordDecision(uid, scene, d);
                return new IdentityResult(uid, d);
            }
            try {
                UserApiTokenManager.TokenPrincipal principal = tokenManager.authenticate(
                        req.getMcpTokenHeader(), req.isRequireAdminScope(), false);
                return new IdentityResult(principal.uid, null);
            } catch (ObjectiveException e) {
                String code = e.getStatus() == 401 ? "MCP_UNAUTHORIZED" : "MCP_FORBIDDEN";
                PolicyDecision d = PolicyDecision.deny(code, e.getMessage(), e.getStatus());
                recordDecision(uid, scene, d);
                return new IdentityResult(uid, d);
            } catch (RuntimeException e) {
                PolicyDecision d = PolicyDecision.deny("AUTH_CHECK_FAILED", "身份校验异常，默认拦截", 403);
                recordDecision(uid, scene, d);
                return new IdentityResult(uid, d);
            }
        }
        if (uid == null || uid.trim().isEmpty()) {
            PolicyDecision d = PolicyDecision.deny("UNAUTHENTICATED", "请先登录", 401);
            recordDecision(null, scene, d);
            return new IdentityResult(null, d);
        }
        if (accessGuard != null) {
            try {
                accessGuard.requireActiveUser(uid);
            } catch (ObjectiveException e) {
                PolicyDecision d = PolicyDecision.deny("ACCOUNT_DISABLED", e.getMessage(), 403);
                recordDecision(uid, scene, d);
                return new IdentityResult(uid, d);
            } catch (RuntimeException e) {
                PolicyDecision d = PolicyDecision.deny("AUTH_CHECK_FAILED", "身份校验异常，默认拦截", 403);
                recordDecision(uid, scene, d);
                return new IdentityResult(uid, d);
            }
        }
        return new IdentityResult(uid, null);
    }

    private PolicyDecision checkContestFence(PolicyRequest req, String uid, String scene) {
        if (!req.isEnforceContestFence()) {
            return null;
        }
        try {
            boolean globalMode = policyRegistry != null && policyRegistry.isGlobalContestMode();
            boolean userInContest = accessGuard != null && accessGuard.contestBlocked(uid);
            if (globalMode || userInContest) {
                PolicyDecision d = PolicyDecision.deny(
                        "CONTEST_ACTIVE",
                        "你正在参赛或站点已开启赛中熔断，所有 AI 入口暂时停用",
                        403);
                recordDecision(uid, scene, d);
                return d;
            }
            return null;
        } catch (Exception e) {
            PolicyDecision d = PolicyDecision.deny(
                    "CONTEST_CHECK_FAILED",
                    "赛中状态校验异常，默认拦截",
                    403);
            recordDecision(uid, scene, d);
            return d;
        }
    }

    private PolicyDecision checkEndpoint(PolicyRequest req, String uid, String scene) {
        if (req.getEndpointBaseUrl() == null || req.getEndpointBaseUrl().trim().isEmpty() || endpointPolicy == null) {
            return null;
        }
        try {
            endpointPolicy.endpoint(req.getEndpointBaseUrl());
            return null;
        } catch (ObjectiveException e) {
            PolicyDecision d = PolicyDecision.deny("SSRF_BLOCKED", e.getMessage(), e.getStatus());
            recordDecision(uid, scene, d);
            return d;
        }
    }

    private PolicyDecision checkQuotaAndRate(PolicyRequest req, String uid, String scene) {
        if (req.getMcpTokenHeader() != null && !checkMcpTokenRpm(req.getMcpTokenHeader())) {
            PolicyDecision d = PolicyDecision.deny("MCP_RATE_LIMIT", "MCP 令牌请求过于频繁，请稍后再试", 429);
            recordDecision(uid, scene, d);
            return d;
        }
        if (!req.isCheckSharedQuota()) {
            return null;
        }
        boolean fallbackEnabled = policyRegistry == null || policyRegistry.isFallbackToL0Enabled();
        if (req.isUpstreamUnavailable()) {
            if (req.isAllowL0Degrade() && fallbackEnabled) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("degradeTarget", "L0");
                meta.put("cause", "UPSTREAM_TIMEOUT");
                PolicyDecision d = PolicyDecision.degrade(
                        "DEGRADE_L0_TIMEOUT",
                        "上游模型暂时不可用，已自动退化为 L0 确定性规则提示",
                        meta);
                recordDecision(uid, scene, d);
                return d;
            }
            PolicyDecision d = PolicyDecision.deny("UPSTREAM_UNAVAILABLE", "AI 上游服务暂不可用，请稍后重试", 503);
            recordDecision(uid, scene, d);
            return d;
        }
        Map<String, Object> modelRow = req.getModelRow();
        if (modelRow != null && "SHARED".equals(modelRow.get("source"))) {
            int rowLimit = modelRow.get("daily_limit") instanceof Number
                    ? ((Number) modelRow.get("daily_limit")).intValue() : 20;
            int effectiveLimit = policyRegistry != null ? policyRegistry.sharedDailyLimit(rowLimit) : rowLimit;
            if (effectiveLimit > 0 && sharedModelService != null && sharedModelService.usedToday(uid) >= effectiveLimit) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("dailyLimit", effectiveLimit);
                if (req.isAllowL0Degrade() && fallbackEnabled) {
                    meta.put("degradeTarget", "L0");
                    meta.put("cause", "QUOTA_EXCEEDED");
                    PolicyDecision d = PolicyDecision.degrade(
                            "DEGRADE_L0_QUOTA",
                            "公共模型池今日额度已耗尽，已自动退化为 L0 确定性规则提示",
                            meta);
                    recordDecision(uid, scene, d);
                    return d;
                }
                PolicyDecision d = PolicyDecision.deny("QUOTA_EXCEEDED", "今日公共模型池额度已用完", 429, meta);
                recordDecision(uid, scene, d);
                return d;
            }
        }
        return null;
    }

    private PolicyDecision checkCbmFrequency(PolicyRequest req, String uid, String scene) {
        Map<String, Object> allowMeta = new LinkedHashMap<>();
        if (req.isCheckCbmFrequency() && cbmPolicyService != null) {
            AiCbmPolicyService.Policy policy = cbmPolicyService.resolve(uid);
            allowMeta.putAll(policy.toMap());
            if (policy.mutedToday) {
                PolicyDecision d = PolicyDecision.degrade("CBM_MUTED_TODAY", "今日已关闭主动提示", policy.toMap());
                recordDecision(uid, scene, d);
                return d;
            }
            if (req.getCbmFailStreak() != null && req.getCbmFailStreak() < policy.minFailStreak) {
                PolicyDecision d = PolicyDecision.degrade("CBM_STREAK_BELOW_THRESHOLD", "未达到连续失败打扰阈值", policy.toMap());
                recordDecision(uid, scene, d);
                return d;
            }
        }
        return PolicyDecision.allow(allowMeta);
    }

    private boolean checkMcpTokenRpm(String rawHeader) {
        if (redis == null) {
            return true;
        }
        int rpm = policyRegistry != null ? policyRegistry.mcpTokenRpm() : 60;
        String token = UserApiTokenManager.extractRawToken(rawHeader);
        if (token.isEmpty()) {
            return false;
        }
        long epochMinute = System.currentTimeMillis() / 60_000L;
        String key = "ai:mcp:rpm:" + UserApiTokenManager.sha256Hex(token) + ":" + epochMinute;
        try {
            Long count = redis.opsForValue().increment(key, 1L);
            if (count != null && count == 1L) {
                redis.expire(key, 65L, TimeUnit.SECONDS);
            }
            return count == null || count <= rpm;
        } catch (Exception e) {
            LOG.warn("MCP RPM Redis check failed ({})", e.getClass().getSimpleName());
            return true;
        }
    }

    private void recordDecision(String uid, String scene, PolicyDecision decision) {
        if (traceService == null || decision == null || decision.isAllow()) {
            return;
        }
        try {
            String errorCode = decision.isDeny() ? "HTTP_" + decision.httpStatus : "DEGRADED";
            traceService.recordGuard(uid, scene, decision.action.name(), decision.ruleCode, errorCode);
        } catch (Exception e) {
            LOG.warn("Failed to record policy trace ({})", e.getClass().getSimpleName());
        }
    }
}
