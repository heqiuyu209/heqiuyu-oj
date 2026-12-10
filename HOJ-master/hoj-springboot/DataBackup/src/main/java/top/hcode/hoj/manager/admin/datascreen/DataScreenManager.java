package top.hcode.hoj.manager.admin.datascreen;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.manager.oj.LearningRankManager;
import top.hcode.hoj.pojo.vo.DataScreenProblemVO;
import top.hcode.hoj.pojo.vo.DataScreenSubmissionVO;
import top.hcode.hoj.pojo.vo.DataScreenUserRankVO;

import java.util.HashMap;
import java.util.List;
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

    @Autowired
    private JudgeMapper judgeMapper;

    @Autowired
    private LearningRankManager learningRankManager;

    public Map<String, Object> getDataScreenInfo() {
        Map<String, Object> result = new HashMap<>();

        Map<String, Object> overview = judgeMapper.getDataScreenOverview();
        if (overview == null) {
            overview = new HashMap<>();
        }
        result.put("overview", overview);

        result.put("dailyTrend", judgeMapper.getDataScreenDailyTrend(TREND_DAYS));
        result.put("hourlyTrend", judgeMapper.getDataScreenHourlyTrend());
        result.put("problemRank", judgeMapper.getDataScreenProblemRank(PROBLEM_RANK_LIMIT));
        List<DataScreenUserRankVO> userRank = judgeMapper.getDataScreenUserRank(USER_RANK_LIMIT);
        userRank.forEach(rank -> {
            if (rank.getAcRate() == null && rank.getSubmitCount() != null && rank.getSubmitCount() > 0) {
                rank.setAcRate(Math.round(rank.getAcCount() * 1000.0 / rank.getSubmitCount()) / 10.0);
            }
        });
        result.put("userRank", userRank);
        result.put("recentSubmissions", judgeMapper.getDataScreenRecentSubmissions(RECENT_SUBMISSION_LIMIT));
        result.put("groupRanks", learningRankManager.groupLeaderboards());

        return result;
    }
}
