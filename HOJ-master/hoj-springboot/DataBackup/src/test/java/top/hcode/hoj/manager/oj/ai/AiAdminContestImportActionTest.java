package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.manager.oj.external.RemoteContestImportManager;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AiAdminContestImportActionTest {
    private JdbcTemplate jdbc;
    private RemoteContestImportManager importer;
    private AiAdminContestImportAction action;

    @BeforeEach
    void setup() {
        jdbc = mock(JdbcTemplate.class);
        importer = mock(RemoteContestImportManager.class);
        action = new AiAdminContestImportAction();
        ReflectionTestUtils.setField(action, "jdbc", jdbc);
        ReflectionTestUtils.setField(action, "importer", importer);
    }

    @Test
    void regularUserNeverTriggersAdminContestImport() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("stu1"))).thenReturn(0);
        Map<String, Object> result = action.tryHandle("stu1", "帮我把2025年西安站ICPC区域赛导入到比赛里面，我自己设置比赛的开始时间和结束时间", "tok");
        assertNull(result);
        verifyNoInteractions(importer);
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminXcpcioImportReturnsDraftWithoutMutatingDatabase() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("admin1"))).thenReturn(1);
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("source", "XCPCIO");
        candidate.put("contestKey", "icpc/50th/xian");
        candidate.put("title", "ICPC 50TH XIAN");
        Map<String, Object> searchRes = new LinkedHashMap<>();
        searchRes.put("items", Collections.singletonList(candidate));
        when(importer.search(eq("XCPCIO"), argThat(k -> k.contains("2025") && k.contains("西安"))))
                .thenReturn(searchRes);

        Map<String, Object> previewRes = new LinkedHashMap<>();
        previewRes.put("source", "XCPCIO");
        previewRes.put("contestKey", "icpc/50th/xian");
        previewRes.put("title", "第 50 届 ICPC 国际大学生程序设计竞赛西安站");
        previewRes.put("problemCount", 13);
        previewRes.put("durationSeconds", 18000L);
        previewRes.put("hasGhostBoard", true);
        previewRes.put("directFetchSupported", false);
        when(importer.preview(any())).thenReturn(previewRes);

        Map<String, Object> reply = action.tryHandle(
                "admin1", "帮我把2025年西安站ICPC区域赛导入到比赛里面，我自己设置比赛的开始时间和结束时间", "hist1");
        assertNotNull(reply);
        assertEquals(Boolean.FALSE, reply.get("modelUsed"));
        assertEquals("hist1", reply.get("historyToken"));
        Map<String, Object> draft = (Map<String, Object>) reply.get("contestImportDraft");
        assertNotNull(draft);
        assertEquals("XCPCIO", draft.get("source"));
        assertEquals("icpc/50th/xian", draft.get("contestKey"));
        assertEquals("CONTEST", draft.get("targetType"));
        assertEquals(13, draft.get("problemCount"));
        assertEquals(Boolean.TRUE, draft.get("hasGhostBoard"));
        assertEquals(Boolean.TRUE, draft.get("includeGhostBoard"));
        verify(importer, never()).importContestOrTraining(any());
        verify(importer, never()).importContestOrTraining(any(), any(), any());
    }

    @Test
    void parsesAtCoderTrainingIntent() {
        AiAdminContestImportAction.Intent intent = AiAdminContestImportAction.parseIntent("把 abc489 导入为训练");
        assertNotNull(intent);
        assertEquals("ATCODER", intent.source);
        assertEquals("abc489", intent.keyword);
        assertEquals("TRAINING", intent.targetType);
    }

    @Test
    void ignoresNonImportQuestions() {
        assertNull(AiAdminContestImportAction.parseIntent("动态规划状态转移怎么写？"));
        assertNull(AiAdminContestImportAction.parseIntent("帮我分析一下 P1000 的时间复杂度"));
    }
}
