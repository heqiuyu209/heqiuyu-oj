package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AiSubmissionTrajectoryServiceTest {

    private JdbcTemplate jdbc;
    private AiSubmissionTrajectoryService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:traj_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE judge ("
                + "submit_id BIGINT PRIMARY KEY, "
                + "uid VARCHAR(64), "
                + "pid BIGINT, "
                + "cid BIGINT DEFAULT 0, "
                + "status INT, "
                + "time INT, "
                + "language VARCHAR(32), "
                + "code CLOB, "
                + "submit_time TIMESTAMP)");
        service = new AiSubmissionTrajectoryService(jdbc);
    }

    @Test
    void buildsTimelineAndCompactDiffForRecentAttemptsWithinTwoHours() {
        Instant now = Instant.now();
        insertJudge(1L, "u1", 100L, 0L, -1, 15,
                "int main(){\n  int ans = 0;\n  return 0;\n}", now.minusSeconds(9000));
        insertJudge(2L, "u1", 100L, 12L, -1, 15,
                "int main(){\n  int contestCode = 1;\n  return 0;\n}", now.minusSeconds(600));
        insertJudge(3L, "u1", 100L, 0L, -1, 20,
                "int main(){\n  int ans = a * b;\n  cout << ans;\n  return 0;\n}", now.minusSeconds(1200));
        insertJudge(4L, "u1", 100L, 0L, 1, 1005,
                "int main(){\n  long long ans = 1LL * a * b;\n  memset(f, 0, sizeof(f));\n  cout << ans;\n  return 0;\n}", now.minusSeconds(300));
        insertJudge(5L, "u1", 100L, 0L, 7, null,
                "int main(){}", now.minusSeconds(10));

        String currentEditor = "int main(){\n  long long ans = 1LL * a * b;\n  for(int i=0;i<n;i++) f[i]=0;\n  cout << ans;\n  return 0;\n}";
        String ctx = service.buildTrajectoryContext("u1", 100L, currentEditor);

        assertNotNull(ctx);
        assertTrue(ctx.contains("#1 WA(20ms)"));
        assertTrue(ctx.contains("#2 TLE(1005ms)"));
        assertFalse(ctx.contains("contestCode"), "Contest submissions must be excluded");
        assertTrue(ctx.contains("-   int ans = a * b;"));
        assertTrue(ctx.contains("+   long long ans = 1LL * a * b;"));
        assertTrue(ctx.contains("[改动 #2 TLE -> 当前编辑器]"));
        assertTrue(ctx.contains("+   for(int i=0;i<n;i++) f[i]=0;"));
        assertTrue(ctx.length() <= AiSubmissionTrajectoryService.MAX_CONTEXT_CHARS);
    }

    @Test
    void skipsSingleSubmissionIdenticalToCurrentEditorCode() {
        Instant now = Instant.now();
        String code = "int main(){\n  int x = 1;\n  return 0;\n}";
        insertJudge(10L, "u1", 200L, 0L, -1, 10, code, now.minusSeconds(120));

        assertNull(service.buildTrajectoryContext("u1", 200L, code + "   \r\n"));
    }

    @Test
    void keepsPreviousAttemptDiffWhenLatestMatchesCurrentEditorOrSubmissionMode() {
        Instant now = Instant.now();
        String v1 = "int main(){\n  int x = 1;\n  return 0;\n}";
        String v2 = "int main(){\n  long long x = 1;\n  return 0;\n}";
        insertJudge(21L, "u1", 300L, 0L, -1, 10, v1, now.minusSeconds(600));
        insertJudge(22L, "u1", 300L, 0L, 1, 1000, v2, now.minusSeconds(60));

        String ctxEditor = service.buildTrajectoryContext("u1", 300L, v2);
        assertNotNull(ctxEditor);
        assertTrue(ctxEditor.contains("#1 WA(10ms)"));
        assertTrue(ctxEditor.contains("#2 TLE(1000ms)"));
        assertTrue(ctxEditor.contains("[改动 #1 WA -> #2 TLE]"));
        assertFalse(ctxEditor.contains("-> 当前编辑器]"));

        String ctxSubmission = service.buildTrajectoryContext("u1", 300L, null);
        assertNotNull(ctxSubmission);
        assertTrue(ctxSubmission.contains("[改动 #1 WA -> #2 TLE]"));
        assertFalse(ctxSubmission.contains("-> 当前编辑器]"));
    }

    @Test
    void separatesHunkHeadersAcrossUnchangedLinesAndFlagsTailChangesPast300Lines() {
        AiSubmissionTrajectoryService.DiffResult separated = AiSubmissionTrajectoryService.compactLineDiff(
                "line1\nkeep\nline3",
                "line1\ninserted\nkeep\nline3_mod",
                20);
        assertTrue(separated.text.contains("@@ L2 @@"));
        assertTrue(separated.text.contains("@@ L3 @@"));

        StringBuilder base = new StringBuilder();
        for (int i = 0; i < 310; i++) {
            base.append("int v").append(i).append(" = ").append(i).append(";\n");
        }
        String oldCode = base + "return 0;";
        String newCode = base + "return 1;";
        AiSubmissionTrajectoryService.DiffResult tail = AiSubmissionTrajectoryService.compactLineDiff(oldCode, newCode, 20);
        assertTrue(tail.changedLines > 0);
        assertTrue(tail.text.contains("300 行后仍有代码改动"));
    }

    @Test
    void truncatesHugeDiffWithin1200CharsWhileKeepingTimeline() {
        Instant now = Instant.now();
        StringBuilder v1 = new StringBuilder();
        StringBuilder v2 = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            v1.append("int old_var_").append(i).append(" = ").append(i).append(";\n");
            v2.append("long long new_var_").append(i).append(" = ").append(i * 2).append("LL;\n");
        }
        insertJudge(31L, "u1", 400L, 0L, -1, 12, v1.toString(), now.minusSeconds(300));
        insertJudge(32L, "u1", 400L, 0L, 3, 25, v2.toString(), now.minusSeconds(60));

        String ctx = service.buildTrajectoryContext("u1", 400L, v2.toString());
        assertNotNull(ctx);
        assertTrue(ctx.startsWith("判题演变：#1 WA(12ms)"));
        assertTrue(ctx.length() <= AiSubmissionTrajectoryService.MAX_CONTEXT_CHARS,
                "Expected <= 1200 chars, got " + ctx.length());
    }

    private void insertJudge(long id, String uid, long pid, long cid, int status, Integer timeMs, String code, Instant ts) {
        jdbc.update("INSERT INTO judge(submit_id, uid, pid, cid, status, time, language, code, submit_time) VALUES(?,?,?,?,?,?,?,?,?)",
                id, uid, pid, cid, status, timeMs, "C++", code, Timestamp.from(ts));
    }
}
