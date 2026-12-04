package top.hcode.hoj.manager.oj;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class StudyResumeStore {
    static final int ACTIVE = 10;
    static final int STALE = 20;
    static final int CLEARED = 30;
    private static final DateTimeFormatter DB_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    private static final String OWNER_AND_RESUME =
            "SELECT a.id AS owner_id, a.gmt_create AS owner_created, r.target_kind, r.target_id, "
            + "r.last_action_ref, r.last_action_seq, r.resume_epoch, r.state, r.version, r.event_at "
            + "FROM user_record a LEFT JOIN study_resume r ON r.uid=a.id AND r.recorded_at>=a.gmt_create "
            + "WHERE a.uid=? AND a.id>0 AND a.gmt_create<=NOW() "
            + "AND NOT EXISTS (SELECT 1 FROM user_record d WHERE d.uid=a.uid AND d.id<>a.id) "
            + "AND NOT EXISTS (SELECT 1 FROM user_record d WHERE d.id=a.id AND d.uid<>a.uid)";

    private final JdbcTemplate jdbc;

    Snapshot load(String uid) {
        List<Snapshot> rows = jdbc.query(OWNER_AND_RESUME, (rs, row) -> new Snapshot(
                rs.getLong("owner_id"), readTime(rs.getString("owner_created")),
                rs.getInt("target_kind"), rs.getLong("target_id"), rs.getString("last_action_ref"),
                rs.getLong("last_action_seq"), rs.getLong("resume_epoch"), rs.getInt("state"),
                rs.getLong("version"), readTime(rs.getString("event_at"))), uid);
        return rows.isEmpty() ? null : rows.get(0);
    }

    int switchTo(Snapshot row, int kind, long targetId) {
        if (row.epoch == 0) {
            try {
                return jdbc.update("INSERT INTO study_resume(uid,target_kind,target_id,event_at,recorded_at,updated_at) "
                        + "VALUES(?,?,?,NOW(),NOW(),NOW())", row.ownerId, kind, targetId);
            } catch (DuplicateKeyException e) {
                return 0;
            }
        }
        return jdbc.update("UPDATE study_resume SET target_kind=?, target_id=?, "
                        + "state=10, last_action_ref=NULL, last_action_seq=0, resume_epoch=resume_epoch+1, "
                        + "version=version+1, event_at=NOW(), recorded_at=NOW(), updated_at=NOW() "
                        + "WHERE uid=? AND resume_epoch=? AND version=? AND recorded_at>=?",
                kind, targetId, row.ownerId, row.epoch, row.version, writeTime(row.ownerCreatedAt));
    }

    int clear(Snapshot row) {
        return jdbc.update("UPDATE study_resume SET state=30, last_action_ref=NULL, last_action_seq=0, "
                        + "resume_epoch=resume_epoch+1, version=version+1, event_at=NOW(), recorded_at=NOW(), updated_at=NOW() "
                        + "WHERE uid=? AND resume_epoch=? AND version=? AND recorded_at>=?",
                row.ownerId, row.epoch, row.version, writeTime(row.ownerCreatedAt));
    }

    int record(Snapshot row, long epoch, long sequence, String reference, LocalDateTime occurredAt) {
        return jdbc.update("UPDATE study_resume SET last_action_ref=?, last_action_seq=?, version=version+1, "
                        + "event_at=?, recorded_at=NOW(), updated_at=NOW() "
                        + "WHERE uid=? AND resume_epoch=? AND last_action_seq < ? "
                        + "AND version=? AND state=10 AND recorded_at>=?",
                reference, sequence, writeTime(occurredAt), row.ownerId, epoch, sequence,
                row.version, writeTime(row.ownerCreatedAt));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 1)
    public int markStale(Snapshot row) {
        return jdbc.update("UPDATE study_resume SET state=20 WHERE uid=? AND resume_epoch=? "
                + "AND state=10 AND recorded_at>=?", row.ownerId, row.epoch, writeTime(row.ownerCreatedAt));
    }

    static LocalDateTime readTime(String timestamp) {
        return timestamp == null ? null : LocalDateTime.parse(timestamp.replace(' ', 'T'));
    }

    static String writeTime(LocalDateTime timestamp) {
        return DB_SECONDS.format(timestamp);
    }

    @RequiredArgsConstructor
    static final class Snapshot {
        final long ownerId;
        final LocalDateTime ownerCreatedAt;
        final int kind;
        final long targetId;
        final String lastActionRef;
        final long lastActionSeq;
        final long epoch;
        final int state;
        final long version;
        final LocalDateTime eventAt;
    }
}
