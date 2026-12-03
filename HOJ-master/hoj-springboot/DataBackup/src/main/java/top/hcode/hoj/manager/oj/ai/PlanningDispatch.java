package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.LearningTrainingPlanManager;
import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@Component
public class PlanningDispatch {
    @Autowired private PlanningRunStore store;
    @Autowired private LearningSchedule schedule;
    @Autowired private LearningAccountTasks tasks;
    @Autowired private LearningTrainingPlanManager trainingPlans;
    private static final Logger LOG=LoggerFactory.getLogger(PlanningDispatch.class);
    private final ScheduledExecutorService scanner=Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"planning-dispatch"));
    private long lastWarning;

    @PostConstruct void start() {
        scanner.scheduleWithFixedDelay(()->{
            try { tick(); }
            catch(RuntimeException e) {
                long now=System.currentTimeMillis();
                if(now-lastWarning>60_000) {
                    LOG.warn("Planning dispatch temporarily unavailable ({})",e.getClass().getSimpleName());
                    lastWarning=now;
                }
            }
        },750,750,TimeUnit.MILLISECONDS);
    }

    @PreDestroy void stop() { scanner.shutdownNow(); }

    public void tick() {
        long now=System.currentTimeMillis();
        List<String> runs=store.jdbc.queryForList("SELECT id FROM ai_planning_run WHERE (state='QUEUED' AND created_ms<=?) OR (state IN ('RUNNING','CANCEL_REQUESTED') AND (phase='READY' OR lease_ms<=? OR deadline_ms<=?)) ORDER BY created_ms LIMIT 48",String.class,now-1500,now,now);
        for(String id:runs) {
            try { dispatch(id); }
            catch(org.springframework.dao.TransientDataAccessException ignored) { /* The next scan resumes a rolled-back command. */ }
        }
    }
    void dispatch(String id) {
        try {
            String action=store.tx(()->{
                Map<String,Object> run=store.row(id,true);
                store.expire(run,System.currentTimeMillis());
                run=store.row(id,false);
                if(!PlanningRunStore.active(run)) return "ACK";
                if("CANCEL_REQUESTED".equals(run.get("state"))) return "WAIT";
                if("NEW".equals(run.get("phase"))) return "ENQUEUE";
                if(!"READY".equals(run.get("phase"))) return "WAIT";
                store.authorize(run);
                String serialized=(String)run.get("command_json");
                if(run.get("step_no")==null || number(run.get("step_no"))!=1 || serialized==null || !hash(serialized).equals(run.get("command_hash")))
                    throw new ObjectiveException(409,"规划指令已变化");
                Map<String,Object> result=apply(run,serialized);
                store.authorize(run);
                store.access.fenceContestMode();
                if(millis(run.get("deadline_ms"))<=System.currentTimeMillis()) throw new ObjectiveException(504,"任务超时");
                store.jdbc.update("UPDATE ai_planning_run SET result_ref=?,result_revision=? WHERE id=?",result.get("id"),result.get("revision"),id);
                store.end(run,"SUCCEEDED",null,(String)result.get("message"),
                        PlanningRunStore.isPomodoro(run) ? store.data.encode(result.get("timer")) : null);
                return "ACK";
            });
            if("ENQUEUE".equals(action)) store.enqueue(id);
            if("ACK".equals(action)) store.ack(id);
        } catch(ObjectiveException e) {
            // Roll back tentative draft changes first. Cancellation can win during this gap.
            store.tx(()->{
                Map<String,Object> run=store.row(id,true);
                if(PlanningRunStore.active(run) && !"CANCEL_REQUESTED".equals(run.get("state")))
                    store.end(run,e.getStatus()==504?"EXPIRED":"FAILED",e.getStatus(),e.getMessage());
                return null;
            });
        }
    }

    private Map<String,Object> apply(Map<String,Object> run,String serialized) {
        String uid=(String)run.get("uid");
        if (PlanningRunStore.isDiagram(run)) {
            store.diagrams.save(uid,(String)run.get("id"),serialized);
            return fields("message","已整理知识图。");
        }
        if (PlanningRunStore.isStudyPlan(run)) {
            Map<String,Object> payload=store.data.decode(serialized);
            Map<String,Object> result=store.chatPlans.save(uid,(String)payload.get("scope"),
                    (String)run.get("draft_ref"),(Integer)run.get("base_revision"),rows(payload,"slots"));
            result.put("message","可以继续调整日期、内容或时长。准备好后，说「执行」或点「保存到待办」。");
            return result;
        }
        if (PlanningRunStore.isTodo(run)) {
            Map<String,Object> payload=store.data.decode(serialized);
            String recentId=(String)payload.get("recentId");
            AiTodoCommand command=AiTodoCommand.parse(store.data.json.valueToTree(payload.get("arguments")),
                    (String)payload.get("operation"),(String)payload.get("latest"),recentId!=null);
            return tasks.applyTodoCommand(uid,command,recentId,(Integer)payload.get("recentRevision"),
                    millis(payload.getOrDefault("lastEvent",0L)));
        }
        if (PlanningRunStore.isPomodoro(run)) {
            Map<String,Object> payload=store.data.decode(serialized);
            return fields("timer",AiPomodoroCommand.parse(store.data.json.valueToTree(payload.get("arguments")),(String)payload.get("operation")));
        }
        if (PlanningRunStore.isTrainingList(run)) {
            Map<String,Object> payload=store.data.decode(serialized), offer=PlanningRunStore.offer(payload);
            AiTrainingListCommand command=AiTrainingListCommand.parse(store.data.json.valueToTree(payload.get("arguments")),offer);
            Map<String,Object> plan=trainingPlans.createFromAgent(uid,(String)run.get("id"),command.name,(String)offer.get("group"),
                    Boolean.TRUE.equals(offer.get("external")),(String)offer.get("fingerprint"),command.ids);
            String text="已创建训练清单「"+command.name+"」，共 "+command.ids.size()+" 道题。";
            if (command.ids.size()<number(offer.get("wanted"))) text+="当前匹配的候选题不足，已保存可选题。";
            return fields("id",plan.get("id"),"revision",1,"message",text);
        }
        PlanningCommand command;
        try { command=PlanningCommand.parse(store.data.json.readTree(serialized),LocalDate.now(PlanningCommand.ZONE)); }
        catch(java.io.IOException e) { throw new ObjectiveException(422,"训练约束格式无效"); }
        Map<String,Object> draft=schedule.change(uid,(String)run.get("draft_ref"),(Integer)run.get("base_revision"),command);
        if(run.get("draft_ref")==null) schedule.recordAgentDraft(uid,draft);
        return draft;
    }
}
