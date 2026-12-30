package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningRecommendationManager;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.utils.ShiroUtils;
import java.util.*;
import static top.hcode.hoj.manager.oj.ai.PlanningData.fields;

@Component
public class AiConversationHistory {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlanningData data;
    @Autowired private AiAccessGuard access;
    @Autowired private AiAssistantManager assistant;
    @Autowired private PlanningRunStore runs;
    @Autowired private AiChatPlans chatPlans;
    @Autowired private LearningAccountTasks accountTasks;
    @Autowired private LearningRecommendationManager recommendations;
    @Autowired private AlgorithmCatalog catalog;
    @Autowired(required = false) private AiAdminContestImportAction adminContestImport;

    protected String uid() { return ShiroUtils.getProfile().getUid(); }

    public Map<String,Object> chat(AiDTO.Chat request) {
        return chat(request, AiStreamSink.noop());
    }

    public Map<String,Object> chat(AiDTO.Chat request, AiStreamSink sink) {
        AiStreamSink stream = AiStreamSink.safe(sink);
        String uid=uid();
        access.requireChat(uid);
        if(request==null) throw new ObjectiveException(400,"对话格式无效");
        List<AiDTO.Message> supplied=request.getMessages();
        if(supplied==null || supplied.isEmpty() || supplied.size()>15) throw new ObjectiveException(400,"对话格式无效");
        AiDTO.Message latest=supplied.get(supplied.size()-1);
        if(latest==null || !"user".equals(latest.getRole()) || latest.getContent()==null || latest.getContent().length()>8000)
            throw new ObjectiveException(400,"提问格式无效");
        String scope=PlanningData.hash(data.encode(Arrays.asList(request.getModelFingerprint(),request.isIncludeProfile(),
                request.isIncludeExternalProfile(),request.isAllowModelExcerpts(),request.getCurrentProblem(),request.getProblemContext())));
        String token=request.getHistoryToken();
        String availableToken=null;
        List<AiDTO.Message> turns=new ArrayList<>();
        if(token!=null && token.matches("[a-f0-9]{32}")) {
            List<String> stored=jdbc.queryForList("SELECT history_json FROM ai_chat_history WHERE uid=? AND id=? AND scope_hash=? AND expires_ms>?",
                    String.class,uid,token,scope,System.currentTimeMillis());
            if(!stored.isEmpty()) {
                try { turns=data.json.readValue(stored.get(0),new TypeReference<List<AiDTO.Message>>(){}); availableToken=token; }
                catch(java.io.IOException e) { throw new ObjectiveException(503,"对话记录暂不可用"); }
            } else forget(uid,token);
        }
        while(!turns.isEmpty() && (turns.size()>12 || turns.stream().mapToInt(m->m.getContent().length()).sum()+latest.getContent().length()>32000))
            turns.subList(0,2).clear();
        turns.add(latest); request.setMessages(turns);
        if (adminContestImport != null) {
            Map<String, Object> importDraft = adminContestImport.tryHandle(uid, latest.getContent(), availableToken);
            if (importDraft != null) return importDraft;
        }
        if (request.getTodoRequestId()!=null) {
            AiLearningIntent intent=AiLearningIntent.requested(latest.getContent(),request.getStudyPlanId()!=null,
                    request.isStudyPlanJustShown(),request.getLastTodoRunId()!=null,request.getDiagramContext()!=null,
                    request.isExtendDiagram());
            if (intent!=null) return learningAction(uid,request,scope,availableToken,intent,latest.getContent());
        }
        Map<String,Object> reply=stream==AiStreamSink.NOOP ? assistant.chat(request) : assistant.chat(request, stream);
        if (reply.get("agentActionHandoff") instanceof AiLearningIntent) {
            AiLearningIntent handoff = (AiLearningIntent) reply.get("agentActionHandoff");
            Map<String, Object> actionResult = learningAction(uid, request, scope, availableToken, handoff, latest.getContent());
            if (reply.get("toolTrace") != null) actionResult.put("toolTrace", reply.get("toolTrace"));
            return actionResult;
        }
        if(Boolean.TRUE.equals(reply.get("needsEditorSnapshot"))) return reply;
        Object content=reply.get("content");
        if(!(content instanceof String)) return reply;
        boolean sourced=request.getCurrentProblem()!=null || request.getProblemContext()!=null || request.isIncludeProfile() || request.isIncludeExternalProfile() || request.isAllowModelExcerpts();
        AiDTO.Message message=new AiDTO.Message(); message.setRole("assistant");
        message.setContent(retainAssistantReply((String)content, sourced));
        turns.add(message);
        while(turns.size()>14 || turns.stream().mapToInt(m->m.getContent().length()).sum()>32000) turns.subList(0,2).clear();
        String next=PlanningData.id();
        access.requireChat(uid);
        jdbc.update("INSERT INTO ai_chat_history(id,uid,scope_hash,history_json,expires_ms) VALUES(?,?,?,?,?)",next,uid,scope,data.encode(turns),System.currentTimeMillis()+1800000L);
        if(token!=null) forget(uid,token);
        reply.put("historyToken",next);
        return reply;
    }

    private Map<String,Object> learningAction(String uid,AiDTO.Chat request,String scope,String history,
                                              AiLearningIntent intent,String text) {
        Map<String,Object> response=fields("historyToken",history,"modelFingerprint",request.getModelFingerprint());
        switch (intent.kind) {
            case DIAGRAM:
                response.put("learningRun",runs.submitDiagram(uid,request,scope,intent.operation));
                break;
            case CONFIRM:
                response.put("studyPlanApplied",confirmPlan(uid,request,scope));
                break;
            case PROPOSE:
            case EDIT:
                response.put("learningRun",runs.submitStudyPlan(uid,request,scope,intent.operation));
                break;
            case TRAINING_LIST:
                if (!request.isIncludeProfile()) throw new ObjectiveException(400,"请在「发送范围」勾选站内能力画像，助教会按画像筛选候选题。");
                response.put("learningRun",runs.submitAction(uid,request,AiTrainingListCommand.PURPOSE,null,
                        ()->AiTrainingListCommand.offer(uid,text,request.isIncludeExternalProfile(),catalog,recommendations)));
                break;
            case POMODORO:
                response.put("learningRun",runs.submitAction(uid,request,AiPomodoroCommand.PURPOSE,intent.operation,null));
                break;
            case TODO:
                response.put("todoRun",runs.submitTodo(uid,request,intent.operation));
                break;
        }
        return response;
    }

    private Map<String,Object> confirmPlan(String uid,AiDTO.Chat request,String scope) {
        return runs.tx(()->{
            access.requirePlanning(uid);
            Map<String,Object> plan=chatPlans.version(uid,scope,request.getStudyPlanId(),request.getStudyPlanRevision(),true);
            runs.model(uid,request.getModelFingerprint());
            List<Map<String,Object>> slots=chatPlans.slots(plan);
            if (!AiChatPlans.flag(plan.get("confirmed"))) {
                accountTasks.applyStudyPlan(uid,slots);
                access.requirePlanning(uid);
                access.fenceContestMode();
                chatPlans.markConfirmed(uid,request.getStudyPlanId());
            }
            return fields("id",request.getStudyPlanId(),"revision",request.getStudyPlanRevision(),
                    "count",slots.size(),"message","已将整份学习方案保存为 "+slots.size()+" 条待办。");
        });
    }
    static String retainAssistantReply(String content, boolean sourced) {
        if (!sourced || content == null) return content;
        StringBuffer buffer = new StringBuffer();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(?s)```.*?```").matcher(content);
        while (matcher.find()) {
            String block = matcher.group();
            matcher.appendReplacement(buffer, java.util.regex.Matcher.quoteReplacement(block.length() > 400 ? "\n[代码片段已省略]\n" : block));
        }
        matcher.appendTail(buffer);
        String compact = buffer.toString().replace("\r\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
        if (compact.isEmpty()) return "上轮辅导材料已在站内展示。";
        if (compact.length() <= 1600) return compact;
        int end = Character.isHighSurrogate(compact.charAt(1599)) ? 1599 : 1600;
        return compact.substring(0, end) + "…";
    }
    public void forget(String uid,String token) { jdbc.update("DELETE FROM ai_chat_history WHERE uid=? AND id=?",uid,token); }
    @Scheduled(fixedDelay=120000) public void expire() {
        jdbc.update("DELETE FROM ai_chat_history WHERE expires_ms<? LIMIT 2000",System.currentTimeMillis());
    }
}
