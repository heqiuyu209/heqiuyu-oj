package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.manager.admin.training.AdminTrainingManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO.Content;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CodeforcesTrainingImportManagerTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CodeforcesDataClient client = mock(CodeforcesDataClient.class);
    private final CodeforcesStatementClient statements = new CodeforcesStatementClient();
    private final RemoteCaptureManager capture = mock(RemoteCaptureManager.class);
    private final AdminTrainingManager trainings = mock(AdminTrainingManager.class);
    private final CodeforcesTrainingImportManager importer = new CodeforcesTrainingImportManager(jdbc,
            mock(PlatformTransactionManager.class), client, statements, mock(RemoteCatalogManager.class),
            capture, trainings, mock(TrainingProblemEntityService.class));

    private static final CodeforcesTrainingImportManager.Task A = task("A", "First", 12L);
    private static final CodeforcesTrainingImportManager.Task B = task("B", "Second", null);

    @Test
    void parsesTheWholePageWithOriginalSamplesAndLimits() {
        String html = statement("A", "First") + statement("B", "Second");
        String key = B.key;
        Content content = statements.preview(CodeforcesTrainingImportManager.splitPage(html, Arrays.asList(A, B))
                .get("B").outerHtml(), key, CodeforcesStatementClient.sourceUrl(key));
        assertEquals("Second", content.getTitle());
        assertEquals(500, content.getTimeLimit());
        assertEquals(64, content.getMemoryLimit());
        assertEquals("<input>2\n3</input><output>5</output>", content.getExamples());
        assertFalse(content.getDescription().contains("<script"));
    }

    @Test
    void rejectsWrongTitleOrDuplicateIndex() {
        List<CodeforcesTrainingImportManager.Task> tasks = Arrays.asList(A, B);
        assertThrows(ObjectiveException.class,
                () -> CodeforcesTrainingImportManager.splitPage(statement("A", "Different contest"), tasks));
        assertThrows(ObjectiveException.class,
                () -> CodeforcesTrainingImportManager.splitPage(statement("B", "Second") + statement("B", "Second"), tasks));
    }

    @Test
    void acceptsTheApostropheDifferenceInTheRoundFiveCatalogue() {
        List<CodeforcesTrainingImportManager.Task> tasks = Collections.singletonList(task("A", "Chat Servers Outgoing Traffic", null));
        assertTrue(CodeforcesTrainingImportManager.splitPage(
                statement("A", "Chat Server's Outgoing Traffic"), tasks).containsKey("A"));
    }

    @Test
    void missingProblemPreventsCreationAndCaptureCanCompleteThePlan() throws Exception {
        when(client.contests()).thenReturn(new ObjectMapper().readTree("[{\"id\":4,\"name\":\"Round 4\",\"phase\":\"FINISHED\"}]"));
        when(jdbc.query(contains("FROM remote_catalog_problem c LEFT JOIN"),
                org.mockito.ArgumentMatchers.<RowMapper<CodeforcesTrainingImportManager.Task>>any(), eq(4)))
                .thenAnswer(call -> Arrays.asList(task("A", "First", 12L), task("B", "Second", null)));
        when(capture.trainingCaptureEnabled()).thenReturn(true);

        assertEquals(false, importer.preview(4, null).get("ready"));
        assertThrows(ObjectiveException.class, () -> importer.create(4, 7L, null));
        verifyNoInteractions(trainings);
        assertEquals(true, importer.preview(4, statement("B", "Second")).get("ready"));
        when(capture.trainingCaptureEnabled()).thenReturn(false);
        assertEquals(false, importer.preview(4, statement("B", "Second")).get("ready"));
    }

    @Test
    void importedRoundReturnsExistingTrainingWithoutMutationsOrSourceRequest() {
        when(jdbc.queryForList("SELECT training_id FROM codeforces_training_import WHERE contest_id=?",
                Long.class, 4)).thenReturn(Collections.singletonList(23L));
        assertEquals(23L, importer.preview(4, null).get("trainingId"));
        assertEquals(false, importer.create(4, null, null).get("created"));
        verifyNoInteractions(client, trainings, capture);
    }

    private static CodeforcesTrainingImportManager.Task task(String index, String title, Long pid) {
        return new CodeforcesTrainingImportManager.Task("cf:contest:4:" + index, index, title, "CF-4" + index,
                pid, pid != null);
    }

    private static String statement(String index, String title) {
        return "<div class='problem-statement'><div class='header'><div class='title'>" + index + ". " + title
                + "</div><div class='time-limit'>0.5 second</div><div class='memory-limit'>64 megabytes</div></div>"
                + "<div><p>Find the sum.</p><script>unsafe()</script></div>"
                + "<div class='input-specification'>Two integers</div><div class='output-specification'>Sum</div>"
                + "<div class='sample-tests'><div class='input'><pre>2<br>3</pre></div>"
                + "<div class='output'><pre>5</pre></div></div></div>";
    }
}
