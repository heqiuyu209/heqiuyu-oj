package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class QojCatalogManagerTest {

    @Test
    public void registersProblemAndReturnsNormalizedMetadata() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        QojCatalogManager manager = new QojCatalogManager(jdbc, tx, new ObjectMapper());

        Map<String, Object> result = manager.register(
                "https://qoj.ac/contest/1800/problem/9401",
                "UCup Problem A",
                Arrays.asList("DP", "Graph"));

        assertEquals("qoj:contest:1800:problem:9401", result.get("problemKey"));
        assertEquals("QOJ-1800-9401", result.get("displayId"));
        assertEquals("UCup Problem A", result.get("title"));
        verify(jdbc).update(contains("INSERT INTO remote_qoj_problem"),
                eq("qoj:contest:1800:problem:9401"), eq(9401L), eq(1800L), any(),
                eq("UCup Problem A"), anyString(),
                eq("https://qoj.ac/contest/1800/problem/9401"), anyString(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void listExposesHasTranslationFlag() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        QojCatalogManager manager = new QojCatalogManager(jdbc, tx, new ObjectMapper());

        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM remote_qoj_problem"), eq(Long.class), any()))
                .thenReturn(2L);
        when(jdbc.queryForObject(eq("SELECT COUNT(*) FROM remote_qoj_problem WHERE available=1"), eq(Long.class)))
                .thenReturn(2L);

        Map<String, Object> translated = new HashMap<>();
        translated.put("problem_key", "qoj:problem:100");
        translated.put("title", "Translated");
        translated.put("tags_json", "[\"Math\"]");
        translated.put("statement_hash", "abc");
        translated.put("translation_source_hash", "abc");

        Map<String, Object> untranslated = new HashMap<>();
        untranslated.put("problem_key", "qoj:problem:101");
        untranslated.put("title", "Untranslated");
        untranslated.put("tags_json", "[]");
        untranslated.put("statement_hash", "def");
        untranslated.put("translation_source_hash", null);

        when(jdbc.queryForList(contains("FROM remote_qoj_problem q"), any(Object.class)))
                .thenReturn(Arrays.asList(translated, untranslated));
        when(jdbc.queryForList(contains("FROM problem WHERE problem_id="), anyString()))
                .thenReturn(Collections.emptyList());

        Map<String, Object> response = manager.list(1, null);
        List<Map<String, Object>> records = (List<Map<String, Object>>) response.get("records");
        assertEquals(2, records.size());
        assertTrue((Boolean) records.get(0).get("hasTranslation"));
        assertFalse((Boolean) records.get(1).get("hasTranslation"));
    }

    @Test
    public void rejectsEmptyTrainingImport() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        QojCatalogManager manager = new QojCatalogManager(jdbc, tx, new ObjectMapper());

        assertThrows(ObjectiveException.class,
                () -> manager.importTraining(1800L, "", null, Collections.singletonList("1234")));
        assertThrows(ObjectiveException.class,
                () -> manager.importTraining(1800L, "UCup", null, Collections.emptyList()));
    }

    @Test
    public void listAppliesImportedOnlyExistsFilter() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(jdbc.queryForObject(anyString(), eq(Long.class), any())).thenReturn(0L);
        when(jdbc.queryForObject(eq("SELECT COUNT(*) FROM remote_qoj_problem WHERE available=1"), eq(Long.class))).thenReturn(0L);
        when(jdbc.queryForList(anyString(), any(Object.class))).thenReturn(Collections.emptyList());

        QojCatalogManager manager = new QojCatalogManager(jdbc, tx, new ObjectMapper());
        manager.list(1, null, true);
        verify(jdbc).queryForObject(contains("AND EXISTS (SELECT 1 FROM problem lp"), eq(Long.class), any());

        manager.list(1, null, false);
        verify(jdbc).queryForObject(contains("AND NOT EXISTS (SELECT 1 FROM problem lp"), eq(Long.class), any());
    }
}
