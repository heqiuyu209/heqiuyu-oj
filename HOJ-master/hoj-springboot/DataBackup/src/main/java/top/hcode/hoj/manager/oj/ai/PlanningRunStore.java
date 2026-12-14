package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.LearningCandidateVisibility;
import top.hcode.hoj.pojo.dto.AiDTO;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@Service
public class PlanningRunStore {
    static final String QUEUE="ai:planning:delivery";
    @Autowired JdbcTemplate jdbc;
    @Autowired AiAccessGuard access;
    @Autowired StringRedisTemplate redis;
    @Autowired PlanningData data;
    @Autowired PlanningPreferences preferences;
    @Autowired AiChatPlans chatPlans;
    @Autowired AiDiagramResults diagrams;
    @Autowired LearningCandidateVisibility candidateVisibility;
    @Autowired PlatformTransactionManager transactions;
    @Autowired(required = false) AiSharedModelService sharedModels;
    public static class Request {
        public String requestId,purpose,utterance,modelFingerprint,draftRef,preferenceVersion;
        public Integer baseRevision;
    }
    <T> T tx(Supplier<T> op) {
        TransactionTemplate t=new TransactionTemplate(transactions);
        t.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return t.execute(status->op.get());
    }
    Map<String,Object> row(String id,boolean lock) {
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM ai_planning_run WHERE id=?"+(lock?" FOR UPDATE":""),id);
        return rows.isEmpty()?null:rows.get(0);
    }
    Map<String,Object> model(String uid,String fingerprint) {
        List<Map<String,Object>> models=jdbc.queryForList("SELECT base_url,model,key_ciphertext FROM ai_user_setting WHERE uid=?",uid);
        Map<String,Object> effective = models.isEmpty() ? null : models.get(0);
        if (effective == null && sharedModels != null) {
            AiSharedModelService.ResolvedModel shared = sharedModels.resolveShared();
            if (shared != null) effective = shared.asRow();
        }
        if(effective==null || fingerprint==null || !fingerprint.equals(AiAssistantManager.settingsFingerprint(effective)))
            throw conflict("模型配置已变化，请刷新模型设置后再试。");
        return effective;
    }
    public Map<String,Object> submit(String uid,Request req) {
        if(req==null || !"TRAINING_PLAN".equals(req.purpose) || !requestId(req.requestId)
                || req.utterance==null || req.utterance.trim().isEmpty() || req.utterance.length()>2000
                || (req.draftRef==null)!=(req.baseRevision==null) || req.draftRef!=null&&!req.draftRef.matches("[a-f0-9]{32}"))
            throw new ObjectiveException(400,"规划请求格式无效");
        if(req.preferenceVersion!=null && (req.draftRef!=null || !req.preferenceVersion.matches("[0-9a-f]{32}"))) throw conflict("训练偏好引用无效");
        String digest=hash(data.encode(Arrays.asList(req.utterance,req.modelFingerprint,req.draftRef,req.baseRevision,req.preferenceVersion)));
        return submit(uid,req,digest,null);
    }

    Map<String,Object> submitTodo(String uid,AiDTO.Chat chat,String operation) {
        List<AiDTO.Message> turns=chat.getMessages();
        String latest=turns.get(turns.size()-1).getContent();
        if (!requestId(chat.getTodoRequestId()) || latest.length()>2000)
            throw new ObjectiveException(400,"待办指令格式无效，请简短描述要添加或调整的内容。");
        Request req=new Request();
        req.requestId=chat.getTodoRequestId();
        req.purpose=AiTodoCommand.PURPOSE;
        req.modelFingerprint=chat.getModelFingerprint();
        List<Map<String,String>> context=recentTurns(turns);
        String followup="UPDATE".equals(operation) && AiTodoCommand.refersRecent(latest) ? chat.getLastTodoRunId() : null;
        String digest=hash(data.encode(Arrays.asList(req.purpose,operation,context,req.modelFingerprint,followup)));
        return submit(uid,req,digest,()->{
            Map<String,Object> payload=fields("messages",context,"operation",operation,"latest",latest);
            if (followup!=null && followup.matches("[a-f0-9]{32}")) {
                List<Map<String,Object>> prior=jdbc.queryForList("SELECT result_ref,result_revision FROM ai_planning_run "
                        +"WHERE id=? AND uid=? AND purpose=? AND state='SUCCEEDED' AND result_ref IS NOT NULL",
                        followup,uid,AiTodoCommand.PURPOSE);
                if (!prior.isEmpty()) {
                    payload.put("recentId",prior.get(0).get("result_ref"));
                    payload.put("recentRevision",prior.get(0).get("result_revision"));
                }
            }
            if ("UPDATE".equals(operation))
                payload.put("lastEvent",jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM learning_task_event",Long.class));
            return data.encode(payload);
        });
    }

    private static List<Map<String,String>> recentTurns(List<AiDTO.Message> turns) {
        List<Map<String,String>> context=new ArrayList<>();
        for (AiDTO.Message turn : turns.subList(Math.max(0,turns.size()-5),turns.size())) {
            String content=turn.getContent();
            Map<String,String> message=new LinkedHashMap<>();
            message.put("role",turn.getRole());
            message.put("content",content.substring(0,Math.min(2000,content.length())));
            context.add(message);
        }
        return context;
    }

    Map<String,Object> submitStudyPlan(String uid,AiDTO.Chat chat,String scope,String operation) {
        List<AiDTO.Message> turns=chat.getMessages();
        String latest=turns.get(turns.size()-1).getContent();
        if (!requestId(chat.getTodoRequestId()) || latest.length()>2000)
            throw new ObjectiveException(400,"请简短描述这次学习方案或调整。");
        Request req=new Request();
        req.requestId=chat.getTodoRequestId();
        req.modelFingerprint=chat.getModelFingerprint();
        req.purpose=AiStudyPlanCommand.PURPOSE;
        req.draftRef=chat.getStudyPlanId();
        req.baseRevision=chat.getStudyPlanRevision();
        boolean editing="EDIT".equals(operation);
        List<Map<String,String>> messages=recentTurns(editing ? Collections.singletonList(turns.get(turns.size()-1)) : turns);
        String digest=hash(data.encode(Arrays.asList(req.purpose,scope,operation,messages,req.draftRef,req.baseRevision)));
        return submit(uid,req,digest,()->{
            List<Map<String,Object>> previous=editing || req.draftRef!=null
                    ? chatPlans.editable(uid,scope,req.draftRef,req.baseRevision,false) : Collections.emptyList();
            Map<String,Object> limits=AiStudyPlanCommand.constraints(latest,LocalDate.now(PlanningCommand.ZONE),editing);
            return data.encode(fields("operation",operation,"latest",latest,"messages",messages,"scope",scope,
                    "previous",editing?previous:Collections.emptyList(),"limits",limits));
        });
    }

    Map<String,Object> submitAction(String uid,AiDTO.Chat chat,String purpose,String operation,
                                    Supplier<Map<String,Object>> candidateOffer) {
        String latest=chat.getMessages().get(chat.getMessages().size()-1).getContent();
        if (!requestId(chat.getTodoRequestId()) || latest.length()>2000)
            throw new ObjectiveException(400,"请简短描述这次学习操作。");
        Request req=new Request();
        req.requestId=chat.getTodoRequestId();
        req.modelFingerprint=chat.getModelFingerprint();
        req.purpose=purpose;
        String digest=hash(data.encode(Arrays.asList(purpose,operation,latest,req.modelFingerprint,
                candidateOffer!=null && chat.isIncludeExternalProfile())));
        access.requirePlanning(uid);
        String previous=previousRun(uid,req.requestId,digest);
        if (previous!=null) return status(uid,previous);
        model(uid,req.modelFingerprint);
        Map<String,Object> payload=fields("operation",operation,"messages",Collections.singletonList(fields("role","user","content",latest)));
        if (candidateOffer!=null) payload.put("offer",candidateOffer.get());
        if (AiPomodoroCommand.PURPOSE.equals(purpose)) payload.put("limits",AiPomodoroCommand.limits(latest));
        return submit(uid,req,digest,()->data.encode(payload));
    }

    Map<String,Object> submitDiagram(String uid,AiDTO.Chat chat,String scope,String operation) {
        List<AiDTO.Message> turns=chat.getMessages();
        String latest=turns.get(turns.size()-1).getContent();
        if (!requestId(chat.getTodoRequestId()) || latest.length()>2000)
            throw new ObjectiveException(400,"请简短描述要画的内容或要补充的节点。");
        Map<String,Object> source=AiDiagramCommand.EXTEND.equals(operation)
                ? AiDiagramCommand.snapshot(chat.getDiagramContext()) : null;
        Request req=new Request();
        req.requestId=chat.getTodoRequestId();
        req.modelFingerprint=chat.getModelFingerprint();
        req.purpose=AiDiagramCommand.PURPOSE;
        Map<String,Object> payload=fields("source",source,"messages",Collections.singletonList(fields("role","user","content",latest)));
        String digest=hash(data.encode(Arrays.asList(req.purpose,scope,operation,payload)));
        return submit(uid,req,digest,()->data.encode(payload));
    }

    private static boolean requestId(String id) { return id!=null && id.matches("[a-zA-Z0-9_-]{8,64}"); }
    static boolean isTodo(Map<String,Object> run) { return AiTodoCommand.PURPOSE.equals(run.get("purpose")); }
    static boolean isPomodoro(Map<String,Object> run) { return AiPomodoroCommand.PURPOSE.equals(run.get("purpose")); }
    static boolean isTrainingList(Map<String,Object> run) { return AiTrainingListCommand.PURPOSE.equals(run.get("purpose")); }
    static boolean isStudyPlan(Map<String,Object> run) { return AiStudyPlanCommand.PURPOSE.equals(run.get("purpose")); }
    static boolean isDiagram(Map<String,Object> run) { return AiDiagramCommand.PURPOSE.equals(run.get("purpose")); }
    static boolean isChatAction(Map<String,Object> run) { return isTodo(run)||isPomodoro(run)||isTrainingList(run)||isStudyPlan(run)||isDiagram(run); }

    private String previousRun(String uid,String requestId,String digest) {
        List<Map<String,Object>> previous=jdbc.queryForList("SELECT id,request_hash FROM ai_planning_run WHERE uid=? AND request_id=?",uid,requestId);
        if (previous.isEmpty()) return null;
        if (!digest.equals(previous.get(0).get("request_hash"))) throw conflict("请求标识已用于不同的指令");
        return (String)previous.get(0).get("id");
    }

    private Map<String,Object> submit(String uid,Request req,String digest,Supplier<String> todoPayload) {
        String run=tx(()->{
            access.requirePlanning(uid);
            jdbc.queryForList("SELECT uuid FROM user_info WHERE uuid=? FOR UPDATE",uid);
            String previous=previousRun(uid,req.requestId,digest);
            if(previous!=null) return previous;
            model(uid,req.modelFingerprint);
            long admission=System.currentTimeMillis();
            if(todoPayload==null && jdbc.queryForObject("SELECT COUNT(*) FROM learning_planning_trial WHERE uid=? AND arm='RULE' AND starts_ms<=? AND ends_ms>?",Integer.class,uid,admission,admission)>0)
                throw new ObjectiveException(403,"本次规划试用分配为规则表单");
            if(req.preferenceVersion!=null) preferences.verify(uid,req.preferenceVersion);
            if(todoPayload==null && req.draftRef!=null && jdbc.queryForObject("SELECT COUNT(*) FROM learning_schedule_draft WHERE id=? AND uid=? AND revision=? AND plan_id IS NULL",Integer.class,req.draftRef,uid,req.baseRevision)==0)
                throw conflict("草稿不可用或版本已变化，请刷新");
            String utterance=todoPayload==null ? req.utterance : todoPayload.get();
            jdbc.queryForList("SELECT id FROM ai_site_policy WHERE id=1 FOR UPDATE");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM ai_planning_run WHERE state='QUEUED'",Integer.class)>=32)
                throw new ObjectiveException(429,"学习操作队列繁忙，请稍后重试。");
            String id=id(); long now=System.currentTimeMillis(),end=now+60000;
            access.acquireUntil(uid,id,end);
            jdbc.update("INSERT INTO ai_planning_run(id,uid,request_id,request_hash,model_fingerprint,utterance,draft_ref,base_revision,preference_id,purpose,state,phase,created_ms,deadline_ms) VALUES(?,?,?,?,?,?,?,?,?,?,'QUEUED','NEW',?,?)",
                    id,uid,req.requestId,digest,req.modelFingerprint,utterance,req.draftRef,
                    req.baseRevision,req.preferenceVersion,req.purpose,now,end);
            return id;
        });
        try { enqueue(run); } catch(org.springframework.dao.DataAccessException ignored) { /* DB scan redelivers. */ }
        return status(uid,run);
    }
    void enqueue(String id) {
        redis.execute(new DefaultRedisScript<>("return redis.call('zadd',KEYS[1],'NX',ARGV[1],ARGV[2])",Long.class),
                Collections.singletonList(QUEUE),Long.toString(System.currentTimeMillis()),id);
    }
    String next() {
        return redis.execute(new DefaultRedisScript<>("local x=redis.call('zrangebyscore',KEYS[1],'-inf',ARGV[1],'limit',0,1);if #x==0 then return nil end;redis.call('zadd',KEYS[1],ARGV[2],x[1]);return x[1]",String.class),
                Collections.singletonList(QUEUE),Long.toString(System.currentTimeMillis()),Long.toString(System.currentTimeMillis()+15000));
    }
    void ack(String id) { redis.opsForZSet().remove(QUEUE,id); }
    static boolean active(Map<String,Object> r) {
        return r!=null && Arrays.asList("QUEUED","RUNNING","CANCEL_REQUESTED").contains(r.get("state"));
    }
    void end(Map<String,Object> r,String state,Integer code,String message) {
        end(r,state,code,message,null);
    }
    void end(Map<String,Object> r,String state,Integer code,String message,String timerReceipt) {
        if (Integer.valueOf(409).equals(code) && r.get("draft_ref")!=null && !isChatAction(r)) {
            jdbc.update("UPDATE ai_planning_run SET result_ref=draft_ref,result_revision=(SELECT revision FROM learning_schedule_draft WHERE id=? AND uid=?) WHERE id=?",r.get("draft_ref"),r.get("uid"),r.get("id"));
        }
        jdbc.update("UPDATE ai_planning_run SET state=?,error_code=?,message=?,finished_ms=?,utterance=NULL,command_json=?,lease_token=NULL,lease_ms=NULL WHERE id=?",
                state,code,message,System.currentTimeMillis(),timerReceipt,r.get("id"));
        access.release((String)r.get("uid"),(String)r.get("id"));
    }
    void expire(Map<String,Object> r,long now) {
        if(!active(r)) return;
        boolean expired=millis(r.get("deadline_ms"))<=now || "QUEUED".equals(r.get("state")) && millis(r.get("created_ms"))+10000<=now;
        boolean orphan="RUNNING".equals(r.get("state")) && r.get("lease_ms")!=null && millis(r.get("lease_ms"))<=now;
        if("CANCEL_REQUESTED".equals(r.get("state")) && (r.get("lease_ms")==null || millis(r.get("lease_ms"))<=now || expired))
            end(r,"CANCELLED",null,"已取消");
        else if(expired) end(r,"EXPIRED",504,"学习操作超时，请稍后重试。");
        else if(orphan && "SENDING".equals(r.get("phase"))) end(r,"FAILED",502,"未收到模型结果，请重新发送学习指令。");
        else if(orphan && number(r.get("attempts"))>=2 && !"READY".equals(r.get("phase"))) end(r,"FAILED",503,"任务执行中断");
    }
    public Map<String,Object> status(String uid,String id) {
        access.requirePlanning(uid);
        Map<String,Object> r=row(id,false);
        if(r==null || !uid.equals(r.get("uid"))) throw new ObjectiveException(404,"任务不存在");
        if(active(r) || "SUCCEEDED".equals(r.get("state"))) {
            model(uid,(String)r.get("model_fingerprint"));
            if(r.get("preference_id")!=null) preferences.verify(uid,(String)r.get("preference_id"));
        }
        if (isTodo(r)) return fields("runId",id,"state",r.get("state"),"recentTask",
                "SUCCEEDED".equals(r.get("state")) && r.get("result_ref")!=null,"errorCode",r.get("error_code"),"message",r.get("message"));
        if (isChatAction(r)) {
            Map<String,Object> status=fields("runId",id,"state",r.get("state"),"purpose",r.get("purpose"),
                    "errorCode",r.get("error_code"),"message",r.get("message"));
            if ("SUCCEEDED".equals(r.get("state"))) {
                if (isPomodoro(r)) status.put("timerAction",data.decode(r.get("command_json")));
                else if (isTrainingList(r)) status.put("trainingPlanId",r.get("result_ref"));
                else if (isDiagram(r)) status.put("diagram",diagrams.get(uid,id));
                else status.put("studyPlan",chatPlans.view(uid,(String)r.get("result_ref")));
            }
            return status;
        }
        return fields("runId",id,"state",r.get("state"),"draftRef",r.get("result_ref"),"revision",r.get("result_revision"),
                "errorCode",r.get("error_code"),"message",r.get("message"));
    }
    public Map<String,Object> cancel(String uid,String id) {
        return tx(()->{
            access.requireActiveUser(uid);
            Map<String,Object> r=row(id,true);
            if(r==null || !uid.equals(r.get("uid"))) throw new ObjectiveException(404,"任务不存在");
            if("QUEUED".equals(r.get("state")) || active(r)&&"READY".equals(r.get("phase"))) end(r,"CANCELLED",null,"已取消");
            else if("RUNNING".equals(r.get("state"))) jdbc.update("UPDATE ai_planning_run SET state='CANCEL_REQUESTED' WHERE id=?",id);
            return fields("runId",id,"state",row(id,false).get("state"));
        });
    }
    boolean owned(Map<String,Object> r,String token) {
        long now=System.currentTimeMillis();
        return r!=null && "RUNNING".equals(r.get("state")) && token.equals(r.get("lease_token")) && millis(r.get("lease_ms"))>now && millis(r.get("deadline_ms"))>now;
    }
    Map<String,Object> claim(String id,String token) {
        return tx(()->{
            Map<String,Object> r=row(id,true);
            long now=System.currentTimeMillis();
            expire(r,now);
            r=row(id,false);
            if(!active(r) || !"NEW".equals(r.get("phase")) || "CANCEL_REQUESTED".equals(r.get("state"))
                    || r.get("lease_ms")!=null && millis(r.get("lease_ms"))>now) return null;
            jdbc.update("UPDATE ai_planning_run SET state='RUNNING',lease_token=?,lease_ms=?,started_ms=COALESCE(started_ms,?),attempts=attempts+1 WHERE id=?",token,now+15000,now,id);
            return r;
        });
    }
    boolean heartbeat(String id,String token) {
        long now=System.currentTimeMillis();
        return jdbc.update("UPDATE ai_planning_run SET lease_ms=? WHERE id=? AND state='RUNNING' AND lease_token=? AND lease_ms>? AND deadline_ms>?",now+15000,id,token,now,now)==1;
    }
    void authorize(Map<String,Object> r) {
        String uid=(String)r.get("uid");
        access.requirePlanning(uid);
        model(uid,(String)r.get("model_fingerprint"));
        if(r.get("preference_id")!=null) preferences.verify(uid,(String)r.get("preference_id"));
    }
    void sending(String id,String token) {
        tx(()->{
            Map<String,Object> r=row(id,true);
            if(!owned(r,token) || !"NEW".equals(r.get("phase"))) throw conflict("任务已失效");
            authorize(r);
            String uid=(String)r.get("uid");
            Map<String,Object> resolved = model(uid, (String)r.get("model_fingerprint"));
            if (sharedModels != null) {
                sharedModels.consumeQuotaIfShared(uid, resolved);
            }
            if (isTrainingList(r)) {
                Map<String,Object> offer=offer(data.decode(r.get("utterance")));
                candidateVisibility.verify(uid,rows(offer,"choices"),Boolean.TRUE.equals(offer.get("external")));
            } else if (isStudyPlan(r) && r.get("draft_ref")!=null) {
                Map<String,Object> payload=data.decode(r.get("utterance"));
                chatPlans.editable(uid,(String)payload.get("scope"),(String)r.get("draft_ref"),(Integer)r.get("base_revision"),false);
            }
            access.providerSlot(uid,id,millis(r.get("deadline_ms")));
            jdbc.update("UPDATE ai_planning_run SET phase='SENDING',model_started_ms=? WHERE id=?",System.currentTimeMillis(),id);
            return null;
        });
    }
    void recordUsage(String id,String token,Map<String,Long> usage) {
        long now=System.currentTimeMillis();
        jdbc.update("UPDATE ai_planning_run SET model_finished_ms=?,input_tokens=?,output_tokens=?,cached_input_tokens=? WHERE id=? AND lease_token=? AND phase='SENDING' AND state='RUNNING' AND lease_ms>? AND deadline_ms>?",
                now,usage.get("inputTokens"),usage.get("outputTokens"),usage.get("cachedInputTokens"),id,token,now,now);
    }

    @SuppressWarnings("unchecked")
    void ready(String id,String token,AiProviderClient.Completion result) {
        recordUsage(id,token,result.usage);
        JsonNode arguments;
        try { arguments=data.json.readTree(result.content); }
        catch(Exception e) { throw new ObjectiveException(422,"模型返回的操作格式无效，请重述要求。"); }
        tx(()->{
            Map<String,Object> r=row(id,true);
            if(!owned(r,token) || !"SENDING".equals(r.get("phase"))) throw conflict("任务已失效");
            authorize(r);
            String command;
            if (isDiagram(r)) {
                Map<String,Object> payload=data.decode(r.get("utterance"));
                command=data.encode(AiDiagramCommand.parse(arguments,(Map<String,Object>)payload.get("source"),id));
            } else if (isStudyPlan(r)) {
                Map<String,Object> payload=data.decode(r.get("utterance"));
                List<Map<String,Object>> slots=AiStudyPlanCommand.parse(arguments,(String)payload.get("operation"),
                        (Map<String,Object>)payload.get("limits"),rows(payload,"previous"),(String)payload.get("latest"));
                command=data.encode(fields("scope",payload.get("scope"),"slots",slots));
            } else if (isChatAction(r)) {
                Map<String,Object> payload=data.decode(r.get("utterance"));
                String operation=(String)payload.get("operation");
                if (isTodo(r)) AiTodoCommand.parse(arguments,operation,(String)payload.get("latest"),payload.get("recentId")!=null);
                else if (isPomodoro(r)) {
                    if (payload.containsKey("limits")) AiPomodoroCommand.parse(arguments,operation,(Map<String,Object>)payload.get("limits"));
                    else AiPomodoroCommand.parse(arguments,operation);
                }
                else AiTrainingListCommand.parse(arguments,offer(payload));
                payload.remove("messages");
                payload.put("arguments",arguments);
                command=data.encode(payload);
            } else {
                LocalDate today=LocalDate.now(PlanningCommand.ZONE);
                JsonNode effective=arguments;
                if(r.get("preference_id")!=null) effective=preferences.fill(arguments,preferences.verify((String)r.get("uid"),(String)r.get("preference_id")),today);
                command=data.encode(PlanningCommand.parse(effective,today).normalized());
            }
            jdbc.update("UPDATE ai_planning_run SET phase='READY',step_no=1,command_json=?,command_hash=?,utterance=NULL,lease_token=NULL,lease_ms=NULL WHERE id=?",command,hash(command),id);
            return null;
        });
    }
    void failed(String id,String token,Exception reason) {
        tx(()->{
            Map<String,Object> r=row(id,true);
            if(!active(r) || !token.equals(r.get("lease_token"))) return null;
            if("CANCEL_REQUESTED".equals(r.get("state"))) end(r,"CANCELLED",null,"已取消");
            else if(owned(r,token)) {
                boolean known=reason instanceof ObjectiveException;
                end(r,"FAILED",known?((ObjectiveException)reason).getStatus():503,
                        known?reason.getMessage():"学习操作暂不可用，请稍后重试。");
            }
            return null;
        });
    }

    @SuppressWarnings("unchecked")
    static Map<String,Object> offer(Map<String,Object> payload) { return (Map<String,Object>)payload.get("offer"); }
}
