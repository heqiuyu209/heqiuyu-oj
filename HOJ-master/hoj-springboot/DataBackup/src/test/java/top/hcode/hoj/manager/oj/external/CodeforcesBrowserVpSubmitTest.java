package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import top.hcode.hoj.mapper.JudgeMapper;
import top.hcode.hoj.validator.AccessValidator;

import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CodeforcesBrowserVpSubmitTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static PlatformTransactionManager noopTx() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return tx;
    }

    @Test
    void standardMapsPlainCppAndExplicitVersions() {
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("C++"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("C++ With O2"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("GNU C++"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("G++"));
        assertEquals("20", CodeforcesBrowserSubmitManager.standard("GNU G++20 11.2.0 (64 bit, winlibs)"));
        assertEquals("23", CodeforcesBrowserSubmitManager.standard("C++23"));
        assertNull(CodeforcesBrowserSubmitManager.standard("Python 3"));
    }

    @Test
    void matchesAllowsVirtualOnlyForVpJobs() throws Exception {
        long nowMs = 1_700_000_000_000L;
        CodeforcesBrowserSubmitManager manager = new CodeforcesBrowserSubmitManager(
                mock(JdbcTemplate.class), noopTx(), mock(AccessValidator.class),
                mock(JudgeMapper.class), mock(CodeforcesDataClient.class), null) {
            @Override
            protected long now() {
                return nowMs;
            }
        };
        JsonNode row = JSON.readTree("{\"id\":999,\"creationTimeSeconds\":1700000010,"
                + "\"programmingLanguage\":\"GNU C++17\",\"problem\":{\"contestId\":1900,\"index\":\"A\"},"
                + "\"author\":{\"participantType\":\"VIRTUAL\",\"members\":[{\"handle\":\"tourist\"}]}}");

        Map<String, Object> vpJob = new HashMap<>();
        vpJob.put("handle_key", "tourist");
        vpJob.put("cpp_standard", "17");
        vpJob.put("problem_key", "cf:contest:1900:A");
        vpJob.put("sent_at", new Timestamp(nowMs));
        vpJob.put("virtual_run_id", 42L);
        assertTrue(manager.matches(vpJob, row));

        Map<String, Object> practiceJob = new HashMap<>(vpJob);
        practiceJob.remove("virtual_run_id");
        assertFalse(manager.matches(practiceJob, row));
    }

    @Test
    void finishWritesBackToVirtualRunSubmissionAndClearsCode() throws Exception {
        long nowMs = 1_700_000_000_000L;
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CodeforcesBrowserSubmitManager manager = new CodeforcesBrowserSubmitManager(
                jdbc, noopTx(), mock(AccessValidator.class),
                mock(JudgeMapper.class), mock(CodeforcesDataClient.class), null) {
            @Override
            protected long now() {
                return nowMs;
            }
        };

        Map<String, Object> slot = new HashMap<>();
        slot.put("slot_id", 3L);
        slot.put("problem_id", "CF-1900A");
        when(jdbc.queryForList(contains("FROM virtual_run_problem WHERE run_id=? AND pid=?"), eq(42L), eq(10L)))
                .thenReturn(Collections.singletonList(slot));

        Map<String, Object> job = new HashMap<>();
        job.put("id", 5L);
        job.put("pid", 10L);
        job.put("remote_id", 888L);
        job.put("virtual_run_id", 42L);
        job.put("owner_uid", "u1");
        job.put("problem_key", "cf:contest:1900:A");
        job.put("source_language", "GNU C++17");
        JsonNode row = JSON.readTree("{\"id\":888,\"creationTimeSeconds\":1700000010,\"programmingLanguage\":\"GNU C++17\"}");

        manager.finish(job, Collections.emptyMap(), row, "OK", 0);
        verify(jdbc).update(contains("INSERT INTO virtual_run_submission"),
                eq(42L), eq(3L), eq(888L), any(Timestamp.class), eq(0), eq("GNU C++17"));
        verify(jdbc).update(contains("SET state='COMPLETED',verdict=?,submit_id=NULL,code=''"),
                eq("OK"), any(Timestamp.class), eq(5L));
    }

    @Test
    void canSendRejectsExpiredVpWindow() {
        long nowMs = 1_700_000_500_000L;
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CodeforcesBrowserSubmitManager manager = new CodeforcesBrowserSubmitManager(
                jdbc, noopTx(), mock(AccessValidator.class),
                mock(JudgeMapper.class), mock(CodeforcesDataClient.class), null) {
            @Override
            protected long now() {
                return nowMs;
            }
        };
        Map<String, Object> run = new HashMap<>();
        run.put("id", 42L);
        run.put("cid", 1L);
        run.put("tid", null);
        run.put("cf_round_id", 1900);
        run.put("cf_account_id", 9L);
        run.put("started_at", new Timestamp(nowMs - 10_000_000L));
        run.put("ends_at", new Timestamp(nowMs - 1_000L));
        when(jdbc.queryForList(contains("FROM contest_virtual_run WHERE id=? AND uid=?"), eq(42L), eq("u1")))
                .thenReturn(Collections.singletonList(run));

        Map<String, Object> job = new HashMap<>();
        job.put("pid", 10L);
        job.put("virtual_run_id", 42L);
        job.put("owner_uid", "u1");
        job.put("account_id", 9L);
        job.put("problem_key", "cf:contest:1900:A");
        assertFalse(manager.canSend(job));
    }
}
