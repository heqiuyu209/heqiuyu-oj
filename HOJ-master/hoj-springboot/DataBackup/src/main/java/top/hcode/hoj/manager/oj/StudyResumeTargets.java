package top.hcode.hoj.manager.oj;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

import static top.hcode.hoj.manager.oj.StudyResumeStore.readTime;

@Repository
@RequiredArgsConstructor
public class StudyResumeTargets {
    static final int PROBLEM = 1;
    static final int TASK = 2;
    private static final Pattern TASK_ID = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern NUMBER_ID = Pattern.compile("[0-9]{1,19}");
    private static final String PRACTICE = " AND j.cid=0 AND j.gid IS NULL AND j.paper_run_id IS NULL "
            + "AND COALESCE(j.judger,'')<>'CodeforcesSync'";
    private static final String PROBLEM_VISIBILITY =
            "WHEN p.id IS NULL THEN 'NOT_FOUND' WHEN COALESCE(p.auth,0)<>1 THEN 'NO_AUTH' "
            + "WHEN p.gid IS NOT NULL OR COALESCE(p.is_group,0)=1 THEN 'GROUP_ONLY' ELSE 'OK' END";
    private static final String LATEST_PRACTICE = " ORDER BY j.submit_time DESC,j.submit_id DESC LIMIT 1";
    static final String LATEST_PROBLEM_SUBMISSION = "SELECT j.pid,j.submit_id,j.status,j.submit_time FROM judge j "
            + "WHERE j.uid=? AND j.pid=?" + PRACTICE + LATEST_PRACTICE;
    static final String PROBLEM_CARD =
            "SELECT requested.id AS public_id,p.id AS saved_id,p.problem_id AS display_id,p.title,CASE "
            + PROBLEM_VISIBILITY + " AS visibility, latest.submit_id,latest.status,latest.submit_time "
            + "FROM (SELECT ? AS id) requested LEFT JOIN problem p ON p.id=requested.id "
            + "LEFT JOIN (" + LATEST_PROBLEM_SUBMISSION + ") latest ON latest.pid=p.id";
    private static final String TASK_CARD =
            "SELECT COALESCE(t.id,a.task_id) AS public_id,a.id AS saved_id,p.problem_id AS display_id,COALESCE(p.title,t.title) AS title,CASE "
            + "WHEN t.id IS NULL OR t.deleted_ms IS NOT NULL THEN 'NOT_FOUND' "
            + "WHEN t.uid<>? OR (t.plan_id IS NOT NULL AND COALESCE(lp.state,'')<>'ACTIVE') THEN 'NO_AUTH' "
            + "WHEN t.problem_id IS NULL THEN 'OK' " + PROBLEM_VISIBILITY
            + " AS visibility, latest.submit_id,latest.status,latest.submit_time FROM ";
    private static final String TASK_JOINS =
            " LEFT JOIN learning_training_plan lp ON lp.id=t.plan_id AND lp.uid=t.uid "
            + "LEFT JOIN problem p ON p.id=t.problem_id "
            + "LEFT JOIN judge latest ON t.uid=? AND latest.uid=t.uid AND latest.pid=p.id AND latest.cid=0 "
            + "AND latest.submit_id=(SELECT j.submit_id FROM judge j WHERE j.uid=t.uid AND j.pid=p.id"
            + PRACTICE + " AND j.submit_time>=FROM_UNIXTIME(t.assigned_ms/1000.0)" + LATEST_PRACTICE + ")";
    private static final String SELECTED_TASK = TASK_CARD
            + "learning_account_task t LEFT JOIN learning_task_event a ON a.task_id=t.id AND a.kind='ASSIGNED'"
            + TASK_JOINS + " WHERE t.id=? LIMIT 2";
    private static final String SAVED_TASK = TASK_CARD
            + "learning_task_event a LEFT JOIN learning_account_task t ON t.id=a.task_id"
            + TASK_JOINS + " WHERE a.id=? AND a.kind='ASSIGNED'";

    private final JdbcTemplate jdbc;

    Target selected(String uid, Integer kind, String id) {
        if (kind == null || id == null) {
            throw invalidTarget();
        }
        if (kind == PROBLEM) {
            return problem(uid, positiveId(id));
        }
        if (kind != TASK || !TASK_ID.matcher(id).matches()) {
            throw invalidTarget();
        }
        return task(SELECTED_TASK, uid, id, id);
    }

    Target saved(String uid, int kind, long id) {
        if (kind == PROBLEM) {
            return problem(uid, id);
        }
        if (kind != TASK) {
            return missing(kind, null);
        }
        return task(SAVED_TASK, uid, null, id);
    }

    Action action(String uid, Target target, String reference) {
        String prefix = target.kind == PROBLEM ? "submit:" : "task-event:";
        if (reference == null || !reference.startsWith(prefix)) {
            throw new ObjectiveException(400, "续学动作引用无效");
        }
        long seq = positiveId(reference.substring(prefix.length()));
        List<LocalDateTime> events;
        if (target.kind == PROBLEM) {
            events = jdbc.query("SELECT j.submit_time FROM judge j WHERE j.submit_id=? AND j.uid=? AND j.pid=?"
                            + PRACTICE, (rs, row) -> readTime(rs.getString(1)),
                    seq, uid, target.storageId);
        } else {
            events = jdbc.query("SELECT FROM_UNIXTIME(occurred_ms/1000.0) FROM learning_task_event "
                            + "WHERE id=? AND task_id=? AND occurred_ms>0 AND kind<>'REMOVED'",
                    (rs, row) -> readTime(rs.getString(1)), seq, target.id);
        }
        if (events.isEmpty() || events.get(0) == null) {
            throw new ObjectiveException(404, "当前目标没有这条续学动作");
        }
        return new Action(prefix + seq, seq, events.get(0));
    }

    private Target problem(String uid, long id) {
        return jdbc.queryForObject(PROBLEM_CARD, (rs, row) -> target(rs, PROBLEM), id, uid, id);
    }

    private Target task(String sql, String uid, String publicId, Object key) {
        List<Target> found = jdbc.query(sql, (rs, row) -> target(rs, TASK), uid, uid, key);
        if (found.isEmpty()) {
            return missing(TASK, publicId);
        }
        Target first = found.get(0);
        if (found.size() > 1 && first.visibility == Visibility.OK) {
            return new Target(TASK, 0, publicId, first.displayId, first.visibility, first.title, first.submission);
        }
        return first;
    }

    private static Target target(ResultSet rs, int kind) throws SQLException {
        String id = rs.getString("public_id");
        Visibility visibility = Visibility.valueOf(rs.getString("visibility"));
        if (visibility != Visibility.OK) {
            return new Target(kind, 0, id, null, visibility, null, null);
        }
        long submitId = rs.getLong("submit_id");
        Submission submission = rs.wasNull() ? null : new Submission(submitId,
                rs.getObject("status", Integer.class), readTime(rs.getString("submit_time")));
        return new Target(kind, rs.getLong("saved_id"), id, rs.getString("display_id"), visibility, rs.getString("title"), submission);
    }

    private static Target missing(int kind, String id) {
        return new Target(kind, 0, id, null, Visibility.NOT_FOUND, null, null);
    }

    private static long positiveId(String text) {
        if (!NUMBER_ID.matcher(text).matches()) {
            throw invalidTarget();
        }
        try {
            long id = Long.parseLong(text);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            throw invalidTarget();
        }
        throw invalidTarget();
    }

    private static ObjectiveException invalidTarget() {
        return new ObjectiveException(400, "续学目标或动作编号无效");
    }

    enum Visibility {
        OK, NOT_FOUND, NO_AUTH, GROUP_ONLY
    }

    @RequiredArgsConstructor
    static final class Target {
        final int kind;
        final long storageId;
        final String id;
        final String displayId;
        final Visibility visibility;
        final String title;
        final Submission submission;
    }

    @RequiredArgsConstructor
    static final class Submission {
        final long id;
        final Integer status;
        final LocalDateTime time;
    }

    @RequiredArgsConstructor
    static final class Action {
        final String reference;
        final long sequence;
        final LocalDateTime occurredAt;
    }
}
