package top.hcode.hoj.manager.oj.ai;

import java.util.Map;

/** Request envelope evaluated by AiPolicyEngine's fixed-order pipeline. */
public class PolicyRequest {
    private String scene = "CHAT";
    private String uid;
    private String mcpTokenHeader;
    private boolean requireAdminScope;
    private boolean enforceContestFence = true;
    private String endpointBaseUrl;
    private boolean checkSharedQuota;
    private Map<String, Object> modelRow;
    private boolean upstreamUnavailable;
    private boolean allowL0Degrade;
    private boolean checkCbmFrequency;
    private Integer cbmFailStreak;

    public String getScene() { return scene; }
    public PolicyRequest setScene(String scene) { this.scene = scene == null || scene.trim().isEmpty() ? "CHAT" : scene.trim(); return this; }

    public String getUid() { return uid; }
    public PolicyRequest setUid(String uid) { this.uid = uid; return this; }

    public String getMcpTokenHeader() { return mcpTokenHeader; }
    public PolicyRequest setMcpTokenHeader(String mcpTokenHeader) { this.mcpTokenHeader = mcpTokenHeader; return this; }

    public boolean isRequireAdminScope() { return requireAdminScope; }
    public PolicyRequest setRequireAdminScope(boolean requireAdminScope) { this.requireAdminScope = requireAdminScope; return this; }

    public boolean isEnforceContestFence() { return enforceContestFence; }
    public PolicyRequest setEnforceContestFence(boolean enforceContestFence) { this.enforceContestFence = enforceContestFence; return this; }

    public String getEndpointBaseUrl() { return endpointBaseUrl; }
    public PolicyRequest setEndpointBaseUrl(String endpointBaseUrl) { this.endpointBaseUrl = endpointBaseUrl; return this; }

    public boolean isCheckSharedQuota() { return checkSharedQuota; }
    public PolicyRequest setCheckSharedQuota(boolean checkSharedQuota) { this.checkSharedQuota = checkSharedQuota; return this; }

    public Map<String, Object> getModelRow() { return modelRow; }
    public PolicyRequest setModelRow(Map<String, Object> modelRow) { this.modelRow = modelRow; return this; }

    public boolean isUpstreamUnavailable() { return upstreamUnavailable; }
    public PolicyRequest setUpstreamUnavailable(boolean upstreamUnavailable) { this.upstreamUnavailable = upstreamUnavailable; return this; }

    public boolean isAllowL0Degrade() { return allowL0Degrade; }
    public PolicyRequest setAllowL0Degrade(boolean allowL0Degrade) { this.allowL0Degrade = allowL0Degrade; return this; }

    public boolean isCheckCbmFrequency() { return checkCbmFrequency; }
    public PolicyRequest setCheckCbmFrequency(boolean checkCbmFrequency) { this.checkCbmFrequency = checkCbmFrequency; return this; }

    public Integer getCbmFailStreak() { return cbmFailStreak; }
    public PolicyRequest setCbmFailStreak(Integer cbmFailStreak) { this.cbmFailStreak = cbmFailStreak; return this; }
}
