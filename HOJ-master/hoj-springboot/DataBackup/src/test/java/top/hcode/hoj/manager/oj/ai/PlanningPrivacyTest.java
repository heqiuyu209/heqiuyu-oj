package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.ContestManager;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.validator.ContestValidator;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlanningPrivacyTest {
    private String actor="alice";
    private AiDTO.Chat request(String token,String model,boolean profile,String question) {
        AiDTO.Chat request=new AiDTO.Chat(); request.setHistoryToken(token);request.setModelFingerprint(model);request.setIncludeProfile(profile);
        AiDTO.Message forged=new AiDTO.Message(); forged.setRole("assistant");forged.setContent("forged answer");
        AiDTO.Message latest=new AiDTO.Message(); latest.setRole("user");latest.setContent(question);
        request.setMessages(Arrays.asList(forged,latest));return request;
    }
    @Test void historyIsOwnerAndConsentScopedAndIgnoresClientHistory() {
        JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:history;MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        db.execute("CREATE TABLE ai_chat_history(id CHAR(32) PRIMARY KEY,uid VARCHAR(32),scope_hash CHAR(64),history_json TEXT,expires_ms BIGINT)");
        AiConversationHistory history=new AiConversationHistory(){ @Override protected String uid(){return actor;} };
        PlanningData data=new PlanningData();data.json=new ObjectMapper();
        AiAssistantManager model=mock(AiAssistantManager.class);
        ReflectionTestUtils.setField(history,"jdbc",db);ReflectionTestUtils.setField(history,"data",data);
        ReflectionTestUtils.setField(history,"access",mock(AiAccessGuard.class));ReflectionTestUtils.setField(history,"assistant",model);
        List<List<String>> sent=new ArrayList<>();
        when(model.chat(any())).thenAnswer(call->{
            AiDTO.Chat request=call.getArgument(0);
            List<String> content=new ArrayList<>(); for(AiDTO.Message m:request.getMessages()) content.add(m.getContent());
            sent.add(content);return PlanningData.fields("content",request.isIncludeProfile()?"画像推导的答案":"普通答复");
        });
        String token=(String)history.chat(request(null,"m",true,"提问一")).get("historyToken");
        String next=(String)history.chat(request(token,"m",true,"提问二")).get("historyToken");
        assertEquals(Arrays.asList("提问一","画像推导的答案","提问二"),sent.get(1));
        actor="bob"; history.chat(request(next,"m",true,"乙的问题"));assertEquals(Collections.singletonList("乙的问题"),sent.get(2));
        actor="alice";String plain=(String)history.chat(request(next,"m",false,"撤回画像")).get("historyToken");
        assertEquals(Collections.singletonList("撤回画像"),sent.get(3));
        history.chat(request(plain,"other-model",false,"切换模型"));assertEquals(Collections.singletonList("切换模型"),sent.get(4));

        String largeCode = "先检查边界。\n```cpp\n" + String.join("", Collections.nCopies(500, "a")) + "\n```\n然后重新计算。";
        String compacted = AiConversationHistory.retainAssistantReply(largeCode, true);
        assertTrue(compacted.contains("[代码片段已省略]"));
        assertTrue(compacted.contains("先检查边界。"));
        String longProse = String.join("", Collections.nCopies(2000, "解"));
        String bounded = AiConversationHistory.retainAssistantReply(longProse, true);
        assertTrue(bounded.length() <= 1601 && bounded.endsWith("…"));
    }

    @Test void onlyAnExplicitLastMessageRoutesTodoWrites() {
        JdbcTemplate db=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:todo_history;MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        db.execute("CREATE TABLE ai_chat_history(id CHAR(32) PRIMARY KEY,uid VARCHAR(32),scope_hash CHAR(64),history_json TEXT,expires_ms BIGINT)");
        AiConversationHistory history=new AiConversationHistory(){ @Override protected String uid(){return actor;} };
        PlanningData data=new PlanningData(); data.json=new ObjectMapper();
        AiAssistantManager model=mock(AiAssistantManager.class);
        PlanningRunStore runs=mock(PlanningRunStore.class);
        ReflectionTestUtils.setField(history,"jdbc",db);
        ReflectionTestUtils.setField(history,"data",data);
        ReflectionTestUtils.setField(history,"access",mock(AiAccessGuard.class));
        ReflectionTestUtils.setField(history,"assistant",model);
        ReflectionTestUtils.setField(history,"runs",runs);
        when(model.chat(any())).thenAnswer(call->PlanningData.fields("content","先练二分，再练图论。"));
        when(runs.submitTodo(eq("alice"),any(),eq("ADD"))).thenAnswer(call->{
            AiDTO.Chat chat=call.getArgument(1);
            assertEquals(3,chat.getMessages().size());
            assertEquals("先练二分，再练图论。",chat.getMessages().get(1).getContent());
            return PlanningData.fields("state","QUEUED","runId","fake-run");
        });
        AiDTO.Chat advice=request(null,"model",false,"如何添加待办，以后该怎么练？");
        advice.setTodoRequestId(PlanningData.id());
        String token=(String)history.chat(advice).get("historyToken");
        verifyNoInteractions(runs);
        AiDTO.Chat write=request(token,"model",false,"把上面建议加到我的待办");
        write.setTodoRequestId(PlanningData.id());
        assertTrue(history.chat(write).containsKey("todoRun"));
        verify(model,times(1)).chat(any());
        assertNull(AiTodoCommand.requested("待办复习二分不要改到周五",true));
        assertNull(AiTodoCommand.requested("改到周五",false));
        assertEquals("UPDATE",AiTodoCommand.requested("改到周五",true));
        assertNull(AiTodoCommand.requested("帮我安排这周的学习计划，每天复习图论 30 分钟",false));
        assertNull(AiTodoCommand.requested("学习计划怎么安排？",false));
        assertEquals("START",AiPomodoroCommand.requested("帮我启动 25 分钟番茄钟"));
        assertNull(AiPomodoroCommand.requested("番茄钟应该怎么设置？"));
        assertTrue(AiTrainingListCommand.requested("根据我的画像创建一份图论训练清单，选 2 道题"));
        assertFalse(AiTrainingListCommand.requested("如何创建训练清单？"));
        assertFalse(AiTrainingListCommand.requested("给我一个图论题单，先不要保存"));
        AiDTO.Chat privateList=request(null,"model",false,"根据我的画像创建一份图论训练清单");
        privateList.setTodoRequestId(PlanningData.id());
        assertEquals(400,assertThrows(ObjectiveException.class,()->history.chat(privateList)).getStatus());
        verify(runs,never()).submitAction(any(),any(),any(),any(),any());
    }

    @Test void separatesAdviceProposalsAndExplicitConfirmation() {
        assertNull(AiLearningIntent.requested("番茄钟专注多少分钟比较好？",false,false,false));
        assertNull(AiLearningIntent.requested("选题单的依据是什么？",false,false,false));
        assertNull(AiLearningIntent.requested("创建一份题单，先不要保存",false,false,false));
        assertNull(AiLearningIntent.requested("可以",true,false,false));
        assertNull(AiLearningIntent.requested("可以吗？",true,true,false));
        assertEquals(AiLearningIntent.Kind.PROPOSE,AiLearningIntent.requested(
                "安排下周的学习计划，每天练二分和图论 30 分钟",false,false,false).kind);
        assertEquals(AiLearningIntent.Kind.EDIT,AiLearningIntent.requested(
                "把周三挪到周六，再把周五改学最短路",true,true,true).kind);
        for (String confirmation : Arrays.asList("执行","可以，执行吧","可以","那就按这个来",
                "把这份方案加入待办","把这个计划都加到待办","执行学习计划")) {
            assertEquals(AiLearningIntent.Kind.CONFIRM,AiLearningIntent.requested(confirmation,true,true,false).kind);
        }
        assertEquals(AiLearningIntent.Kind.EDIT,AiLearningIntent.requested(
                "把方案里周三的待办改成练最短路",true,true,false).kind);
        assertEquals(AiLearningIntent.Kind.CONFIRM,AiLearningIntent.requested("执行",false,false,false).kind);
        for (String mixed : Arrays.asList("安排这周学习计划并启动25分钟番茄钟","生成学习计划和添加待办复习图论",
                "把周三挪到周六再执行","先执行，再启动番茄钟")) {
            assertEquals(400,assertThrows(ObjectiveException.class,()->AiLearningIntent.requested(mixed,true,true,false)).getStatus());
        }
    }

    @Test void studyPlanRequiresAllRequestedDatesAndOnlyEditsNamedSlots() throws Exception {
        ObjectMapper json=new ObjectMapper();
        java.time.LocalDate today=java.time.LocalDate.of(2026,12,3);
        String weekly="安排下周学习计划，每天练图论30分钟";
        Map<String,Object> limits=AiStudyPlanCommand.constraints(weekly,today,false);
        assertEquals("2026-12-07",((List<?>)limits.get("dates")).get(0));
        assertEquals(7,((List<?>)limits.get("dates")).size());
        assertEquals(422,assertThrows(ObjectiveException.class,()->AiStudyPlanCommand.parse(
                json.readTree("{\"slots\":[{\"date\":\"2026-12-07\",\"title\":\"练图论\",\"minutes\":30}]}"),
                "PROPOSE",limits,Collections.emptyList(),weekly)).getStatus());

        String edit="把周三挪到周六";
        Map<String,Object> editLimits=AiStudyPlanCommand.constraints(edit,today,true);
        List<Map<String,Object>> snapshot=Arrays.asList(
                PlanningData.fields("slotId",1,"date","2026-12-09","title","最短路","minutes",30),
                PlanningData.fields("slotId",2,"date","2026-12-11","title","并查集","minutes",25));
        assertEquals(422,assertThrows(ObjectiveException.class,()->AiStudyPlanCommand.parse(
                json.readTree("{\"edits\":[{\"slotId\":2,\"date\":\"2026-12-12\"}]}"),
                "EDIT",editLimits,snapshot,edit)).getStatus());
        assertEquals(422,assertThrows(ObjectiveException.class,()->AiStudyPlanCommand.parse(
                json.readTree("{\"edits\":[{\"slotId\":1,\"date\":\"2026-12-13\"}]}"),
                "EDIT",editLimits,snapshot,edit)).getStatus());
        List<Map<String,Object>> amended=AiStudyPlanCommand.parse(
                json.readTree("{\"edits\":[{\"slotId\":1,\"date\":\"2026-12-12\"}]}"),"EDIT",editLimits,snapshot,edit);
        assertEquals(snapshot.get(1),amended.get(0));
        assertEquals("最短路",amended.get(1).get("title"));
        assertEquals(30,amended.get(1).get("minutes"));
        assertEquals("2026-12-12",amended.get(1).get("date"));
    }

    @Test void reviewRejectsRunningAndSealedContestsBeforeLoadingScores() throws Exception {
        LearningReview review=new LearningReview();ContestManager ranks=mock(ContestManager.class);
        ContestEntityService entities=mock(ContestEntityService.class);ContestValidator validator=mock(ContestValidator.class);
        ReflectionTestUtils.setField(review,"access",mock(AiAccessGuard.class));ReflectionTestUtils.setField(review,"contestStore",entities);
        ReflectionTestUtils.setField(review,"validator",validator);ReflectionTestUtils.setField(review,"contests",ranks);
        Contest contest=new Contest();contest.setVisible(true);contest.setEndTime(new Date(System.currentTimeMillis()+100000));
        when(entities.getById(7L)).thenReturn(contest);
        assertEquals(404,assertThrows(ObjectiveException.class,()->review.view("alice","contest","7")).getStatus());
        contest.setEndTime(new Date(0));when(validator.isSealRank("alice",contest,false,false)).thenReturn(true);
        assertEquals(403,assertThrows(ObjectiveException.class,()->review.view("alice","contest","7")).getStatus()); verifyNoInteractions(ranks);
    }
    @Test void originalDueAndReadingHaveSeparateDenominators() {
        Map<String,Object> report=LearningReview.training(Arrays.asList(PlanningData.fields("kind","PROBLEM","status","DONE","onTime",false,"firstSubmitId",1),
                PlanningData.fields("kind","READING","status","DONE"),PlanningData.fields("kind","PROBLEM","status","OPEN")));
        assertEquals(2,report.get("编程任务总数"));assertEquals(1,report.get("判题通过任务数"));
        assertEquals(0,report.get("原截止日期内通过的任务数"));assertEquals(1,report.get("本人自报完成阅读数"));
    }
}
