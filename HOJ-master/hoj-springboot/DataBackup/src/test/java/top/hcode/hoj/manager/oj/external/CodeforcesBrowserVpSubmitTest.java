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
    void standardMapsCppPythonPyPyAndJavaAndRejectsUnsupported() {
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("C++"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("C++ With O2"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("C++ 17 With O2"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("GNU C++"));
        assertEquals("17", CodeforcesBrowserSubmitManager.standard("G++"));
        assertEquals("20", CodeforcesBrowserSubmitManager.standard("GNU G++20 11.2.0 (64 bit, winlibs)"));
        assertEquals("23", CodeforcesBrowserSubmitManager.standard("C++23"));
        assertEquals("PY3", CodeforcesBrowserSubmitManager.standard("Python3"));
        assertEquals("PY3", CodeforcesBrowserSubmitManager.standard("Python 3"));
        assertEquals("PY3", CodeforcesBrowserSubmitManager.standard("Python 3.9.1"));
        assertEquals("PY3", CodeforcesBrowserSubmitManager.standard("Python 3.8.10"));
        assertEquals("PYPY3", CodeforcesBrowserSubmitManager.standard("PyPy3"));
        assertEquals("PYPY3", CodeforcesBrowserSubmitManager.standard("PyPy 3.7 (7.3.0)"));
        assertEquals("PYPY3", CodeforcesBrowserSubmitManager.standard("PyPy 3-64"));
        assertEquals("PYPY3", CodeforcesBrowserSubmitManager.standard("PyPy 3.10 (7.3.15, 64bit)"));
        assertEquals("JAVA", CodeforcesBrowserSubmitManager.standard("Java"));
        assertEquals("JAVA", CodeforcesBrowserSubmitManager.standard("Java 1.8.0_241"));
        assertEquals("JAVA", CodeforcesBrowserSubmitManager.standard("Java 11.0.6"));
        assertEquals("JAVA", CodeforcesBrowserSubmitManager.standard("Java 21 64bit"));
        assertNull(CodeforcesBrowserSubmitManager.standard("JavaScript V8 4.8.0"));
        assertNull(CodeforcesBrowserSubmitManager.standard("JavaScript"));
        assertNull(CodeforcesBrowserSubmitManager.standard("Python 2.7.18"));
        assertNull(CodeforcesBrowserSubmitManager.standard("PyPy 2.7"));
        assertNull(CodeforcesBrowserSubmitManager.standard("GNU G++14 6.4.0"));
        assertNull(CodeforcesBrowserSubmitManager.standard("Clang++17 Diagnostics"));
    }

    @Test
    void matchesAcceptsMultiLanguageAndRejectsCrossFamilyMismatch() throws Exception {
        long nowMs = 1_700_000_000_000L;
        CodeforcesBrowserSubmitManager manager = new CodeforcesBrowserSubmitManager(
                mock(JdbcTemplate.class), noopTx(), mock(AccessValidator.class),
                mock(JudgeMapper.class), mock(CodeforcesDataClient.class), null) {
            @Override
            protected long now() {
                return nowMs;
            }
        };

        Map<String, Object> job = new HashMap<>();
        job.put("handle_key", "tourist");
        job.put("problem_key", "cf:contest:1900:A");
        job.put("sent_at", new Timestamp(nowMs));

        JsonNode py3Row = JSON.readTree("{\"id\":101,\"creationTimeSeconds\":1700000010,"
                + "\"programmingLanguage\":\"Python 3.8.10\",\"problem\":{\"contestId\":1900,\"index\":\"A\"},"
                + "\"author\":{\"participantType\":\"PRACTICE\",\"members\":[{\"handle\":\"tourist\"}]}}");
        JsonNode pypy3Row = JSON.readTree("{\"id\":102,\"creationTimeSeconds\":1700000010,"
                + "\"programmingLanguage\":\"PyPy 3-64\",\"problem\":{\"contestId\":1900,\"index\":\"A\"},"
                + "\"author\":{\"participantType\":\"PRACTICE\",\"members\":[{\"handle\":\"tourist\"}]}}");
        JsonNode javaRow = JSON.readTree("{\"id\":103,\"creationTimeSeconds\":1700000010,"
                + "\"programmingLanguage\":\"Java 21 64bit\",\"problem\":{\"contestId\":1900,\"index\":\"A\"},"
                + "\"author\":{\"participantType\":\"PRACTICE\",\"members\":[{\"handle\":\"tourist\"}]}}");

        job.put("cpp_standard", "PY3");
        assertTrue(manager.matches(job, py3Row));
        assertFalse(manager.matches(job, pypy3Row));

        job.put("cpp_standard", "PYPY3");
        assertTrue(manager.matches(job, pypy3Row));
        assertFalse(manager.matches(job, py3Row));

        job.put("cpp_standard", "JAVA");
        assertTrue(manager.matches(job, javaRow));
        assertFalse(manager.matches(job, py3Row));
    }

    @Test
    void claimIncludesContestAndVirtualRunScopeFields() {
        long nowMs = 1_700_000_000_000L;
        String claim = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String claimHash = RemoteCatalogManager.hash(claim);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CodeforcesBrowserSubmitManager manager = new CodeforcesBrowserSubmitManager(
                jdbc, noopTx(), mock(AccessValidator.class),
                mock(JudgeMapper.class), mock(CodeforcesDataClient.class), null) {
            @Override
            protected long now() {
                return nowMs;
            }
        };

        Map<String, Object> seed = new HashMap<>();
        seed.put("account_id", 9L);
        seed.put("owner_uid", "u1");
        Map<String, Object> account = new HashMap<>();
        account.put("handle_key", "tourist");
        account.put("username", "alice");

        Map<String, Object> contestJob = new HashMap<>();
        contestJob.put("id", 7L);
        contestJob.put("state", "QUEUED");
        contestJob.put("created_at", new Timestamp(nowMs - 1000L));
        contestJob.put("handle_key", "tourist");
        contestJob.put("claim_hash", claimHash);
        contestJob.put("problem_key", "cf:contest:1900:A");
        contestJob.put("cpp_standard", "PY3");
        contestJob.put("code", "print(1)");
        contestJob.put("code_hash", CodeforcesBrowserSubmitManager.hashCode("print(1)"));
        contestJob.put("cid", 12L);
        contestJob.put("display_id", "A");

        when(jdbc.queryForList(contains("SELECT account_id,owner_uid FROM codeforces_browser_submit"), eq(7L)))
                .thenReturn(Collections.singletonList(seed));
        when(jdbc.queryForList(contains("FROM external_account a JOIN user_info"), eq(9L), eq("u1")))
                .thenReturn(Collections.singletonList(account));
        when(jdbc.queryForList(contains("SELECT * FROM codeforces_browser_submit WHERE id=? FOR UPDATE"), eq(7L)))
                .thenReturn(Collections.singletonList(contestJob));

        Map<String, Object> claimedContest = manager.claim(7L, claim);
        assertEquals("12", claimedContest.get("cid"));
        assertEquals("A", claimedContest.get("displayId"));
        assertNull(claimedContest.get("virtualRunId"));
        assertEquals("PY3", claimedContest.get("standard"));

        Map<String, Object> vpJob = new HashMap<>(contestJob);
        vpJob.put("id", 8L);
        vpJob.remove("cid");
        vpJob.put("virtual_run_id", 42L);
        vpJob.put("display_id", "B");
        Map<String, Object> vrunRow = new HashMap<>();
        vrunRow.put("cid", 15L);
        vrunRow.put("tid", null);

        when(jdbc.queryForList(contains("SELECT account_id,owner_uid FROM codeforces_browser_submit"), eq(8L)))
                .thenReturn(Collections.singletonList(seed));
        when(jdbc.queryForList(contains("SELECT * FROM codeforces_browser_submit WHERE id=? FOR UPDATE"), eq(8L)))
                .thenReturn(Collections.singletonList(vpJob));
        when(jdbc.queryForList(contains("SELECT cid, tid FROM contest_virtual_run WHERE id=? LIMIT 1"), eq(42L)))
                .thenReturn(Collections.singletonList(vrunRow));

        Map<String, Object> claimedVp = manager.claim(8L, claim);
        assertEquals("42", claimedVp.get("virtualRunId"));
        assertEquals("15", claimedVp.get("cid"));
        assertNull(claimedVp.get("tid"));
        assertEquals("B", claimedVp.get("displayId"));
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
