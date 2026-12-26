package top.hcode.hoj.manager.admin.datascreen;

import com.alibaba.druid.pool.DruidDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.manager.oj.ai.AiTraceService;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataScreenOpsMetricsTest {
    private JdbcTemplate jdbc;
    private AiTraceService traceService;
    private DruidDataSource druid;
    private DataScreenManager manager;
    private long fixedNow;

    @BeforeEach
    void setup() throws Exception {
        fixedNow = System.currentTimeMillis();
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:ds_ops_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        jdbc = new JdbcTemplate(ds);
        executeSql(ds, "ai-observability.sql");
        executeSql(ds, "ai-cbm-cloud.sql");
        jdbc.execute("CREATE TABLE judge ("
                + "submit_id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                + "status INT, "
                + "time INT, "
                + "submit_time TIMESTAMP, "
                + "gmt_modified TIMESTAMP)");

        traceService = new AiTraceService() {
            @Override
            protected long now() {
                return fixedNow;
            }
        };
        ReflectionTestUtils.setField(traceService, "jdbc", jdbc);

        druid = mock(DruidDataSource.class);
        when(druid.getActiveCount()).thenReturn(3);
        when(druid.getActivePeak()).thenReturn(9);
        when(druid.getPoolingCount()).thenReturn(17);
        when(druid.getMaxActive()).thenReturn(200);
        when(druid.getWaitThreadCount()).thenReturn(0);
        when(druid.getCreateCount()).thenReturn(20L);

        manager = new DataScreenManager();
        ReflectionTestUtils.setField(manager, "jdbcTemplate", jdbc);
        ReflectionTestUtils.setField(manager, "aiTraceService", traceService);
        ReflectionTestUtils.setField(manager, "dataSource", druid);
    }

    private void executeSql(DriverManagerDataSource ds, String fileName) throws Exception {
        Path[] candidates = new Path[] {
                Paths.get("..", "..", "sqlAndsetting", fileName),
                Paths.get("..", "sqlAndsetting", fileName),
                Paths.get("sqlAndsetting", fileName),
                Paths.get("HOJ-master", "sqlAndsetting", fileName)
        };
        Path resolved = candidates[0];
        for (Path p : candidates) {
            if (p.toFile().exists()) {
                resolved = p;
                break;
            }
        }
        String ddl = new String(Files.readAllBytes(resolved), StandardCharsets.UTF_8)
                .replace("USE hoj;", "")
                .replace(" COLLATE=utf8mb4_bin", "");
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ByteArrayResource(ddl.getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void aggregatesEmptyStateCleanly() {
        Map<String, Object> ops = manager.getOpsMetrics(7, true);
        assertEquals(7, ops.get("days"));
        Map<?, ?> rag = (Map<?, ?>) ops.get("rag");
        assertEquals(0L, rag.get("taggedSearches"));
        assertEquals(0.0, rag.get("zeroHitRate"));
        Map<?, ?> cbm = (Map<?, ?>) ops.get("cbm");
        assertEquals(0.0, cbm.get("clickRate"));
        assertEquals(0.0, cbm.get("dismissRate"));
        Map<?, ?> judge = (Map<?, ?>) ops.get("judge");
        assertEquals(0L, judge.get("finishedSubmissions"));
        assertEquals(0L, judge.get("p95WallMs"));
        Map<?, ?> pool = (Map<?, ?>) ops.get("dbPool");
        assertEquals(true, pool.get("available"));
        assertEquals(3, pool.get("activeCount"));
        assertEquals(9, pool.get("activePeak"));
    }

    @Test
    void aggregatesRagCbmAiLatencyJudgePercentilesAndHonorsFreshFlag() {
        traceService.recordNonLlmOk("u1", "KNOWLEDGE", 200, 180, "RAG_HIT");
        traceService.recordNonLlmOk("u1", "KNOWLEDGE", 400, 350, "RAG_HIT");
        traceService.recordNonLlmOk("u1", "KNOWLEDGE", 300, 280, "RAG_ZERO_HIT");
        traceService.record(new AiTraceService.TraceRecord(
                "chat-1", "u1", "CHAT", "api.deepseek.com", "deepseek-chat", "USER",
                50, 50, 0, 1200, 200, 0, "ALLOW", null, "OK", null));
        traceService.record(new AiTraceService.TraceRecord(
                "chat-err", "u1", "CHAT", "api.deepseek.com", "deepseek-chat", "USER",
                10, 0, 0, 800, null, 0, "ALLOW", null, "ERROR", "TIMEOUT"));
        ReflectionTestUtils.invokeMethod(traceService, "flushNow");

        jdbc.update("INSERT INTO ai_proactive_hint_event(uid,pid,problem_fingerprint,constraint_id,category,event_type) VALUES "
                + "('u1',1,'fp','c1','MOD','SHOWN'),"
                + "('u1',2,'fp','c2','MOD','SHOWN'),"
                + "('u1',3,'fp','c3','MOD','SHOWN'),"
                + "('u1',4,'fp','c4','MOD','SHOWN'),"
                + "('u1',1,'fp','c1','MOD','CLICKED'),"
                + "('u1',2,'fp','c2','MOD','DISMISSED'),"
                + "('u1',3,'fp','c3','MOD','MUTE_TODAY')");

        long base = fixedNow - 60_000L;
        int[] wallMs = {1000, 2000, 3000, 8000};
        int[] runMs = {10, 20, 30, 500};
        for (int i = 0; i < wallMs.length; i++) {
            jdbc.update("INSERT INTO judge(status, time, submit_time, gmt_modified) VALUES (?, ?, ?, ?)",
                    0, runMs[i], new Timestamp(base), new Timestamp(base + wallMs[i]));
        }
        jdbc.update("INSERT INTO judge(status, time, submit_time, gmt_modified) VALUES (5, 0, ?, ?)",
                new Timestamp(base), new Timestamp(base + 30_000));
        jdbc.update("INSERT INTO judge(status, time, submit_time, gmt_modified) VALUES (7, 0, ?, ?)",
                new Timestamp(base), new Timestamp(base + 40_000));

        Map<String, Object> cached = manager.getOpsMetrics(7, false);
        Map<?, ?> rag = (Map<?, ?>) cached.get("rag");
        assertEquals(3L, rag.get("taggedSearches"));
        assertEquals(1L, rag.get("zeroHitSearches"));
        assertEquals(0.3333, rag.get("zeroHitRate"));
        assertEquals(270L, rag.get("avgRagMs"));

        Map<?, ?> cbm = (Map<?, ?>) cached.get("cbm");
        assertEquals(4L, cbm.get("shown"));
        assertEquals(1L, cbm.get("clicked"));
        assertEquals(1L, cbm.get("dismissed"));
        assertEquals(1L, cbm.get("muteToday"));
        assertEquals(0.25, cbm.get("clickRate"));
        assertEquals(0.25, cbm.get("dismissRate"));

        Map<?, ?> ai = (Map<?, ?>) cached.get("aiLatency");
        assertEquals(5L, ai.get("totalCalls"));
        assertEquals(1L, ai.get("errorCalls"));
        assertEquals(0.2, ai.get("failureRate"));
        assertEquals(300, ai.get("p50Ms"));
        assertEquals(1200, ai.get("p95Ms"));

        Map<?, ?> judge = (Map<?, ?>) cached.get("judge");
        assertEquals(6L, judge.get("totalSubmissions"));
        assertEquals(4L, judge.get("finishedSubmissions"));
        assertEquals(2L, judge.get("pendingOrErrorSubmissions"));
        assertEquals(2000L, judge.get("p50WallMs"));
        assertEquals(8000L, judge.get("p95WallMs"));
        assertEquals(500L, judge.get("p95RunMs"));

        when(druid.getActiveCount()).thenReturn(12);
        Map<String, Object> stillCached = manager.getOpsMetrics(7, false);
        assertEquals(3, ((Map<?, ?>) stillCached.get("dbPool")).get("activeCount"));

        Map<String, Object> refreshed = manager.getOpsMetrics(7, true);
        assertEquals(12, ((Map<?, ?>) refreshed.get("dbPool")).get("activeCount"));
        assertTrue(((Number) ((Map<?, ?>) refreshed.get("dbPool")).get("maxActive")).intValue() == 200);
    }
}
