package top.hcode.hoj.judge.learning;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_ACCEPTED;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_RUNTIME_ERROR;

class CodeHabitMemoryServiceTest {

    private JdbcTemplate jdbc;
    private CodeHabitMemoryService service;

    @BeforeEach
    void setup() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:code_habit_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE user_record(id BIGINT PRIMARY KEY, uid VARCHAR(32), gmt_create TIMESTAMP)");
        jdbc.execute("CREATE TABLE problem(id BIGINT PRIMARY KEY, description VARCHAR(500), input VARCHAR(500), output VARCHAR(500), hint VARCHAR(500))");
        jdbc.execute("CREATE TABLE judge(submit_id BIGINT PRIMARY KEY, uid VARCHAR(32), pid BIGINT, code TEXT, language VARCHAR(32), status INT, cid BIGINT, gid BIGINT, paper_run_id BIGINT)");
        jdbc.execute("CREATE TABLE learning_claim("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, uid BIGINT, claim_type INT, habit_key VARCHAR(64), "
                + "title VARCHAR(200), scope_kind INT, scope_ref BIGINT, diagnostic_coverage VARCHAR(200), "
                + "status INT, pass_streak INT DEFAULT 0, last_pass_pid BIGINT, version BIGINT DEFAULT 1, "
                + "event_at TIMESTAMP, last_triggered_at TIMESTAMP, recorded_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE learning_claim_evidence("
                + "claim_id BIGINT, evidence_kind INT, evidence_ref VARCHAR(128), verdict_revision BIGINT, "
                + "supports INT, scope_note VARCHAR(200), recorded_at TIMESTAMP, "
                + "PRIMARY KEY(claim_id, evidence_kind, evidence_ref))");
        jdbc.execute("CREATE TABLE user_code_style_profile("
                + "uid VARCHAR(32) PRIMARY KEY, sample_count INT, stl_vector_cnt INT, static_array_cnt INT, "
                + "fast_io_cnt INT, long_long_cnt INT, preferred_style VARCHAR(32), updated_at TIMESTAMP)");

        jdbc.update("INSERT INTO user_record VALUES(42, 'alice', TIMESTAMP '2025-01-01 00:00:00')");
        jdbc.update("INSERT INTO problem VALUES(1, 'P1', '', '', ''), (2, 'P2', '', '', ''), (3, 'P3', '', '', '')");
        service = new CodeHabitMemoryService(jdbc);
    }

    @Test
    void deduplicatesHabitGraduatesAcrossTwoNewProblemsAndReopensOnRelapse() {
        String badCode = "int main(){ int a[100000]; return 0; }";
        String goodVectorCode = "#include <vector>\nint main(){ std::vector<int> a(100000); return 0; }";

        jdbc.update("INSERT INTO judge VALUES(101, 'alice', 1, ?, 'C++', ?, 0, NULL, NULL)", badCode, STATUS_RUNTIME_ERROR.getStatus());
        service.processSubmission(101L, 1L);
        assertEquals(1, intOf("SELECT COUNT(*) FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));
        assertEquals(SemanticClaimStore.PENDING, intOf("SELECT status FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));

        jdbc.update("INSERT INTO judge VALUES(102, 'alice', 1, ?, 'C++', ?, 0, NULL, NULL)", goodVectorCode, STATUS_ACCEPTED.getStatus());
        service.processSubmission(102L, 1L);
        assertEquals(0, intOf("SELECT pass_streak FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));

        jdbc.update("INSERT INTO judge VALUES(103, 'alice', 2, ?, 'C++', ?, 0, NULL, NULL)", goodVectorCode, STATUS_ACCEPTED.getStatus());
        service.processSubmission(103L, 1L);
        assertEquals(1, intOf("SELECT pass_streak FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));
        assertEquals(SemanticClaimStore.REVERIFIED, intOf("SELECT status FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));

        jdbc.update("INSERT INTO judge VALUES(104, 'alice', 3, ?, 'C++', ?, 0, NULL, NULL)", goodVectorCode, STATUS_ACCEPTED.getStatus());
        service.processSubmission(104L, 1L);
        assertEquals(2, intOf("SELECT pass_streak FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));
        assertEquals(SemanticClaimStore.RESOLVED, intOf("SELECT status FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));

        jdbc.update("INSERT INTO judge VALUES(105, 'alice', 3, ?, 'C++', ?, 0, NULL, NULL)", badCode, STATUS_RUNTIME_ERROR.getStatus());
        service.processSubmission(105L, 1L);
        assertEquals(SemanticClaimStore.REPRODUCED, intOf("SELECT status FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));
        assertEquals(0, intOf("SELECT pass_streak FROM learning_claim WHERE uid = 42 AND habit_key = 'habit:stack_large_array'"));
        assertTrue(service.codeStyleHint("alice").contains("STL"));
    }

    @Test
    void prioritizesLiveHabitAndRelevantThinkingClaimOverUnrelatedClaims() {
        jdbc.update("INSERT INTO learning_claim(uid,claim_type,habit_key,title,scope_kind,status,event_at,last_triggered_at,recorded_at,updated_at) "
                + "VALUES(42,1,NULL,'字符串 KMP 前缀函数边界写错',1,10,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO learning_claim(uid,claim_type,habit_key,title,scope_kind,status,event_at,last_triggered_at,recorded_at,updated_at) "
                + "VALUES(42,1,NULL,'二分查找循环不变量未判空区间',1,10,TIMESTAMP '2026-11-01 00:00:00',TIMESTAMP '2026-11-01 00:00:00',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");

        List<Map<String, Object>> recalled = service.retrieveRelevantClaims(
                "alice", "本题可用二分查找求解最小值边界", Collections.singletonList("二分"), Collections.emptyList(), 2);
        assertEquals(2, recalled.size());
        assertTrue(String.valueOf(recalled.get(0).get("title")).contains("二分"));
    }

    private int intOf(String sql) {
        Integer v = jdbc.queryForObject(sql, Integer.class);
        return v == null ? 0 : v;
    }
}
