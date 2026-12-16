package top.hcode.hoj.manager.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.StatusFailException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class UserFollowManager {

    static final int MAX_FOLLOWING = 200;
    private static final int DEFAULT_FEED_LIMIT = 30;
    private static final int MAX_FEED_LIMIT = 50;

    @Autowired
    private JdbcTemplate jdbc;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> follow(String followerUid, String targetUid) throws StatusFailException {
        if (followerUid == null || followerUid.trim().isEmpty()) {
            throw new StatusFailException("请先登录");
        }
        String target = targetUid == null ? "" : targetUid.trim();
        if (target.isEmpty()) {
            throw new StatusFailException("目标用户不能为空");
        }
        if (followerUid.equals(target)) {
            throw new StatusFailException("不能关注自己");
        }
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_info WHERE uuid = ? AND status = 0",
                Integer.class, target);
        if (exists == null || exists == 0) {
            throw new StatusFailException("目标用户不存在");
        }
        Integer already = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_follow WHERE follower_uid = ? AND followee_uid = ?",
                Integer.class, followerUid, target);
        if (already == null || already == 0) {
            Integer currentCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_follow WHERE follower_uid = ?",
                    Integer.class, followerUid);
            if (currentCount != null && currentCount >= MAX_FOLLOWING) {
                throw new StatusFailException("最多关注 " + MAX_FOLLOWING + " 位用户");
            }
            jdbc.update(
                    "INSERT INTO user_follow (follower_uid, followee_uid, gmt_create) VALUES (?, ?, NOW())",
                    followerUid, target);
        }
        return status(followerUid, target);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> unfollow(String followerUid, String targetUid) throws StatusFailException {
        if (followerUid == null || followerUid.trim().isEmpty()) {
            throw new StatusFailException("请先登录");
        }
        String target = targetUid == null ? "" : targetUid.trim();
        if (!target.isEmpty()) {
            jdbc.update("DELETE FROM user_follow WHERE follower_uid = ? AND followee_uid = ?", followerUid, target);
        }
        return status(followerUid, target);
    }

    public Map<String, Object> status(String viewerUid, String targetUid) {
        String target = targetUid == null ? "" : targetUid.trim();
        boolean following = false;
        if (viewerUid != null && !viewerUid.trim().isEmpty() && !target.isEmpty() && !viewerUid.equals(target)) {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_follow WHERE follower_uid = ? AND followee_uid = ?",
                    Integer.class, viewerUid, target);
            following = count != null && count > 0;
        }
        Integer followerCount = target.isEmpty() ? 0 : jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_follow f JOIN user_info u ON u.uuid = f.follower_uid AND u.status = 0 WHERE f.followee_uid = ?",
                Integer.class, target);
        Integer followingCount = target.isEmpty() ? 0 : jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_follow f JOIN user_info u ON u.uuid = f.followee_uid AND u.status = 0 WHERE f.follower_uid = ?",
                Integer.class, target);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("following", following);
        result.put("followerCount", followerCount == null ? 0 : followerCount);
        result.put("followingCount", followingCount == null ? 0 : followingCount);
        return result;
    }

    public List<Map<String, Object>> followingActivity(String followerUid) {
        return jdbc.queryForList(
                "SELECT u.uuid AS uid, u.username, u.nickname, u.avatar, u.school, u.grade, "
                        + "t.title AS algorithmTitle, sr.rating AS contestRating, f.gmt_create AS followedAt, "
                        + "COALESCE(st.recent7dSubmit, 0) AS recent7dSubmit, "
                        + "COALESCE(st.recent7dAc, 0) AS recent7dAc, "
                        + "COALESCE(st.totalAc, 0) AS totalAc, "
                        + "st.lastActiveTime "
                        + "FROM user_follow f "
                        + "JOIN user_info u ON u.uuid = f.followee_uid AND u.status = 0 "
                        + "LEFT JOIN user_algorithm_title t ON t.uid = u.uuid AND t.group_code = 'PRIMARY' "
                        + "LEFT JOIN site_rating_profile sr ON sr.uid = u.uuid AND sr.type = 'contest' "
                        + "LEFT JOIN ("
                        + "  SELECT j.uid, "
                        + "    COUNT(CASE WHEN j.submit_time >= DATE_SUB(CURDATE(), INTERVAL 7 DAY) THEN 1 END) AS recent7dSubmit, "
                        + "    COUNT(DISTINCT CASE WHEN j.status = 0 AND j.submit_time >= DATE_SUB(CURDATE(), INTERVAL 7 DAY) THEN j.pid END) AS recent7dAc, "
                        + "    COUNT(DISTINCT CASE WHEN j.status = 0 THEN j.pid END) AS totalAc, "
                        + "    MAX(j.submit_time) AS lastActiveTime "
                        + "  FROM user_follow uf "
                        + "  JOIN judge j ON j.uid = uf.followee_uid "
                        + "  JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) "
                        + "  WHERE uf.follower_uid = ? AND j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL AND j.status != -4 "
                        + "  GROUP BY j.uid"
                        + ") st ON st.uid = u.uuid "
                        + "WHERE f.follower_uid = ? "
                        + "ORDER BY st.lastActiveTime DESC, f.gmt_create DESC "
                        + "LIMIT ?",
                followerUid, followerUid, MAX_FOLLOWING);
    }

    public List<Map<String, Object>> followingFeed(String followerUid, Integer limit) {
        int size = limit == null || limit <= 0 ? DEFAULT_FEED_LIMIT : Math.min(limit, MAX_FEED_LIMIT);
        return jdbc.queryForList(
                "SELECT j.submit_id AS submitId, j.uid, u.username, u.nickname, u.avatar, "
                        + "p.problem_id AS displayPid, p.title AS problemTitle, j.language, j.submit_time AS submitTime "
                        + "FROM user_follow f "
                        + "JOIN user_info u ON u.uuid = f.followee_uid AND u.status = 0 "
                        + "JOIN judge j ON j.uid = u.uuid "
                        + "JOIN problem p ON p.id = j.pid AND p.auth = 1 AND (p.is_group = 0 OR p.is_group IS NULL) "
                        + "WHERE f.follower_uid = ? "
                        + "AND j.status = 0 AND j.cid = 0 AND j.paper_run_id IS NULL AND j.gid IS NULL "
                        + "ORDER BY j.submit_id DESC "
                        + "LIMIT ?",
                followerUid, size);
    }
}
