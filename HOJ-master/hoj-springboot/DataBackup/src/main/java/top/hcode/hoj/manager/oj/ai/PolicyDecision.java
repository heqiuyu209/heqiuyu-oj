package top.hcode.hoj.manager.oj.ai;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Unified decision object returned by AiPolicyEngine. */
public final class PolicyDecision {
    public enum Action {
        ALLOW,
        DENY,
        DEGRADE
    }

    public final Action action;
    public final String ruleCode;
    public final String reason;
    public final int httpStatus;
    public final Map<String, Object> metadata;

    private PolicyDecision(Action action, String ruleCode, String reason, int httpStatus, Map<String, Object> metadata) {
        this.action = action;
        this.ruleCode = ruleCode;
        this.reason = reason;
        this.httpStatus = httpStatus;
        this.metadata = metadata == null || metadata.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }

    public static PolicyDecision allow() {
        return new PolicyDecision(Action.ALLOW, null, null, 200, null);
    }

    public static PolicyDecision allow(Map<String, Object> metadata) {
        return new PolicyDecision(Action.ALLOW, null, null, 200, metadata);
    }

    public static PolicyDecision deny(String ruleCode, String reason, int httpStatus) {
        return new PolicyDecision(Action.DENY, ruleCode, reason, httpStatus, null);
    }

    public static PolicyDecision deny(String ruleCode, String reason, int httpStatus, Map<String, Object> metadata) {
        return new PolicyDecision(Action.DENY, ruleCode, reason, httpStatus, metadata);
    }

    public static PolicyDecision degrade(String ruleCode, String reason, Map<String, Object> metadata) {
        return new PolicyDecision(Action.DEGRADE, ruleCode, reason, 200, metadata);
    }

    public boolean isAllow() {
        return action == Action.ALLOW;
    }

    public boolean isDeny() {
        return action == Action.DENY;
    }

    public boolean isDegrade() {
        return action == Action.DEGRADE;
    }
}
