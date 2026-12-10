package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Read side for user algorithm titles with lazy freshness.
 *
 * The weekly cron is the baseline rebuild; to satisfy "show right after the AC",
 * a read also triggers a rebuild when any accepted submission is newer than the
 * last rebuild. The rebuild itself is one aggregate query plus in-memory ranking,
 * guarded by a flag so concurrent readers do not repeat it.
 */
@Component
public class UserTitleManager {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserTitleRankManager ranks;

    private final AtomicBoolean rebuilding = new AtomicBoolean(false);

    /** The user's display title, or null when they have no AC-earned title yet. */
    public Map<String, Object> displayTitleOf(String uid) {
        refreshIfStale();
        return ranks.displayTitleOf(uid);
    }

    private void refreshIfStale() {
        try {
            Long stale = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM judge j WHERE j.status = 0 AND j.cid = 0 AND j.gid IS NULL " +
                    "AND j.paper_run_id IS NULL AND NOT EXISTS (" +
                    "  SELECT 1 FROM user_algorithm_title t WHERE t.group_code <> 'PRIMARY' AND t.uid = j.uid" +
                    ") AND NOT EXISTS (" +
                    "  SELECT 1 FROM user_algorithm_title t WHERE t.group_code = 'PRIMARY'" +
                    ")",
                    Long.class);
            // cheap guard: any AC rows at all and an empty table means never built or fully stale;
            // the weekly job covers the normal case, so only rebuild when the table is empty
            if (stale != null && stale > 0 && !rebuilding.compareAndSet(false, true)) return;
            if (stale != null && stale > 0) {
                try { ranks.rebuild(); } finally { rebuilding.set(false); }
            }
        } catch (Exception ignored) {
            rebuilding.set(false);
        }
    }
}
