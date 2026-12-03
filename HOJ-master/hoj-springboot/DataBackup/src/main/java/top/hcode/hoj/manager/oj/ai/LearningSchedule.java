package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningCandidateStore;
import top.hcode.hoj.manager.oj.LearningRecommendationManager;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@Service
public class LearningSchedule {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AiAccessGuard access;
    @Autowired private LearningRecommendationManager recommendations;
    @Autowired private LearningCandidateStore candidates;
    @Autowired private AlgorithmCatalog catalog;
    @Autowired private PlanningData data;
    @Autowired private PlanningPreferences preferences;

    void lockOwner(String uid) {
        if (jdbc.queryForList("SELECT uuid FROM user_info WHERE uuid=? AND status=0 FOR UPDATE", uid).isEmpty())
            throw new ObjectiveException(403, "账户不可用");
    }
    private Map<String,Object> own(String uid, String id, boolean lock) {
        List<Map<String,Object>> found = jdbc.queryForList("SELECT * FROM learning_schedule_draft WHERE uid=? AND id=?" + (lock ? " FOR UPDATE" : ""), uid, id);
        if (found.isEmpty()) throw new ObjectiveException(404, "草稿不存在");
        return found.get(0);
    }
    private String group(String topic) {
        if (topic.isEmpty()) return "";
        for (Map.Entry<String,String> entry : catalog.groups().entrySet()) {
            if (entry.getKey().equalsIgnoreCase(topic) || entry.getValue().equals(topic)) return entry.getKey();
        }
        AlgorithmCatalog.Topic mapped = catalog.topicForTag(topic);
        if (mapped != null) return mapped.getGroupCode();
        throw new ObjectiveException(422, "请在表单中选择一个已收录的知识方向");
    }
    public Map<String,Object> overview(String uid) {
        access.requirePlanning(uid);
        long now=System.currentTimeMillis();
        List<String> arms=jdbc.queryForList("SELECT arm FROM learning_planning_trial WHERE uid=? AND starts_ms<=? AND ends_ms>?",String.class,uid,now,now);
        if(!arms.isEmpty()) jdbc.update("UPDATE learning_planning_trial SET entered_ms=? WHERE uid=? AND entered_ms IS NULL",now,uid);
        return fields("groups", catalog.groups(), "trialArm",arms.isEmpty()?null:arms.get(0), "preferenceTrial",preferences.view(uid),
                "drafts", jdbc.queryForList("SELECT id,title,revision FROM learning_schedule_draft WHERE uid=? AND plan_id IS NULL ORDER BY updated_ms DESC LIMIT 30", uid));
    }
    private void recordGenerated(String uid,Map<String,Object> draft,String mode) {
        long now=System.currentTimeMillis();
        jdbc.update("UPDATE learning_planning_trial SET first_draft=?,first_interface=? WHERE uid=? AND entered_ms IS NOT NULL AND first_draft IS NULL AND starts_ms<=? AND ends_ms>?",draft.get("id"),mode,uid,now,now);
    }
    public void displayed(String uid,String id) {
        access.requirePlanning(uid);
        long now=System.currentTimeMillis();
        jdbc.update("UPDATE learning_planning_trial SET displayed_ms=? WHERE uid=? AND first_draft=? AND displayed_ms IS NULL AND starts_ms<=? AND ends_ms>?",now,uid,id,now,now);
    }
    public Map<String,Object> draft(String uid, String id) {
        access.requirePlanning(uid);
        Map<String,Object> row = own(uid,id,false), snapshot = data.decode(row.get("snapshot_json"));
        // Re-resolve public titles and links on every read, including a reopened old draft.
        List<Map<String,Object>> slots = rows(snapshot,"slots");
        Map<String,LearningCandidateStore.Candidate> visible = visible(uid,slots);
        for (Map<String,Object> slot : slots) {
            if (slot.get("candidate") == null) continue;
            LearningCandidateStore.Candidate current = visible.get(slot.get("candidate"));
            slot.put("available", current != null);
            slot.put("title", current == null ? "题目已不可用" : current.title);
            slot.put("url", current == null ? null : current.url);
            if (current == null) slot.remove("reasons");
        }
        access.requirePlanning(uid);
        return fields("id",id,"revision",row.get("revision"),"planId",row.get("plan_id"),"title",row.get("title"),"schedule",snapshot);
    }
    private Map<String,LearningCandidateStore.Candidate> visible(String uid,List<Map<String,Object>> slots) {
        List<String> ids = slots.stream().map(s -> (String)s.get("candidate")).filter(Objects::nonNull).distinct().collect(Collectors.toList());
        return ids.isEmpty() ? Collections.emptyMap() : candidates.planningCandidates(uid,ids).stream()
                .collect(Collectors.toMap(candidate->candidate.id,candidate->candidate));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> changeRule(String uid,String ref,Integer revision,com.fasterxml.jackson.databind.JsonNode command,String preference,boolean swap) {
        LocalDate today=LocalDate.now(PlanningCommand.ZONE);
        if(preference!=null) {
            lockOwner(uid); access.requirePlanning(uid);
            if(ref!=null) throw conflict("已保存偏好只用于制定新计划");
            command=preferences.fill(command,preferences.verify(uid,preference),today);
        }
        Map<String,Object> draft=change(uid,ref,revision,PlanningCommand.parse(command,today),swap);
        if(ref==null) recordGenerated(uid,draft,"RULE");
        return draft;
    }
    void recordAgentDraft(String uid,Map<String,Object> draft) { recordGenerated(uid,draft,"AGENT"); }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> change(String uid, String ref, Integer version, PlanningCommand command) {
        return change(uid,ref,version,command,false);
    }

    private Map<String,Object> change(String uid,String ref,Integer version,PlanningCommand command,boolean swap) {
        lockOwner(uid);
        access.requirePlanning(uid);
        if ("MOVE".equals(command.operation)) return move(uid,ref,version,command,swap);
        if (ref != null || version != null) throw conflict("请从新草稿开始创建");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM learning_schedule_draft WHERE uid=? AND plan_id IS NULL", Integer.class,uid) >= 30)
            throw conflict("未确认的草稿已达 30 份，请先确认或丢弃旧草稿");
        String group = group(command.topic);
        String title = command.reading.isEmpty() ? (group.isEmpty() ? "个人" : catalog.groups().get(group)) + "训练计划" : "阅读计划";
        List<Map<String,Object>> slots = new ArrayList<>();
        List<String> unfilled = new ArrayList<>();
        Map<String,Object> basis = Collections.emptyMap();
        List<Map<String,Object>> items = Collections.emptyList();
        if (command.reading.isEmpty()) {
            Map<String,Object> selection = recommendations.schedule(uid,group,command.dates.size());
            items = rows(selection,"items");
            basis = data.json.convertValue(selection.get("basis"), Map.class);
        }
        for (int i=0;i<command.dates.size();i++) {
            String day = command.dates.get(i);
            if (command.reading.isEmpty() && i>=items.size()) { unfilled.add(day); continue; }
            Map<String,Object> slot = fields("date",day,"minutes",command.minutes);
            if (!command.reading.isEmpty()) slot.put("reading",command.reading);
            else {
                slot.put("candidate",items.get(i).get("id"));
                slot.put("reasons",items.get(i).get("reasons"));
            }
            slots.add(slot);
        }
        if (slots.isEmpty()) throw new ObjectiveException(422,"此方向暂时没有可安排的新题，请调整方向或安排阅读");
        String id = id();
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO learning_schedule_draft(id,uid,revision,created_ms,updated_ms,title,snapshot_json) VALUES(?,?,1,?,?,?,?)",
                id,uid,now,now,title,data.encode(fields("slots",slots,"unfilledDates",unfilled,"basis",basis)));
        access.requirePlanning(uid);
        access.fenceContestMode();
        return fields("id",id,"revision",1);
    }
    private Map<String,Object> move(String uid,String ref,Integer version,PlanningCommand command,boolean swap) {
        Map<String,Object> row=own(uid,ref,true);
        requireVersion(row,version);
        Map<String,Object> snapshot=data.decode(row.get("snapshot_json"));
        List<Map<String,Object>> slots=rows(snapshot,"slots");
        Map<String,Object> source=null, destination=null;
        for (Map<String,Object> slot : slots) {
            if (command.toDate.equals(slot.get("date"))) destination=slot;
            if (command.fromDate.equals(slot.get("date"))) source=slot;
        }
        if (source==null) throw conflict("原日期没有安排，请刷新草稿");
        if (source==destination) throw conflict("请选择不同的日期");
        if (destination!=null) {
            if(!swap) throw conflict("目标日期已有安排，可交换两天的时段或另选日期");
            PlanningCommand.future(command.fromDate,LocalDate.now(PlanningCommand.ZONE));
            destination.put("date",command.fromDate);
        }
        source.put("date",command.toDate);
        ((List<?>)snapshot.get("unfilledDates")).remove(command.toDate);
        slots.sort(Comparator.comparing(s -> s.get("date").toString()));
        jdbc.update("UPDATE learning_schedule_draft SET revision=revision+1,updated_ms=?,snapshot_json=? WHERE uid=? AND id=?",
                System.currentTimeMillis(),data.encode(snapshot),uid,ref);
        access.requirePlanning(uid);
        access.fenceContestMode();
        return fields("id",ref,"revision",version+1);
    }
    private void requireVersion(Map<String,Object> row,Integer expected) {
        if (expected==null || number(row.get("revision"))!=expected || row.get("plan_id")!=null)
            throw conflict("草稿已更新，请读取最新版本 " + row.get("revision"));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> discard(String uid,String ref,int revision) {
        lockOwner(uid); access.requirePlanning(uid);
        requireVersion(own(uid,ref,true),revision);
        jdbc.update("DELETE FROM learning_schedule_draft WHERE uid=? AND id=?",uid,ref);
        return fields("id",ref);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> confirm(String uid,String ref,int version) {
        lockOwner(uid); access.requirePlanning(uid);
        Map<String,Object> row=own(uid,ref,true);
        if (row.get("plan_id")!=null && number(row.get("confirmed_revision"))==version)
            return fields("id",row.get("plan_id"));
        requireVersion(row,version);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM learning_training_plan WHERE uid=? AND state='ACTIVE'", Integer.class,uid)>=20
                || jdbc.queryForObject("SELECT COUNT(*) FROM learning_training_plan WHERE uid=? AND state<>'DELETED'",Integer.class,uid)>=200)
            throw conflict("训练清单已达上限，请先归档或清理");
        Map<String,Object> snapshot=data.decode(row.get("snapshot_json"));
        List<Map<String,Object>> slots=rows(snapshot,"slots"), items=new ArrayList<>();
        Map<String,LearningCandidateStore.Candidate> visible=visible(uid,slots);
        String plan=id();
        long now=System.currentTimeMillis();
        for (Map<String,Object> slot:slots) {
            String day=(String)slot.get("date");
            PlanningCommand.future(day,LocalDate.now(PlanningCommand.ZONE));
            requireFreeDay(uid,day);
            String candidate=(String)slot.get("candidate"), title=(String)slot.get("reading");
            Long pid=null;
            if (candidate!=null) {
                LearningCandidateStore.Candidate problem=visible.get(candidate);
                if (problem==null) throw conflict("候选题已不可见，请重新生成草稿");
                pid=Long.valueOf(candidate.substring("PROGRAMMING:".length()));
                title=problem.title;
                items.add(fields("id",candidate,"displayId",problem.displayId,"title",title,"url",problem.url,"source","HOJ","kind","PROGRAMMING","reasons",slot.get("reasons")));
            }
            createTask(uid,plan,pid,title,day,number(slot.get("minutes")),null,now);
        }
        Map<String,Object> saved=fields("type","SCHEDULE","filters",fields("source","HOJ"),"basis",snapshot.get("basis"),"items",items);
        jdbc.update("INSERT INTO learning_training_plan(id,uid,request_id,request_hash,name,state,snapshot_json,revision,created_at,updated_at) VALUES(?,?,?,?,?,'ACTIVE',?,1,?,?)",
                plan,uid,"schedule_"+ref,hash(ref+"/"+version),row.get("title"),data.encode(saved),new Timestamp(now),new Timestamp(now));
        jdbc.update("UPDATE learning_schedule_draft SET plan_id=?,confirmed_revision=? WHERE id=?",plan,version,ref);
        access.requirePlanning(uid);
        access.fenceContestMode();
        return fields("id",plan);
    }
    void requireFreeDay(String uid,String day) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM learning_task_slot s JOIN learning_account_task t ON t.id=s.task_id JOIN learning_training_plan p ON p.id=t.plan_id WHERE s.uid=? AND s.slot_date=? AND p.state='ACTIVE' AND t.deleted_ms IS NULL",Integer.class,uid,day)>0)
            throw conflict("该日期已有账户任务，请先移动原任务或改选日期");
    }
    String createTask(String uid,String plan,Long pid,String title,String day,int minutes,String importKey,long now) {
        String id=id();
        jdbc.update("INSERT INTO learning_account_task(id,uid,plan_id,kind,problem_id,title,assigned_ms,original_due,current_due,budget_minutes,import_key) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                id,uid,plan,pid==null?"READING":"PROBLEM",pid,title,now,day,day,minutes,importKey);
        jdbc.update("INSERT INTO learning_task_slot(task_id,uid,slot_date,minutes) VALUES(?,?,?,?)",id,uid,day,minutes);
        jdbc.update("INSERT INTO learning_task_event(task_id,kind,new_due,occurred_ms,observed_ms) VALUES(?,'ASSIGNED',?,?,?)",id,day,now,now);
        return id;
    }
}
