package top.hcode.hoj.controller.oj;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.hcode.hoj.annotation.AnonApi;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.manager.admin.datascreen.DataScreenManager;
import top.hcode.hoj.manager.oj.LearningRankManager;
import top.hcode.hoj.manager.oj.UserTitleManager;
import top.hcode.hoj.utils.UserGradeUtils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/user-title")
@AnonApi
public class UserTitleController {

    private static final long LEADERBOARD_CACHE_TTL_MILLIS = 60_000L;
    private static final int MAX_CACHE_ENTRIES = 16;

    @Autowired private UserTitleManager userTitleManager;
    @Autowired private LearningRankManager learningRankManager;
    @Autowired private DataScreenManager dataScreenManager;

    private static class CachedLeaderboard {
        final Map<String, Object> payload;
        final long createdAt;

        CachedLeaderboard(Map<String, Object> payload, long createdAt) {
            this.payload = payload;
            this.createdAt = createdAt;
        }
    }

    private final Map<String, CachedLeaderboard> leaderboardCache = Collections.synchronizedMap(
            new LinkedHashMap<String, CachedLeaderboard>(MAX_CACHE_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedLeaderboard> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );

    @GetMapping("/users/{uid}/display-title")
    @AnonApi
    public CommonResult<Map<String, Object>> displayTitle(@PathVariable String uid) {
        return CommonResult.successResponse(userTitleManager.displayTitleOf(uid));
    }

    @GetMapping("/leaderboards")
    @AnonApi
    public CommonResult<Map<String, Object>> leaderboards(
            @RequestParam(value = "grade", required = false) Integer grade) {
        Integer validGrade = (grade != null && grade >= UserGradeUtils.MIN_GRADE && grade <= UserGradeUtils.MAX_GRADE)
                ? grade : null;
        String key = "lb:" + (validGrade == null ? "all" : validGrade);
        CachedLeaderboard cached = leaderboardCache.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.createdAt < LEADERBOARD_CACHE_TTL_MILLIS) {
            return CommonResult.successResponse(cached.payload);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("grade", validGrade);
        payload.put("availableGrades", dataScreenManager.availableGrades());
        payload.put("groups", learningRankManager.groupLeaderboards(validGrade));
        leaderboardCache.put(key, new CachedLeaderboard(payload, now));
        return CommonResult.successResponse(payload);
    }
}
