package top.hcode.hoj.manager.oj;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ProgrammingVirtualRank {
    private ProgrammingVirtualRank() {}

    static Map<String, Object> score(List<Map<String, Object>> attempts, Map<String, Object> run) {
        boolean oi = number(run.get("program_kind")) == 1;
        boolean recent = "Recent".equals(run.get("oi_score_type"));
        Map<Long, ProblemScore> problems = new LinkedHashMap<>();
        for (Map<String, Object> attempt : attempts) {
            if (attempt.get("status") == null) continue;
            int status = (int) number(attempt.get("status"));
            long elapsed = number(attempt.get("elapsedSeconds"));
            ProblemScore problem = problems.computeIfAbsent(number(attempt.get("slotId")), ignored -> new ProblemScore());
            if (oi) {
                if (status == 0 || status == 8 || penalty(status)) {
                    long points = number(attempt.get("score"));
                    if (recent || points > problem.points) {
                        problem.points = points;
                        problem.time = elapsed;
                        problem.solved = status == 0;
                    }
                }
            } else if (!problem.solved) {
                if (status == 0) {
                    problem.solved = true;
                    problem.time = elapsed + 20 * 60L * problem.wrong;
                } else if (penalty(status)) {
                    problem.wrong++;
                }
            }
        }
        long solved = 0, total = 0, seconds = 0;
        for (ProblemScore problem : problems.values()) {
            if (problem.solved) solved++;
            total += problem.points;
            seconds += problem.time;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("solved", solved);
        result.put("score", oi ? total : solved);
        result.put("seconds", seconds);
        return result;
    }

    static List<Map<String, Object>> order(List<Map<String, Object>> rows) {
        rows.sort((left, right) -> {
            int result = compare(left, right);
            return result == 0 ? String.valueOf(left.get("username")).compareTo(String.valueOf(right.get("username"))) : result;
        });
        Map<String, Object> previous = null;
        int rank = 0;
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            if (previous == null || compare(previous, row) != 0) rank = i + 1;
            row.put("rank", rank);
            previous = row;
        }
        return rows;
    }

    private static int compare(Map<String, Object> left, Map<String, Object> right) {
        int byScore = Long.compare(number(right.get("score")), number(left.get("score")));
        return byScore != 0 ? byScore : Long.compare(number(left.get("seconds")), number(right.get("seconds")));
    }

    private static boolean penalty(int status) { return status == -3 || status == -1 || status >= 1 && status <= 3; }
    private static long number(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    private static final class ProblemScore {
        boolean solved;
        long points;
        long time;
        long wrong;
    }
}
