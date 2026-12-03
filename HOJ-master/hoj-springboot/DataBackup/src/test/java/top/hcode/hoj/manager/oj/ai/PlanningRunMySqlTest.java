package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.*;
import top.hcode.hoj.pojo.dto.AiDTO;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@EnabledIfEnvironmentVariable(named="HOJ_LOCAL_AGENT_TEST",matches="1")
class PlanningRunMySqlTest {
    String schema,fp;
    JdbcTemplate admin,db;
    PlanningData data=new PlanningData();
    PlanningRunStore store=new PlanningRunStore();
    AiChatPlans chatPlans=new AiChatPlans();
    AiDiagramResults diagrams=new AiDiagramResults();
    PlanningPreferences preferences=new PlanningPreferences();
    PlanningDispatch dispatch=new PlanningDispatch();
    LearningSchedule schedule=new LearningSchedule();
    LearningAccountTasks tasks=new LearningAccountTasks();
    LearningTrainingPlanManager plans=new LearningTrainingPlanManager();
    AiAccessGuard guard=new AiAccessGuard();
    LearningRecommendationManager rec=mock(LearningRecommendationManager.class);
    LearningCandidateStore candidates=mock(LearningCandidateStore.class);
    LocalDate today=LocalDate.now(PlanningCommand.ZONE);
    static void wire(Object target,String name,Object bean) { ReflectionTestUtils.setField(target,name,bean); }

    @BeforeEach void setup() throws Exception {
        schema="hoj_agent_it_"+id();
        String prefix=System.getenv().getOrDefault("HOJ_AGENT_TEST_DB_PREFIX","jdbc:mysql://127.0.0.1:13306/");
        String suffix="?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        String pass=System.getenv("HOJ_LOCAL_MYSQL_PASSWORD");
        admin=new JdbcTemplate(new DriverManagerDataSource(prefix+"mysql"+suffix,"root",pass));
        admin.execute("CREATE DATABASE "+schema+" CHARACTER SET utf8mb4");
        DriverManagerDataSource source=new DriverManagerDataSource(prefix+schema+suffix,"root",pass);
        db=new JdbcTemplate(source);
        assertEquals("REPEATABLE-READ",db.queryForObject("SELECT @@transaction_isolation",String.class));
        for(String file:Arrays.asList("learning-agent.sql","learning-training-plan.sql","learning-account-todos.sql",
                "learning-account-todos.sql","learning-chat-plan.sql","learning-chat-plan.sql","learning-diagram.sql","learning-diagram.sql")) {
            String sql=new String(Files.readAllBytes(Paths.get("../../sqlAndsetting/"+file)),StandardCharsets.UTF_8).replace("USE hoj;","");
            try (Connection connection=source.getConnection(); Statement session=connection.createStatement()) {
                for(String statement:sql.split(";")) if(!statement.trim().isEmpty()) session.execute(statement.trim());
            }
        }
        String[] setup={"CREATE TABLE user_info(uuid varchar(32) PRIMARY KEY,status int)","INSERT INTO user_info VALUES('alice',0),('bob',0)",
            "CREATE TABLE user_role(uid varchar(32),role_id int)","CREATE TABLE auth(id int, permission varchar(32))","CREATE TABLE role_auth(role_id int,auth_id int)",
            "INSERT INTO user_role VALUES('alice',1),('bob',1)","INSERT INTO role_auth VALUES(1,1)","INSERT INTO auth VALUES(1,'submit')",
            "CREATE TABLE contest(id bigint,start_time datetime,end_time datetime)","CREATE TABLE contest_register(cid bigint,uid varchar(32),status int)",
            "CREATE TABLE ai_contest_entry(cid bigint,uid varchar(32))","CREATE TABLE paper_run(contest_id bigint,uid varchar(32))",
            "CREATE TABLE contest_virtual_run(uid varchar(32),started_at datetime,ends_at datetime)",
            "CREATE TABLE judge(submit_id bigint PRIMARY KEY,uid varchar(32),pid bigint,cid bigint,gid bigint,paper_run_id bigint,judger varchar(32),status int,submit_time datetime(3))",
            "CREATE TABLE problem(id bigint PRIMARY KEY,problem_id varchar(32),title varchar(64),auth int,is_group int,gid bigint)",
            "CREATE TABLE ai_user_setting(uid varchar(32),base_url varchar(64),model varchar(32),key_ciphertext varchar(128))",
            "INSERT INTO ai_user_setting VALUES('alice','https://example.invalid','test-model','synthetic')"};
        for(String s:setup) db.execute(s);
        StringRedisTemplate redis=mock(StringRedisTemplate.class, invocation->{
            if("execute".equals(invocation.getMethod().getName())) return 1L;
            if("opsForZSet".equals(invocation.getMethod().getName())) return mock(ZSetOperations.class);
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
        });
        data.json=new ObjectMapper();
        wire(chatPlans,"jdbc",db); wire(chatPlans,"data",data); store.chatPlans=chatPlans;
        wire(diagrams,"jdbc",db); wire(diagrams,"data",data); store.diagrams=diagrams;
        store.candidateVisibility=mock(LearningCandidateVisibility.class);
        wire(guard,"jdbc",db); wire(guard,"redis",redis); wire(guard,"providerLimit",12);
        store.jdbc=db; store.data=data; store.transactions=new DataSourceTransactionManager(source); store.redis=redis; store.access=guard;
        wire(preferences,"jdbc",db);store.preferences=preferences;wire(schedule,"preferences",preferences);
        wire(schedule,"jdbc",db); wire(schedule,"data",data); wire(schedule,"access",guard); wire(schedule,"catalog",new AlgorithmCatalog());
        wire(schedule,"recommendations",rec); wire(schedule,"candidates",candidates);
        wire(dispatch,"store",store); wire(dispatch,"schedule",schedule); wire(dispatch,"tasks",tasks); wire(dispatch,"trainingPlans",plans);
        wire(tasks,"jdbc",db); wire(tasks,"access",guard); wire(tasks,"schedules",schedule);
        wire(plans,"jdbc",db); wire(plans,"access",guard); wire(plans,"recommendations",rec); wire(plans,"json",data.json);
        fp=AiAssistantManager.settingsFingerprint(db.queryForMap("SELECT * FROM ai_user_setting"));
    }
    @AfterEach void cleanup() {
        if(admin!=null && schema.matches("hoj_agent_it_[a-f0-9]{32}")) admin.execute("DROP DATABASE IF EXISTS "+schema);
    }
    PlanningRunStore.Request request(String draft,Integer version) {
        PlanningRunStore.Request r=new PlanningRunStore.Request();
        r.purpose="TRAINING_PLAN"; r.modelFingerprint=fp; r.requestId=id(); r.utterance="安排阅读";
        r.draftRef=draft; r.baseRevision=version; return r;
    }
    ObjectNode create(boolean reading) {
        ObjectNode n=data.json.createObjectNode().put("operation","CREATE").put("minutes",30);
        if(reading) n.put("reading","图论讲义");
        n.putArray("dates").add(today.plusDays(1).toString()); return n;
    }
    ObjectNode move(int from,int to) {
        return data.json.createObjectNode().put("operation","MOVE").put("fromDate",today.plusDays(from).toString()).put("toDate",today.plusDays(to).toString());
    }
    String ready(PlanningRunStore.Request r,ObjectNode args) {
        String run=(String)store.submit("alice",r).get("runId");
        ready(run,args);
        return run;
    }
    void ready(String run,ObjectNode args) {
        String token=id();
        assertNotNull(store.claim(run,token)); store.sending(run,token);
        store.ready(run,token,new AiProviderClient.Completion(args.toString(),Collections.singletonMap("inputTokens",20L)));
    }
    AiDTO.Chat todoRequest(String content,String previous) {
        AiDTO.Chat chat=new AiDTO.Chat();
        chat.setModelFingerprint(fp); chat.setTodoRequestId(id()); chat.setLastTodoRunId(previous);
        AiDTO.Message message=new AiDTO.Message();message.setRole("user");message.setContent(content);
        chat.setMessages(Collections.singletonList(message));
        return chat;
    }

    @Test void pomodoroReturnsOnlyAValidatedActionToTheRequestOwner() {
        AiDTO.Chat chat=todoRequest("启动 35 分钟番茄钟",null);
        String run=(String)store.submitAction("alice",chat,AiPomodoroCommand.PURPOSE,"START",null).get("runId");
        ObjectNode arguments=data.json.createObjectNode().put("action","START").put("focusMinutes",35);
        ready(run,arguments);
        dispatch.dispatch(run);
        Map<String,Object> receipt=store.status("alice",run);
        assertEquals("SUCCEEDED",receipt.get("state"));
        assertEquals(35,((Map<?,?>)receipt.get("timerAction")).get("focusMinutes"));
        assertEquals(receipt,store.submitAction("alice",chat,AiPomodoroCommand.PURPOSE,"START",null));
        assertNull(store.row(run,false).get("utterance"));
        assertThrows(ObjectiveException.class,()->store.status("bob",run));
        assertThrows(ObjectiveException.class,()->AiPomodoroCommand.parse(arguments.put("focusMinutes",1441),"START"));
        assertThrows(ObjectiveException.class,()->AiPomodoroCommand.parse(arguments.put("focusMinutes",35),"PAUSE"));
        String wrong=(String)store.submitAction("alice",todoRequest("启动 35 分钟番茄钟",null),
                AiPomodoroCommand.PURPOSE,"START",null).get("runId");
        assertEquals(422,assertThrows(ObjectiveException.class,()->ready(wrong,arguments.put("focusMinutes",25))).getStatus());
    }

    @Test void practiceCandidateMadePrivateBeforeSendNeverReachesProviderSlot() {
        db.execute("ALTER TABLE user_info ADD username VARCHAR(32)");
        db.update("UPDATE user_info SET username=uuid");
        db.execute("ALTER TABLE problem ADD rating INT, ADD is_remote BOOLEAN, ADD author VARCHAR(32)");
        db.execute("CREATE TABLE problem_tag(pid BIGINT,tid BIGINT)");
        db.execute("CREATE TABLE tag(id BIGINT PRIMARY KEY,name VARCHAR(64),gid BIGINT)");
        db.update("INSERT INTO problem(id,problem_id,title,auth,is_group,rating,is_remote,author) VALUES(7,'G7','Graph practice',1,0,800,FALSE,'coach')");
        db.update("INSERT INTO tag VALUES(12,'图论',NULL)");
        db.update("INSERT INTO problem_tag VALUES(7,12)");
        List<Map<String,Object>> matches=Collections.singletonList(fields("id","PROGRAMMING:7","title","Graph practice",
                "kind","PROGRAMMING","rating",800,"groups",Collections.singletonList(fields("code","graph","name","图论"))));
        Map<String,Object> offer=fields("choices",matches,"external",false,"count",1);
        LearningCandidateVisibility visibility=new LearningCandidateVisibility();
        wire(visibility,"jdbc",db); wire(visibility,"json",data.json); wire(visibility,"catalog",new AlgorithmCatalog());
        store.candidateVisibility=visibility;
        visibility.verify("alice",matches,false);
        String run=(String)store.submitAction("alice",todoRequest("创建一个图论题单",null),
                AiTrainingListCommand.PURPOSE,null,()->offer).get("runId");
        String token=id();
        assertNotNull(store.claim(run,token));
        db.update("UPDATE problem SET auth=2 WHERE id=7");
        assertEquals(409,assertThrows(ObjectiveException.class,()->store.sending(run,token)).getStatus());
        assertEquals("NEW",store.row(run,false).get("phase"));
        assertNull(store.row(run,false).get("model_started_ms"));
        db.update("UPDATE problem SET auth=1,title='Revised title' WHERE id=7");
        assertEquals(409,assertThrows(ObjectiveException.class,()->store.sending(run,token)).getStatus());
    }

    @Test void chatPlanEditsLatestSnapshotThenConfirmsExactlyOnce() throws Exception {
        AiConversationHistory chat=new AiConversationHistory(){ @Override protected String uid(){return "alice";} };
        AiAssistantManager assistant=mock(AiAssistantManager.class);
        wire(chat,"data",data); wire(chat,"jdbc",db); wire(chat,"access",guard); wire(chat,"runs",store);
        wire(chat,"chatPlans",chatPlans); wire(chat,"accountTasks",tasks); wire(chat,"assistant",assistant);
        assertEquals(422,assertThrows(ObjectiveException.class,()->chat.chat(todoRequest("执行",null))).getStatus());
        LocalDate monday=today.with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY));
        Map<String,Object> start=chat.chat(todoRequest("安排下周学习计划，每天练图论30分钟",null));
        String run=(String)((Map<?,?>)start.get("learningRun")).get("runId");
        assertEquals(AiStudyPlanCommand.PURPOSE,store.row(run,false).get("purpose"));
        ObjectNode model=data.json.createObjectNode();
        com.fasterxml.jackson.databind.node.ArrayNode slots=model.putArray("slots");
        for(int i=0;i<7;i++) slots.addObject().put("date",monday.plusDays(i).toString()).put("title","图论练习 "+(i+1)).put("minutes",30);
        ready(run,model);
        dispatch.dispatch(run);
        Map<?,?> proposal=(Map<?,?>)store.status("alice",run).get("studyPlan");
        String plan=(String)proposal.get("id");
        assertEquals(1,proposal.get("revision"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM learning_account_task",Integer.class));
        assertThrows(ObjectiveException.class,()->chatPlans.view("bob",plan));

        AiDTO.Chat edit=todoRequest("把周三的内容改为复习最短路",null);
        edit.setStudyPlanId(plan); edit.setStudyPlanRevision(1);
        String change=(String)((Map<?,?>)chat.chat(edit).get("learningRun")).get("runId");
        assertEquals(7,rows(data.decode(store.row(change,false).get("utterance")),"previous").size());
        ObjectNode delta=data.json.createObjectNode();
        delta.putArray("edits").addObject().put("slotId",3).put("title","复习最短路");
        ready(change,delta);
        dispatch.dispatch(change);
        dispatch.dispatch(change);
        assertEquals(2,chatPlans.view("alice",plan).get("revision"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM learning_account_task",Integer.class));

        AiDTO.Chat old=todoRequest("执行",null); old.setStudyPlanId(plan); old.setStudyPlanRevision(1);
        assertEquals(409,assertThrows(ObjectiveException.class,()->chat.chat(old)).getStatus());
        AiDTO.Chat revoked=todoRequest("执行",null); revoked.setStudyPlanId(plan); revoked.setStudyPlanRevision(2);
        revoked.setIncludeProfile(true);
        assertEquals(409,assertThrows(ObjectiveException.class,()->chat.chat(revoked)).getStatus());
        ExecutorService submitters=Executors.newFixedThreadPool(2);
        try {
            Callable<Object> confirm=()->{
                AiDTO.Chat command=todoRequest("执行",null); command.setStudyPlanId(plan); command.setStudyPlanRevision(2);
                return chat.chat(command).get("studyPlanApplied");
            };
            Future<Object> first=submitters.submit(confirm), second=submitters.submit(confirm);
            assertEquals(first.get(5,TimeUnit.SECONDS),second.get(5,TimeUnit.SECONDS));
        } finally { submitters.shutdownNow(); }
        assertEquals(7,db.queryForObject("SELECT COUNT(*) FROM learning_account_task WHERE uid='alice' AND budget_minutes=30",Integer.class));
        assertEquals("复习最短路",db.queryForObject("SELECT title FROM learning_account_task WHERE original_due=?",String.class,monday.plusDays(2).toString()));
        assertEquals("图论练习 4",db.queryForObject("SELECT title FROM learning_account_task WHERE original_due=?",String.class,monday.plusDays(3).toString()));
        assertTrue((Boolean)chatPlans.view("alice",plan).get("confirmed"));
        verifyNoInteractions(assistant,rec);
    }

    @Test void trainingListUsesOwnedMatchedCandidatesAndDoesNotSaveStaleChoices() throws Exception {
        List<Map<String,Object>> matches=Arrays.asList(fields("id","PROGRAMMING:7","title","Graph A","groups",Collections.emptyList()),
                fields("id","PROGRAMMING:8","title","Graph B","groups",Collections.emptyList()));
        Map<String,Object> candidatePlan=fields("items",matches,"fingerprint","first","filters",fields("source","HOJ"));
        when(rec.agentPool("alice","graph",false)).thenReturn(candidatePlan);
        AiDTO.Chat request=todoRequest("根据我的画像创建一份图论训练清单，选 2 道题",null);
        request.setIncludeProfile(true);
        java.util.function.Supplier<Map<String,Object>> candidateOffer=()->AiTrainingListCommand.offer("alice",
                request.getMessages().get(0).getContent(),false,new AlgorithmCatalog(),rec);
        String run=(String)store.submitAction("alice",request,AiTrainingListCommand.PURPOSE,null,candidateOffer).get("runId");
        ObjectNode reply=data.json.createObjectNode().put("name","练图论");
        reply.putArray("candidateIds").add("PROGRAMMING:8").add("PROGRAMMING:7");
        ready(run,reply);
        dispatch.dispatch(run);
        dispatch.dispatch(run);
        assertEquals(run,store.submitAction("alice",request,AiTrainingListCommand.PURPOSE,null,candidateOffer).get("runId"));
        Map<String,Object> receipt=store.status("alice",run);
        assertEquals("SUCCEEDED",receipt.get("state"));
        assertThrows(ObjectiveException.class,()->store.status("bob",run));
        String snapshot=db.queryForObject("SELECT snapshot_json FROM learning_training_plan WHERE uid='alice' AND id=?",String.class,receipt.get("trainingPlanId"));
        assertEquals("PROGRAMMING:8",data.json.readTree(snapshot).path("items").path(0).path("id").asText());
        assertEquals(2,data.json.readTree(snapshot).path("items").size());
        verify(rec,times(2)).agentPool("alice","graph",false);

        request.setTodoRequestId(id());
        String stale=(String)store.submitAction("alice",request,AiTrainingListCommand.PURPOSE,null,candidateOffer).get("runId");
        ready(stale,reply);
        candidatePlan.put("fingerprint","changed");
        dispatch.dispatch(stale);
        assertEquals(409,store.status("alice",stale).get("errorCode"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM learning_training_plan",Integer.class));
        reply.putArray("candidateIds").add("PROGRAMMING:99").add("PROGRAMMING:7");
        assertThrows(ObjectiveException.class,()->AiTrainingListCommand.parse(reply,candidateOffer.get()));
    }
    @Test void chatWritesToTheManualTodoListAndFencesReplayedOrStaleChanges() {
        AiDTO.Chat request=todoRequest("帮我加个待办，复习图论",null);
        String added=(String)store.submitTodo("alice",request,"ADD").get("runId");
        ObjectNode add=data.json.createObjectNode().put("operation","ADD");
        add.putArray("items").addObject().put("title","复习图论");
        ready(added,add);
        dispatch.dispatch(added);
        dispatch.dispatch(added);
        assertEquals(added,store.submitTodo("alice",request,"ADD").get("runId"));
        assertEquals(true,store.status("alice",added).get("recentTask"));
        assertFalse(store.status("alice",added).containsKey("draftRef"));
        assertThrows(ObjectiveException.class,()->store.status("bob",added));
        assertTrue(rows(tasks.list("bob",null,1,null),"items").isEmpty());
        List<Map<String,Object>> items=rows(tasks.list("alice",null,1,null),"items");
        assertEquals(1,items.size());
        assertEquals("复习图论",items.get(0).get("title"));
        assertNull(items.get(0).get("currentDueAt"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM learning_schedule_draft",Integer.class));

        String due=today.plusDays(3).toString();
        String moved=(String)store.submitTodo("alice",todoRequest("把刚才那项改到 "+due,added),"UPDATE").get("runId");
        ObjectNode move=data.json.createObjectNode().put("operation","UPDATE").put("recent",true);
        move.putObject("changes").put("dueDate",due);
        ready(moved,move);
        dispatch.dispatch(moved);
        assertEquals("SUCCEEDED",store.status("alice",moved).get("state"));
        assertEquals(due,rows(tasks.list("alice",null,1,null),"items").get(0).get("currentDueAt"));

        String named=(String)store.submitTodo("alice",todoRequest("把待办复习图论改为 45 分钟",null),"UPDATE").get("runId");
        ObjectNode update=data.json.createObjectNode().put("operation","UPDATE").put("targetTitle","复习图论");
        update.putObject("changes").put("minutes",45);
        ready(named,update);
        String task=(String)items.get(0).get("id");
        LearningAccountTasks.TodoChange manual=new LearningAccountTasks.TodoChange();
        manual.revision=2; manual.minutes=20;
        store.tx(()->tasks.updateTodo("alice",task,manual));
        assertEquals(due,rows(tasks.list("alice",null,1,due),"items").get(0).get("currentDueAt"));
        dispatch.dispatch(named);
        assertEquals(409,store.status("alice",named).get("errorCode"));
        dispatch.dispatch(moved);
        assertEquals(20,db.queryForObject("SELECT budget_minutes FROM learning_account_task WHERE id=?",Integer.class,task));
        assertThrows(ObjectiveException.class,()->store.tx(()->tasks.updateTodo("bob",task,manual)));
        verifyNoInteractions(rec,candidates);
    }

    @Test void pendingTodoDoesNotApplyWhenContestStartsOrWhenOtherOwnerHasTarget() {
        LearningAccountTasks.TodoChange manual=new LearningAccountTasks.TodoChange();
        manual.title="图论练习";
        store.tx(()->tasks.addTodo("bob",manual));
        AiDTO.Chat change=todoRequest("把待办图论练习改为 20 分钟",null);
        String wrongOwner=(String)store.submitTodo("alice",change,"UPDATE").get("runId");
        ObjectNode update=data.json.createObjectNode().put("operation","UPDATE").put("targetTitle",manual.title);
        update.putObject("changes").put("minutes",20);
        ready(wrongOwner,update);
        dispatch.dispatch(wrongOwner);
        assertEquals(409,store.status("alice",wrongOwner).get("errorCode"));

        String waiting=(String)store.submitTodo("alice",todoRequest("加个待办，写二分模板",null),"ADD").get("runId");
        ObjectNode add=data.json.createObjectNode().put("operation","ADD");
        add.putArray("items").addObject().put("title","写二分模板");
        ready(waiting,add);
        db.update("UPDATE ai_site_policy SET contest_mode=1");
        dispatch.dispatch(waiting);
        assertEquals("FAILED",store.row(waiting,false).get("state"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM learning_account_task",Integer.class));
    }
    @Test void replayAfterCommitAndLaterEditCannotOverwriteNewerDraft() throws Exception {
        PlanningRunStore.Request create=request(null,null);
        String run=ready(create,create(true));
        assertEquals(run,store.submit("alice",create).get("runId"));
        assertThrows(ObjectiveException.class,()->store.submit("alice",request(null,null)));
        dispatch.dispatch(run);
        Map<String,Object> first=store.status("alice",run);
        assertEquals("SUCCEEDED",first.get("state")); String draft=(String)first.get("draftRef");
        String moved=ready(request(draft,1),move(1,2)); dispatch.dispatch(moved);
        store.tx(()->schedule.change("alice",draft,2,PlanningCommand.parse(move(2,3),today)));
        dispatch.dispatch(moved);
        assertEquals(2,store.status("alice",moved).get("revision"));
        assertEquals(3,schedule.draft("alice",draft).get("revision"));
        assertThrows(ObjectiveException.class,()->store.status("bob",moved));
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Callable<Map<String,Object>> confirm=()->store.tx(()->schedule.confirm("alice",draft,3));
            Future<Map<String,Object>> a=pool.submit(confirm), b=pool.submit(confirm);
            assertEquals(a.get(10,TimeUnit.SECONDS).get("id"),b.get(10,TimeUnit.SECONDS).get("id"));
        } finally { pool.shutdownNow(); }
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM learning_account_task",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM ai_activity",Integer.class));
        verifyNoInteractions(rec);
    }
    @Test void cancelledExpiredAndUncertainProviderRequestsCannotCommit() {
        String id=(String)store.submit("alice",request(null,null)).get("runId");
        String token=id(); store.claim(id,token); store.sending(id,token);
        assertEquals("CANCEL_REQUESTED",store.cancel("alice",id).get("state"));
        assertThrows(ObjectiveException.class,()->store.ready(id,token,new AiProviderClient.Completion(create(true).toString(),Collections.emptyMap())));
        store.failed(id,token,new IllegalStateException());
        assertEquals("CANCELLED",store.status("alice",id).get("state"));
        String second=(String)store.submit("alice",request(null,null)).get("runId");
        String secondToken=id(); store.claim(second,secondToken); store.sending(second,secondToken);
        db.update("UPDATE ai_planning_run SET lease_ms=0 WHERE id=?",second); dispatch.dispatch(second);
        assertEquals("FAILED",store.status("alice",second).get("state")); assertNull(store.claim(second,id()));
        String pending=(String)store.submit("alice",request(null,null)).get("runId");
        db.update("UPDATE ai_planning_run SET created_ms=0 WHERE id=?",pending); dispatch.dispatch(pending);
        assertEquals("EXPIRED",store.status("alice",pending).get("state"));
    }
    @Test void realQueueWorkerAndDispatchProduceOneLocalCard() throws Exception {
        String port=System.getenv("HOJ_TEST_REDIS_PORT");
        org.junit.jupiter.api.Assumptions.assumeTrue(port!=null);
        org.springframework.data.redis.connection.jedis.JedisConnectionFactory factory=new org.springframework.data.redis.connection.jedis.JedisConnectionFactory(
                new org.springframework.data.redis.connection.RedisStandaloneConfiguration("127.0.0.1",Integer.parseInt(port)));
        factory.afterPropertiesSet();
        PlanningWorker worker=new PlanningWorker();
        try {
            store.redis=new StringRedisTemplate(factory);wire(guard,"redis",store.redis);
            AiSecretStore keys=mock(AiSecretStore.class);AiProviderClient model=mock(AiProviderClient.class);
            when(keys.decrypt(anyString(),anyString(),anyString(),anyString())).thenReturn("synthetic-key");
            when(model.planning(anyString(),anyString(),anyString(),eq("安排阅读"),anyLong(),any())).thenAnswer(call->{
                java.util.function.Consumer<Runnable> send=call.getArgument(5);send.accept(()->{});
                return new AiProviderClient.Completion(create(true).toString(),Collections.singletonMap("inputTokens",12L));
            });
            when(model.todo(anyString(),anyString(),anyString(),anyList(),eq("ADD"),eq(false),anyLong(),any())).thenAnswer(call->{
                java.util.function.Consumer<Runnable> send=call.getArgument(7);
                send.accept(()->{});
                ObjectNode result=data.json.createObjectNode().put("operation","ADD");
                result.putArray("items").addObject().put("title","复习二分");
                return new AiProviderClient.Completion(result.toString(),Collections.emptyMap());
            });
            when(model.diagram(anyString(),anyString(),anyString(),anyList(),any(),anyLong(),any())).thenAnswer(call->{
                com.fasterxml.jackson.databind.JsonNode source=call.getArgument(4);
                assertEquals("sp",source.path("anchorId").asText());
                assertEquals(2,source.path("nodes").size());
                assertEquals(5,source.path("revision").asInt());
                java.util.function.Consumer<Runnable> send=call.getArgument(6);
                send.accept(()->{});
                return new AiProviderClient.Completion("{\"anchorId\":\"sp\",\"nodes\":[{\"id\":\"heap\",\"label\":\"优先队列\"}],"
                        +"\"edges\":[{\"from\":\"sp\",\"to\":\"heap\",\"label\":\"实现\"}]}",Collections.emptyMap());
            });
            wire(worker,"store",store);wire(worker,"keys",keys);wire(worker,"provider",model);
            String run=(String)store.submit("alice",request(null,null)).get("runId");
            store.ack(run); // Simulate lost delivery. Scan restores it from MySQL.
            db.update("UPDATE ai_planning_run SET created_ms=? WHERE id=?",System.currentTimeMillis()-2000,run);
            dispatch.tick();String delivery=store.next();assertEquals(run,delivery);worker.execute(delivery);dispatch.tick();
            assertEquals("SUCCEEDED",store.status("alice",run).get("state"));
            assertEquals(12,store.row(run,false).get("input_tokens"));assertNull(store.next());
            String todo=(String)store.submitTodo("alice",todoRequest("添加一个待办，复习二分",null),"ADD").get("runId");
            assertEquals(todo,store.next());worker.execute(todo);dispatch.tick();
            assertEquals("SUCCEEDED",store.status("alice",todo).get("state"));
            assertEquals("复习二分",rows(tasks.list("alice",null,1,null),"items").get(0).get("title"));
            AiDTO.Chat resume=todoRequest("补上优先队列",null);
            resume.setExtendDiagram(true);
            resume.setDiagramContext(savedDiagram());
            AiConversationHistory history=new AiConversationHistory(){ @Override protected String uid(){return "alice";} };
            wire(history,"jdbc",db); wire(history,"data",data); wire(history,"access",guard); wire(history,"runs",store);
            @SuppressWarnings("unchecked")
            Map<String,Object> queued=(Map<String,Object>)history.chat(resume).get("learningRun");
            String drawing=(String)queued.get("runId");
            assertEquals(drawing,store.next());
            worker.execute(drawing);
            dispatch.tick();
            dispatch.dispatch(drawing);
            @SuppressWarnings("unchecked")
            Map<String,Object> diagram=(Map<String,Object>)store.status("alice",drawing).get("diagram");
            assertEquals(6,diagram.get("revision"));
            assertEquals("BFS",rows(diagram,"nodes").get(1).get("label"));
            assertEquals("优先队列",rows(diagram,"nodes").get(2).get("label"));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM ai_diagram_result WHERE run_id=?",Integer.class,drawing));
            assertEquals(404,assertThrows(ObjectiveException.class,()->store.status("bob",drawing)).getStatus());
            db.update("UPDATE ai_site_policy SET contest_mode=TRUE");
            assertEquals(403,assertThrows(ObjectiveException.class,()->store.status("alice",drawing)).getStatus());
            db.update("UPDATE ai_site_policy SET contest_mode=FALSE");
            db.update("UPDATE ai_diagram_result SET expires_ms=0 WHERE run_id=?",drawing);
            assertEquals(404,assertThrows(ObjectiveException.class,()->store.status("alice",drawing)).getStatus());
            diagrams.expire();
            assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM ai_diagram_result WHERE run_id=?",Integer.class,drawing));
            verify(model,times(1)).diagram(anyString(),anyString(),anyString(),anyList(),any(),anyLong(),any());
            verify(model,times(1)).planning(anyString(),anyString(),anyString(),eq("安排阅读"),anyLong(),any());verifyNoInteractions(rec);
        } finally { worker.stop();factory.destroy(); }
    }

    private ObjectNode savedDiagram() {
        ObjectNode snapshot=data.json.createObjectNode().put("id",id()).put("title","最短路").put("revision",5).put("anchorId","sp");
        com.fasterxml.jackson.databind.node.ArrayNode nodes=snapshot.putArray("nodes");
        nodes.addObject().put("id","sp").put("label","单源最短路");
        nodes.addObject().put("id","bfs").put("label","BFS");
        snapshot.putArray("edges").addObject().put("from","sp").put("to","bfs").put("label","无权图");
        return snapshot;
    }
    @Test void contestStartRevocationAndVersionConflictAreFenced() {
        String first=ready(request(null,null),create(true)); dispatch.dispatch(first);
        String draft=(String)store.status("alice",first).get("draftRef");
        String edit=ready(request(draft,1),move(1,2));
        store.tx(()->schedule.change("alice",draft,1,PlanningCommand.parse(move(1,3),today)));
        dispatch.dispatch(edit); assertEquals(409,store.status("alice",edit).get("errorCode"));
        String blocked=ready(request(draft,2),move(3,4)); db.update("UPDATE ai_site_policy SET contest_mode=1");
        dispatch.dispatch(blocked);
        assertThrows(ObjectiveException.class,()->store.status("alice",blocked));
        db.update("UPDATE ai_site_policy SET contest_mode=0");
        assertEquals("FAILED",store.status("alice",blocked).get("state"));
        assertEquals(2,schedule.draft("alice",draft).get("revision"));
        String revoked=ready(request(draft,2),move(3,4)); db.update("DELETE FROM user_role WHERE uid='alice'");
        dispatch.dispatch(revoked); assertEquals("FAILED",store.row(revoked,false).get("state"));
    }
    @Test void deletedPreferencesAndControlArmCannotSupplyDefaults() {
        assertNull(preferences.view("alice"));
        db.update("INSERT INTO learning_preference_trial(uid,arm,expires_ms) VALUES('alice','MEMORY',?),('bob','CONTROL',?)",Long.MAX_VALUE,Long.MAX_VALUE);
        PlanningPreferences.Input input=new PlanningPreferences.Input();input.minutes=30;input.weekdays=Arrays.asList(1,3);
        assertThrows(ObjectiveException.class,()->preferences.save("bob",input));
        String version=(String)store.tx(()->preferences.save("alice",input)).get("version");
        PlanningRunStore.Request r=request(null,null);r.preferenceVersion=version;
        ObjectNode args=data.json.createObjectNode().put("operation","CREATE").put("reading","图论讲义");
        String run=ready(r,args);Map<String,Object> pending=store.row(run,false);
        Map<String,Object> normalized=data.decode(pending.get("command_json"));assertEquals(30,normalized.get("minutes"));
        assertEquals(2,((List<?>)normalized.get("dates")).size());
        store.tx(()->{preferences.forget("alice");return null;});dispatch.dispatch(run);
        assertEquals("FAILED",store.status("alice",run).get("state"));assertNull(preferences.view("alice").get("version"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM learning_schedule_draft",Integer.class));
        assertThrows(ObjectiveException.class,()->schedule.changeRule("alice",null,null,args,version,false));
        db.update("INSERT INTO learning_planning_trial(uid,arm,starts_ms,ends_ms) VALUES('alice','RULE',0,?)",Long.MAX_VALUE);
        assertThrows(ObjectiveException.class,()->store.submit("alice",request(null,null)));
        assertEquals("RULE",schedule.overview("alice").get("trialArm"));
        ObjectNode selection=create(true);((com.fasterxml.jackson.databind.node.ArrayNode)selection.get("dates")).add(today.plusDays(2).toString());
        String draft=(String)store.tx(()->schedule.changeRule("alice",null,null,selection,null,false)).get("id");
        schedule.displayed("alice",draft);assertNotNull(db.queryForObject("SELECT displayed_ms FROM learning_planning_trial WHERE uid='alice'",Long.class));
        assertEquals("RULE",db.queryForObject("SELECT first_interface FROM learning_planning_trial WHERE uid='alice'",String.class));
        assertThrows(ObjectiveException.class,()->store.tx(()->schedule.changeRule("alice",draft,1,move(1,2),null,false)));
        assertEquals(2,store.tx(()->schedule.changeRule("alice",draft,1,move(1,2),null,true)).get("revision"));
    }
    @Test void progressUsesOnlyPostAssignmentLocalVerdictsAndKeepsOriginalDue() {
        db.update("INSERT INTO problem VALUES(7,'L7','Graph',1,0,NULL)");
        LearningCandidateStore.Candidate c=new LearningCandidateStore.Candidate(); c.id="PROGRAMMING:7";c.title="Graph";c.displayId="L7";c.url="/problem/L7";
        when(candidates.planningCandidates(eq("alice"),anyCollection())).thenReturn(Collections.singletonList(c));
        when(rec.schedule("alice","",1)).thenReturn(fields("basis",fields("attempted",2),"items",Collections.singletonList(fields("id",c.id,"reasons",Collections.emptyList()))));
        Map<String,Object> d=store.tx(()->schedule.change("alice",null,null,PlanningCommand.parse(create(false),today)));
        String plan=(String)store.tx(()->schedule.confirm("alice",(String)d.get("id"),1)).get("id");
        String task=db.queryForObject("SELECT id FROM learning_account_task",String.class);
        db.update("UPDATE learning_account_task SET assigned_ms=? WHERE id=?",System.currentTimeMillis()-30000,task);
        db.update("INSERT INTO judge VALUES(1,'alice',7,0,NULL,NULL,NULL,0,NOW()-INTERVAL 2 DAY),(2,'alice',7,0,NULL,NULL,'CodeforcesSync',0,NOW()),(3,'alice',7,0,NULL,NULL,NULL,-2,NOW()),(4,'alice',7,0,NULL,NULL,NULL,0,NOW())");
        Map<String,Object> item=rows(store.tx(()->tasks.list("alice",plan,1,null)),"items").get(0);
        assertEquals(3L,item.get("firstSubmitId"));assertEquals("DONE",item.get("status"));
        store.tx(()->tasks.edit("alice",task,1,"SPLIT",today.plusDays(1).toString(),today.plusDays(2).toString()));
        db.update("UPDATE judge SET status=-1 WHERE submit_id=4");
        item=rows(store.tx(()->tasks.list("alice",plan,1,null)),"items").get(0);
        assertEquals("IN_PROGRESS",item.get("status"));assertEquals(today.plusDays(1).toString(),item.get("originalDueAt").toString());
        assertEquals(today.plusDays(2).toString(),item.get("currentDueAt").toString());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM learning_task_event WHERE kind='AC_RETRACTED'",Integer.class));
    }
}
