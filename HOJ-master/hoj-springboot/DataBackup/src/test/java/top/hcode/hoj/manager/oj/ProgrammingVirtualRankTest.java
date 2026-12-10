package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProgrammingVirtualRankTest {
    @Test
    void acmUsesFirstAcceptAndCountsOnlyEarlierWrongAttempts() {
        List<Map<String, Object>> attempts = Arrays.asList(
                attempt(7, -2, 10, 0),
                attempt(7, -1, 80, 0),
                attempt(7, 0, 130, 100),
                attempt(7, 1, 140, 0),
                attempt(7, 0, 250, 100),
                attempt(8, 4, 260, 0));
        Map<String, Object> result = ProgrammingVirtualRank.score(attempts, values("program_kind", 0));
        assertEquals(1L, result.get("solved"));
        assertEquals(1330L, result.get("seconds"));
    }

    @Test
    void oiUsesTheConfiguredRecentOrHighestScoreAndIgnoresPendingAttempts() {
        List<Map<String, Object>> attempts = Arrays.asList(
                attempt(7, 0, 60, 100),
                attempt(7, 8, 90, 40),
                attempt(7, 7, 120, 0));
        Map<String, Object> recent = ProgrammingVirtualRank.score(attempts, values("program_kind", 1, "oi_score_type", "Recent"));
        Map<String, Object> highest = ProgrammingVirtualRank.score(attempts, values("program_kind", 1, "oi_score_type", "Highest"));
        assertEquals(40L, recent.get("score"));
        assertEquals(90L, recent.get("seconds"));
        assertEquals(100L, highest.get("score"));
        assertEquals(60L, highest.get("seconds"));
    }

    @Test
    void tiedScoresAndTimesShareTheSameRank() {
        List<Map<String, Object>> rank = ProgrammingVirtualRank.order(Arrays.asList(
                values("username", "chen", "score", 1L, "seconds", 140L),
                values("username", "bo", "score", 2L, "seconds", 240L),
                values("username", "an", "score", 2L, "seconds", 240L)));
        assertEquals("an", rank.get(0).get("username"));
        assertEquals(1, rank.get(0).get("rank"));
        assertEquals(1, rank.get(1).get("rank"));
        assertEquals(3, rank.get(2).get("rank"));
    }

    private static Map<String, Object> attempt(long slot, int status, long time, int score) {
        return values("slotId", slot, "status", status, "elapsedSeconds", time, "score", score);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> result = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }
}
