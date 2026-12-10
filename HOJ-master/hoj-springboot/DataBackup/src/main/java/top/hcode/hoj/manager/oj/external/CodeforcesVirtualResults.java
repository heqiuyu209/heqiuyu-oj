package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class CodeforcesVirtualResults {
    private final CodeforcesDataClient client;
    private final StringRedisTemplate redis;

    public CodeforcesVirtualResults(CodeforcesDataClient client, StringRedisTemplate redis) {
        this.client = client;
        this.redis = redis;
    }

    public JsonNode submissions(int round, String handle) {
        RemoteReadRateGate.acquire(redis, RemoteReadRateGate.SHARED_SYNC_KEY, null, "");
        return client.contestSubmissions(round, handle);
    }

    public static long startSeconds(JsonNode row, int round, String handle) {
        JsonNode party = row.path("author");
        JsonNode members = party.path("members");
        long submitted = row.path("creationTimeSeconds").asLong(0);
        if (row.path("id").asLong(0) <= 0 || submitted <= 0 || submitted > Long.MAX_VALUE / 1000 - Integer.MAX_VALUE
                || row.path("problem").path("contestId").asInt() != round
                || row.path("contestId").asInt(round) != round
                || !"VIRTUAL".equals(party.path("participantType").asText())
                || party.hasNonNull("teamId") || party.path("ghost").asBoolean(false)
                || !members.isArray() || members.size() != 1
                || !handle.equalsIgnoreCase(members.get(0).path("handle").asText())) {
            return 0;
        }
        long start = party.path("startTimeSeconds").asLong(0);
        if (start == 0) {
            long relative = row.path("relativeTimeSeconds").asLong(-1);
            if (relative >= 0 && relative < submitted) start = submitted - relative;
        }
        return start > 0 && start <= submitted ? start : 0;
    }

    public static Integer verdict(JsonNode row) {
        return CodeforcesSyncManager.verdict(row.path("verdict").asText(""));
    }

    public static String language(JsonNode row) {
        return CodeforcesDataClient.submissionLanguage(row);
    }
}
