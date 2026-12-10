package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CodeforcesVirtualResultsTest {
    private static final long START = 1795950600L;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void usesCodeforcesStartTimeForTheVerifiedIndividualParticipant() {
        ObjectNode submission = submission("VIRTUAL", "Alice");
        ((ObjectNode) submission.get("author")).put("startTimeSeconds", START);
        assertEquals(START, CodeforcesVirtualResults.startSeconds(submission, 4, "alice"));
        assertEquals(Integer.valueOf(0), CodeforcesVirtualResults.verdict(submission));
        assertEquals("C++20 (GCC 13-64)", CodeforcesVirtualResults.language(submission));
    }

    @Test
    void usesRelativeSecondsWhenTheStartTimestampIsAbsent() {
        ObjectNode submission = submission("VIRTUAL", "Alice");
        assertEquals(START, CodeforcesVirtualResults.startSeconds(submission, 4, "alice"));
        submission.remove("relativeTimeSeconds");
        assertEquals(0, CodeforcesVirtualResults.startSeconds(submission, 4, "alice"));
    }

    @Test
    void rejectsPracticeContestantOtherHandlesAndTeamSubmissions() {
        for (String method : new String[]{"PRACTICE", "CONTESTANT", "OUT_OF_COMPETITION"}) {
            assertEquals(0, CodeforcesVirtualResults.startSeconds(submission(method, "Alice"), 4, "alice"));
        }
        ObjectNode virtual = submission("VIRTUAL", "Alice");
        assertEquals(0, CodeforcesVirtualResults.startSeconds(virtual, 4, "bob"));
        assertEquals(0, CodeforcesVirtualResults.startSeconds(virtual, 5, "alice"));
        ((ObjectNode) virtual.get("author")).put("teamId", 7);
        assertEquals(0, CodeforcesVirtualResults.startSeconds(virtual, 4, "alice"));
    }

    private ObjectNode submission(String type, String handle) {
        ObjectNode row = json.createObjectNode().put("id", 130).put("contestId", 4)
                .put("creationTimeSeconds", START + 105).put("relativeTimeSeconds", 105)
                .put("verdict", "OK").put("programmingLanguage", "C++20 (GCC 13-64)");
        row.putObject("problem").put("contestId", 4).put("index", "A");
        row.putObject("author").put("participantType", type)
                .putArray("members").addObject().put("handle", handle);
        return row;
    }
}
