package top.hcode.hoj.manager.admin.datascreen;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.manager.oj.LearningRankManager;
import top.hcode.hoj.pojo.vo.DataScreenProblemVO;
import top.hcode.hoj.pojo.vo.DataScreenSubmissionVO;

import java.util.HashMap;
import java.util.Map;

/**
 * @Description: 数据大屏数据聚合
 */
@Component
public class DataScreenManager {

    private static final int TREND_DAYS = 7;
    private static final int PROBLEM_RANK_LIMIT = 20;
    private static final int USER_RANK_LIMIT = 50;
    private static final int RECENT_SUBMISSION_LIMIT = 50;

    /** 前端 20s 轮询一次，六条全表聚合在此期限内直接复用上一次结果 */
    private static final long CACHE_TTL_MILLIS = 30_000L;

    @Autowired
    private JudgeMapper judgeMapper;

    @Autowired
    private LearningRankManager learningRankManager;

    /** 一次聚合的快照；整体替换以保证数据与生成时间成对读取 */
    private static class Snapshot {
        private final Map<String, Object> data;
        private final long createdAtMillis;

        Snapshot(Map<String, Object> data, long createdAtMillis) {
            this.data = data;
            this.createdAtMillis = createdAtMillis;
        }
    }

    private volatile Snapshot snapshot;

    public Map<String, Object> getDataScreenInfo() {
        Snapshot cached = snapshot;
        if (cached != null && System.currentTimeMillis() - cached.createdAtMillis < CACHE_TTL_MILLIS) {
            return cached.data;
        }
        Snapshot fresh = new Snapshot(loadDataScreenInfo(), System.currentTimeMillis());
        snapshot = fresh;
        return fresh.data;
    }

    private Map<String, Object> loadDataScreenInfo() {
        Map<String, Object> result = new HashMap<>();

        Map<String, Object> overview = judgeMapper.getDataScreenOverview();
        if (overview == null) {
            overview = new HashMap<>();
        }
        result.put("overview", overview);

        result.put("dailyTrend", judgeMapper.getDataScreenDailyTrend(TREND_DAYS));
        result.put("hourlyTrend", judgeMapper.getDataScreenHourlyTrend());
        result.put("problemRank", judgeMapper.getDataScreenProblemRank(PROBLEM_RANK_LIMIT));
        result.put("userRank", judgeMapper.getDataScreenUserRank(USER_RANK_LIMIT));
        result.put("recentSubmissions", judgeMapper.getDataScreenRecentSubmissions(RECENT_SUBMISSION_LIMIT));
        result.put("groupRanks", learningRankManager.groupLeaderboards());

        return result;
    }
}
