package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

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

    public Map<String, Object> batchDisplayTitles(List<String> uids, List<String> usernames) {
        refreshIfStale();
        return ranks.batchDisplayTitles(uids, usernames);
    }

    public Map<String, Object> updatePreference(String uid, String displayMode, String selectedKey) {
        refreshIfStale();
        return ranks.updatePreference(uid, displayMode, selectedKey);
    }

    public void markInitialized() {
        this.initialized = true;
    }

    private void refreshIfStale() {
        if (initialized) {
            return;
        }
        try {
            List<Integer> existing = jdbc.queryForList(
                    "SELECT 1 FROM user_algorithm_title WHERE group_code = 'PRIMARY' AND badge_type IS NOT NULL LIMIT 1",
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
