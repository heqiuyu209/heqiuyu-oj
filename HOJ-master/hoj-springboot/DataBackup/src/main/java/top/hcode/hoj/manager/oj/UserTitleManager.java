package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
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
    private volatile boolean initialized = false;

    public Map<String, Object> displayTitleOf(String uid) {
        refreshIfStale();
        return ranks.displayTitleOf(uid);
    }

    private void refreshIfStale() {
        if (initialized) {
            return;
        }
        try {
            List<Integer> existing = jdbc.queryForList(
                    "SELECT 1 FROM user_algorithm_title WHERE group_code = 'PRIMARY' LIMIT 1",
                    Integer.class);
            if (!existing.isEmpty()) {
                initialized = true;
                return;
            }
            Integer hasAc = jdbc.queryForList(
                    "SELECT 1 FROM judge WHERE status = 0 AND cid = 0 AND gid IS NULL AND paper_run_id IS NULL LIMIT 1",
                    Integer.class).stream().findFirst().orElse(null);
            if (hasAc == null) {
                return;
            }
            if (!rebuilding.compareAndSet(false, true)) {
                return;
            }
            try {
                ranks.rebuild();
                initialized = true;
            } finally {
                rebuilding.set(false);
            }
        } catch (Exception ignored) {
            rebuilding.set(false);
        }
    }
}
