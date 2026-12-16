package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Read side for user algorithm titles with lazy freshness.
 *
 * The weekly cron is the baseline rebuild. Reads additionally cover two gaps:
 * when the title table is entirely empty (fresh deployment or never built) a
 * rebuild is triggered lazily; otherwise the latest rows are served as-is.
 * New ACs that land after the last rebuild therefore show up at the next weekly
 * run, or immediately on a fresh deployment — not on every read. The rebuild
 * itself is one aggregate query plus in-memory ranking, guarded by a flag so
 * concurrent readers do not repeat it.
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
            // lazy rebuild only when the table is empty (fresh deployment or never built);
            // the weekly cron covers the normal case, per-read rebuilds would be too costly
            if (stale != null && stale > 0 && !rebuilding.compareAndSet(false, true)) return;
            if (stale != null && stale > 0) {
                try { ranks.rebuild(); } finally { rebuilding.set(false); }
            }
        } catch (Exception ignored) {
            rebuilding.set(false);
        }
    }
}
