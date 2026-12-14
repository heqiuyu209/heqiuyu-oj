package top.hcode.hoj.manager.oj;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.judge.learning.LearningClaimProgress;
import top.hcode.hoj.manager.oj.StudyResumeStore.Snapshot;
import top.hcode.hoj.manager.oj.StudyResumeTargets.Action;
import top.hcode.hoj.manager.oj.StudyResumeTargets.Submission;
import top.hcode.hoj.manager.oj.StudyResumeTargets.Target;
import top.hcode.hoj.manager.oj.StudyResumeTargets.Visibility;
import top.hcode.hoj.manager.oj.ai.AiAccessGuard;

import java.util.Collections;
import java.util.Map;

import static top.hcode.hoj.manager.oj.ai.PlanningData.fields;

@Service
@RequiredArgsConstructor
public class LearningResumeManager {
    private static final Logger LOG = LoggerFactory.getLogger(LearningResumeManager.class);
    private final StudyResumeStore store;
    private final StudyResumeTargets targets;
    private final AiAccessGuard access;
    @Autowired
    private LearningClaimProgress claimProgress;

    public Map<String, Object> resume(String uid, TargetQuery query) {
        access.requirePlanning(uid);
        boolean explicit = query != null && (query.targetKind != null || query.targetId != null);
        if (explicit && (query.targetKind == null || query.targetId == null)) {
            throw new ObjectiveException(400, "请同时提供续学目标类型和编号");
        }
        Snapshot current = store.load(uid);
        if (current == null) {
            LOG.debug("Study resume read has no unambiguous account key");
            return card(null, null, null, false);
        }
        if (!explicit && current.state != StudyResumeStore.ACTIVE && current.state != StudyResumeStore.STALE) {
            return card(null, null, null, false);
        }
        if (!explicit && (current.targetId <= 0
                || (current.kind != StudyResumeTargets.PROBLEM && current.kind != StudyResumeTargets.TASK))) {
            LOG.debug("Study resume read encountered an unsupported saved target");
            return card(null, null, null, false);
        }
        Target target = explicit
                ? targets.selected(uid, query.targetKind, query.targetId)
                : targets.saved(uid, current.kind, current.targetId);
        boolean missing = target.visibility == Visibility.NOT_FOUND;
        boolean stale = !explicit && (missing || current.state == StudyResumeStore.STALE);
        if (!explicit && missing && target.id == null) {
            LOG.debug("Study resume task lost its assignment reference");
        }
        if (!explicit && missing && target.id != null && current.state == StudyResumeStore.ACTIVE) {
            try {
                store.markStale(current);
            } catch (RuntimeException e) {
                LOG.debug("Study resume stale marker could not be recorded", e);
            }
        }

        boolean visible = target.visibility == Visibility.OK && !stale;
        Object targetId = target.kind == StudyResumeTargets.PROBLEM ? Long.valueOf(target.id) : target.id;
        Map<String, Object> targetCard = fields("kind", target.kind, "id", targetId,
                "displayId", visible ? target.displayId : null,
                "title", visible ? target.title : null, "available", target.visibility.name());
        Map<String, Object> lastAction = visible && !explicit && current.lastActionRef != null
                ? fields("ref", current.lastActionRef, "eventAt", current.eventAt) : null;
        Submission submission = target.submission;
        Map<String, Object> liveStatus = visible && submission != null
                ? fields("submitId", submission.id, "status", submission.status, "submitTime", submission.time) : null;
        Map<String, Object> response = card(targetCard, lastAction, liveStatus, stale ? "STALE_TARGET" : false);
        if (visible && target.kind == StudyResumeTargets.PROBLEM && claimProgress != null) {
            response.put("claims", claimProgress.resumeCandidates(uid, target.storageId));
        }
        return response;
    }

    public Map<String, Object> state(String uid) {
        access.requirePlanning(uid);
        Snapshot current = store.load(uid);
        if (current == null) {
            return stateOf(0, 0, 0, 0);
        }
        return stateOf(current.epoch, current.version, current.state, current.lastActionSeq);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> switchTarget(String uid, TargetChange change) {
        access.requirePlanning(uid);
        if (change == null) {
            throw new ObjectiveException(400, "请提供续学目标");
        }
        Snapshot current = requireEpoch(uid, change.resumeEpoch);
        Target target = targets.selected(uid, change.targetKind, change.targetId);
        requireVisible(target);
        if (target.storageId == 0) {
            LOG.warn("Cannot save study resume target without a unique assignment event");
            throw new ObjectiveException(409, "该待办暂时无法保存为续学目标");
        }
        requireWrite(store.switchTo(current, target.kind, target.storageId));
        return stateOf(current.epoch + 1, current.version + 1, StudyResumeStore.ACTIVE, 0);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> clear(String uid, Long epoch) {
        access.requirePlanning(uid);
        Snapshot current = requireEpoch(uid, epoch);
        if (current.epoch == 0) {
            return stateOf(0, 0, 0, 0);
        }
        requireWrite(store.clear(current));
        return stateOf(current.epoch + 1, current.version + 1, StudyResumeStore.CLEARED, 0);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> recordAction(String uid, ActionChange change) {
        access.requirePlanning(uid);
        if (change == null) {
            throw new ObjectiveException(400, "请提供续学动作");
        }
        Snapshot current = requireEpoch(uid, change.resumeEpoch);
        if (current.state != StudyResumeStore.ACTIVE) {
            throw conflict();
        }
        Target target = targets.saved(uid, current.kind, current.targetId);
        requireVisible(target);
        Action action = targets.action(uid, target, change.lastActionRef);
        requireWrite(store.record(current, change.resumeEpoch, action.sequence, action.reference, action.occurredAt));
        return stateOf(current.epoch, current.version + 1, current.state, action.sequence);
    }

    private Snapshot requireEpoch(String uid, Long epoch) {
        if (epoch == null || epoch < 0) {
            throw new ObjectiveException(400, "续学会话编号无效");
        }
        Snapshot current = store.load(uid);
        if (current == null) {
            LOG.warn("Study resume account has no unambiguous numeric key");
            throw new ObjectiveException(409, "当前账号暂时无法保存续学状态");
        }
        if (current.epoch != epoch) {
            throw conflict();
        }
        return current;
    }

    private static void requireWrite(int updated) {
        if (updated != 1) {
            throw conflict();
        }
    }

    private static void requireVisible(Target target) {
        if (target.visibility != Visibility.OK) {
            int status = target.visibility == Visibility.NOT_FOUND ? 404 : 403;
            throw new ObjectiveException(status, "当前目标无法用于续学");
        }
    }

    private static ObjectiveException conflict() {
        return new ObjectiveException(409, "续学状态已更新，请重新查看");
    }

    private static Map<String, Object> stateOf(long epoch, long version, int state, long sequence) {
        return fields("resumeEpoch", epoch, "version", version, "state", state, "lastActionSeq", sequence);
    }

    private static Map<String, Object> card(Map<String, Object> target, Map<String, Object> lastAction,
                                           Map<String, Object> liveStatus, Object degraded) {
        return fields("target", target, "lastAction", lastAction, "liveStatus", liveStatus,
                "claims", Collections.emptyList(), "degraded", degraded);
    }

    public static final class TargetQuery {
        public Integer targetKind;
        public String targetId;
    }

    public static final class TargetChange {
        public Long resumeEpoch;
        public Integer targetKind;
        public String targetId;
    }

    public static final class ActionChange {
        public Long resumeEpoch;
        public String lastActionRef;
    }
}
