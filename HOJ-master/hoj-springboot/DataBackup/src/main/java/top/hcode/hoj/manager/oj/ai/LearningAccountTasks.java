package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;
import java.time.*;
import java.util.*;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@Service
public class LearningAccountTasks {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AiAccessGuard access;
    @Autowired private LearningSchedule schedules;

    private static final String LIVE = " FROM learning_account_task t LEFT JOIN learning_training_plan p ON p.id=t.plan_id "
            + "LEFT JOIN problem b ON b.id=t.problem_id AND b.auth=1 AND COALESCE(b.is_group,0)=0 AND b.gid IS NULL "
            + "WHERE t.uid=? AND t.deleted_ms IS NULL AND (t.plan_id IS NULL OR p.state='ACTIVE')";
    private static final String VERDICTS = " FROM judge j WHERE j.pid=b.id AND j.uid=? AND j.cid=0 AND j.gid IS NULL "
            + "AND j.paper_run_id IS NULL AND COALESCE(j.judger,'')<>'CodeforcesSync' AND j.submit_time>=FROM_UNIXTIME(t.assigned_ms/1000.0) ";

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> list(String uid,String plan,int page,String day) {
        access.requirePlanning(uid);
        if (page<1 || page>1000) throw new ObjectiveException(400,"页码无效");
        schedules.lockOwner(uid);
        String filter=plan==null?"":" AND t.plan_id=?";
        List<Object> args=new ArrayList<>(Arrays.asList(uid,uid,uid));
        if (plan!=null) args.add(plan);
        if(day!=null) {
            filter+=" AND EXISTS(SELECT 1 FROM learning_task_slot s WHERE s.task_id=t.id AND s.slot_date=?)";
            args.add(PlanningCommand.date(day).toString());
        }
        args.add((page-1)*50);
        List<Map<String,Object>> tasks=jdbc.queryForList("SELECT t.id,t.kind,t.revision,t.plan_id AS planId,p.name AS planName,"
                +"CASE WHEN t.problem_id IS NULL THEN t.title ELSE b.title END AS title,b.problem_id AS displayId,"
                +"CAST(t.original_due AS CHAR(10)) AS originalDueAt,CAST(t.current_due AS CHAR(10)) AS currentDueAt,"
                +"t.budget_minutes AS minutes,t.self_done_ms,t.observed_ac_ms,t.first_submit_id,"
                +"(SELECT j.submit_id"+VERDICTS+"AND j.status IN(-3,-2,-1,0,1,2,3,8) ORDER BY j.submit_time,j.submit_id LIMIT 1) AS firstSubmitId,"
                +"(SELECT UNIX_TIMESTAMP(MIN(j.submit_time))*1000"+VERDICTS+"AND j.status=0) AS accepted_at"+LIVE+filter
                +" ORDER BY t.assigned_ms DESC,t.id LIMIT 51 OFFSET ?",args.toArray());
        boolean more=tasks.size()>50;
        if (more) tasks.remove(50);
        long now=System.currentTimeMillis();
        for (Map<String,Object> task:tasks) {
            boolean problem="PROBLEM".equals(task.get("kind"));
            Object ac=task.remove("accepted_at");
            Long completed=ac==null?null:Long.valueOf(millis(ac));
            Object prior=task.remove("observed_ac_ms"),priorFirst=task.remove("first_submit_id");
            Object self=task.remove("self_done_ms");
            if (problem && (!Objects.equals(prior,completed)||!Objects.equals(priorFirst,task.get("firstSubmitId")))) {
                jdbc.update("UPDATE learning_account_task SET observed_ac_ms=?,first_submit_id=? WHERE id=?",completed,task.get("firstSubmitId"),task.get("id"));
                jdbc.update("INSERT INTO learning_task_event(task_id,kind,occurred_ms,observed_ms) VALUES(?,?,?,?)",task.get("id"),
                        completed!=null?"AC_OBSERVED":prior!=null?"AC_RETRACTED":"ATTEMPT_OBSERVED",completed!=null?completed:now,now);
            }
            if (!problem && self!=null) completed=millis(self);
            task.put("completedAt",completed);
            task.put("status",task.get("title")==null?"UNAVAILABLE":completed!=null?"DONE":task.get("firstSubmitId")!=null?"IN_PROGRESS":"OPEN");
            String original=(String)task.get("originalDueAt");
            task.put("onTime",completed==null || original==null?null:!Instant.ofEpochMilli(completed)
                    .atZone(PlanningCommand.ZONE).toLocalDate().isAfter(LocalDate.parse(original)));
        }
        if (!tasks.isEmpty()) {
            Map<Object,List<Map<String,Object>>> byTask=new HashMap<>();
            for (Map<String,Object> task:tasks) {
                List<Map<String,Object>> slots=new ArrayList<>();
                byTask.put(task.get("id"),slots); task.put("slots",slots);
            }
            List<Map<String,Object>> dates=jdbc.queryForList("SELECT task_id,CAST(slot_date AS CHAR(10)) AS date,minutes FROM learning_task_slot WHERE task_id IN ("
                    +String.join(",",Collections.nCopies(tasks.size(),"?"))+") ORDER BY slot_date",byTask.keySet().toArray());
            for (Map<String,Object> slot:dates) {
                byTask.get(slot.remove("task_id")).add(slot);
            }
        }
        access.requirePlanning(uid);
        return fields("items",tasks,"hasMore",more,"observedAt",now);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> edit(String uid,String id,Integer revision,String operation,String from,String to) {
        access.requirePlanning(uid); schedules.lockOwner(uid);
        Map<String,Object> task=locked(uid,id,revision);
        long now=System.currentTimeMillis();
        String oldDue=(String)task.get("current_due"), newDue=oldDue;
        if ("DONE".equals(operation)||"REOPEN".equals(operation)) {
            if ("PROBLEM".equals(task.get("kind"))) throw new ObjectiveException(400,"做题任务由判题结果记录");
            jdbc.update("UPDATE learning_account_task SET self_done_ms=? WHERE id=?","DONE".equals(operation)?Long.valueOf(now):null,id);
        } else if ("MOVE".equals(operation)||"SPLIT".equals(operation)) {
            String target=PlanningCommand.future(to,LocalDate.now(PlanningCommand.ZONE)).toString();
            String origin=PlanningCommand.date(from).toString();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM learning_task_slot WHERE task_id=? AND slot_date=?",Integer.class,id,origin)!=1) throw conflict("原时段已发生变化");
            schedules.requireFreeDay(uid,target);
            if ("MOVE".equals(operation)) jdbc.update("UPDATE learning_task_slot SET slot_date=? WHERE task_id=? AND slot_date=?",target,id,origin);
            else jdbc.update("INSERT INTO learning_task_slot(task_id,uid,slot_date,minutes) VALUES(?,?,?,?)",id,uid,target,task.get("budget_minutes"));
            newDue=jdbc.queryForObject("SELECT CAST(MAX(slot_date) AS CHAR(10)) FROM learning_task_slot WHERE task_id=?",String.class,id);
        } else throw new ObjectiveException(400,"任务操作无效");
        jdbc.update("UPDATE learning_account_task SET current_due=?,revision=revision+1 WHERE id=?",newDue,id);
        jdbc.update("INSERT INTO learning_task_event(task_id,kind,old_due,new_due,occurred_ms,observed_ms) VALUES(?,?,?,?,?,?)",id,operation,oldDue,newDue,now,now);
        access.requirePlanning(uid);
        return fields("id",id,"revision",revision+1);
    }

    public static class TodoChange {
        public Integer revision, minutes;
        public String title, dueDate;
        public Boolean completed;
    }

    void applyStudyPlan(String uid,List<Map<String,Object>> slots) {
        schedules.lockOwner(uid);
        for (Map<String,Object> slot : slots) {
            TodoChange change=new TodoChange();
            change.title=(String)slot.get("title");
            change.dueDate=(String)slot.get("date");
            change.minutes=number(slot.get("minutes"));
            insertTodo(uid,change,null);
        }
    }

    Map<String,Object> applyTodoCommand(String uid,AiTodoCommand command,String recentId,Integer recentRevision,long lastEvent) {
        schedules.lockOwner(uid);
        if ("ADD".equals(command.operation)) {
            Map<String,Object> added = null;
            for (TodoChange input : command.items) added = insertTodo(uid,input,null);
            if (command.items.size() == 1) {
                TodoChange input = command.items.get(0);
                added.put("message",todoReceipt("已添加",input.title,todoDate(input.dueDate)));
                return added;
            }
            return fields("message","已添加 " + command.items.size() + " 项待办。");
        }
        Map<String,Object> task;
        if (command.recent) {
            task = locked(uid,recentId,recentRevision);
        } else {
            String title = "CASE WHEN t.problem_id IS NULL THEN t.title "
                    + "ELSE CONVERT(b.title USING utf8mb4) COLLATE utf8mb4_unicode_ci END";
            String day = command.targetDate == null ? "" : " AND EXISTS(SELECT 1 FROM learning_task_slot s WHERE s.task_id=t.id AND s.slot_date=?)";
            Object[] params = command.targetDate == null ? new Object[]{uid,command.targetTitle}
                    : new Object[]{uid,command.targetTitle,command.targetDate};
            String select = "SELECT t.id,t.revision" + LIVE;
            List<Map<String,Object>> matches = jdbc.queryForList(select+" AND ("+title+")=?"+day+" LIMIT 2",params);
            if (matches.isEmpty()) matches = jdbc.queryForList(select+" AND LOCATE(?,("+title+"))>0"+day+" LIMIT 2",params);
            if (matches.size() != 1) throw conflict(matches.isEmpty()
                    ? "找不到这项待办，请写明待办的名称。"
                    : "有多项待办符合这个名称，请补充原日期或在列表里选择。");
            Map<String,Object> match = matches.get(0);
            task = locked(uid,(String)match.get("id"),number(match.get("revision")));
            if (jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM learning_task_event WHERE task_id=? AND id>? "
                    +"AND kind IN ('ASSIGNED','TODO_UPDATED','MOVE','SPLIT','DONE','REOPEN','REMOVED'))",
                    Boolean.class,task.get("id"),lastEvent)) throw conflict("待办已更新，请查看当前内容后重试");
        }
        if (command.shiftDays != null) {
            String currentDue = (String)task.get("current_due");
            if (currentDue == null) throw conflict("该待办没有日期，请直接指定要改到哪一天。");
            command.changes.dueDate = PlanningCommand.date(currentDue).plusDays(command.shiftDays).toString();
        }
        Map<String,Object> result = changeTodo(uid,task,command.changes);
        String title = command.changes.title == null ? (String)task.get("display_title") : todoTitle(command.changes.title);
        String due = command.changes.dueDate == null ? null : todoDate(command.changes.dueDate);
        result.put("message",todoReceipt("已更新",title,due));
        return result;
    }

    private static String todoReceipt(String action,String title,String day) {
        String shortTitle = title.length() > 140 ? title.substring(0,140) + "…" : title;
        return action + "待办「" + shortTitle + "」" + (day == null ? "" : "，日期 " + day) + "。";
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> addTodo(String uid,TodoChange input) {
        access.requirePlanning(uid);
        schedules.lockOwner(uid);
        Map<String,Object> todo=insertTodo(uid,input,null);
        access.requirePlanning(uid);
        return todo;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> updateTodo(String uid,String id,TodoChange input) {
        access.requirePlanning(uid);
        schedules.lockOwner(uid);
        Map<String,Object> task=locked(uid,id,input.revision);
        Map<String,Object> updated=changeTodo(uid,task,input);
        access.requirePlanning(uid);
        return updated;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> deleteTodo(String uid,String id,Integer revision) {
        access.requirePlanning(uid);
        schedules.lockOwner(uid);
        Map<String,Object> task=locked(uid,id,revision);
        if(task.get("plan_id")!=null) throw conflict("该待办关联了已保存的训练记录");
        long now=System.currentTimeMillis();
        jdbc.update("UPDATE learning_account_task SET deleted_ms=?,revision=revision+1 WHERE id=? AND uid=?",now,id,uid);
        event(id,"REMOVED",(String)task.get("current_due"),null,now);
        access.requirePlanning(uid);
        return Collections.emptyMap();
    }

    private Map<String,Object> locked(String uid,String id,Integer revision) {
        List<Map<String,Object>> found=jdbc.queryForList("SELECT t.id,t.revision,t.plan_id,t.kind,t.title,t.budget_minutes,t.self_done_ms,"
                +"CAST(t.current_due AS CHAR(10)) AS current_due,COALESCE(b.title,t.title) AS display_title"
                +LIVE+" AND t.id=? AND (t.problem_id IS NULL OR b.id IS NOT NULL) FOR UPDATE",uid,id);
        if(found.isEmpty()) throw new ObjectiveException(404,"待办不存在");
        Map<String,Object> task=found.get(0);
        if(revision==null || number(task.get("revision"))!=revision) throw conflict("待办已更新，请查看当前内容后重试");
        return task;
    }

    private Map<String,Object> insertTodo(String uid,TodoChange input,String importKey) {
        if(input==null) throw badTodo();
        String title=todoTitle(input.title);
        String due=todoDate(input.dueDate);
        int minutes=todoMinutes(input.minutes);
        String id=id();
        long now=System.currentTimeMillis();
        jdbc.update("INSERT INTO learning_account_task(id,uid,kind,title,assigned_ms,original_due,current_due,budget_minutes,self_done_ms,import_key) "
                        +"VALUES(?,?,'TODO',?,?,?,?,?,?,?)",id,uid,title,now,due,due,minutes,Boolean.TRUE.equals(input.completed)?now:null,importKey);
        if(due!=null) saveSlot(uid,id,due,minutes);
        event(id,"ASSIGNED",null,due,now);
        return fields("id",id,"revision",1);
    }

    private Map<String,Object> changeTodo(String uid,Map<String,Object> task,TodoChange input) {
        if(input.title==null && input.dueDate==null && input.minutes==null && input.completed==null) throw badTodo();
        boolean programming="PROBLEM".equals(task.get("kind"));
        if(programming && (input.title!=null || input.completed!=null)) throw conflict("做题待办可调整日期与时间，完成状态由判题结果更新");
        String id=(String)task.get("id");
        boolean reschedule=input.dueDate!=null;
        String oldDue=(String)task.get("current_due");
        String newDue=reschedule?todoDate(input.dueDate):oldDue;
        int minutes=input.minutes==null?number(task.get("budget_minutes")):todoMinutes(input.minutes);
        long now=System.currentTimeMillis();
        Object completed=input.completed==null?task.get("self_done_ms"):input.completed?Long.valueOf(now):null;
        String title=input.title==null?(String)task.get("title"):todoTitle(input.title);
        if(reschedule) {
            if(task.get("plan_id")!=null) {
                int slots=jdbc.queryForObject("SELECT COUNT(*) FROM learning_task_slot WHERE task_id=?",Integer.class,id);
                if(slots!=1 || newDue==null) throw conflict("请在待办中选择要调整的训练时段");
                if(!newDue.equals(oldDue)) schedules.requireFreeDay(uid,newDue);
            }
            jdbc.update("DELETE FROM learning_task_slot WHERE task_id=? AND uid=?",id,uid);
            if(newDue!=null) saveSlot(uid,id,newDue,minutes);
        } else if(input.minutes!=null) jdbc.update("UPDATE learning_task_slot SET minutes=? WHERE task_id=? AND uid=?",minutes,id,uid);
        jdbc.update("UPDATE learning_account_task SET title=?,current_due=?,budget_minutes=?,self_done_ms=?,revision=revision+1 WHERE id=? AND uid=?",
                title,newDue,minutes,completed,id,uid);
        event(id,"TODO_UPDATED",oldDue,newDue,now);
        return fields("id",id,"revision",number(task.get("revision"))+1);
    }

    private void saveSlot(String uid,String task,String day,int minutes) {
        jdbc.update("INSERT INTO learning_task_slot(task_id,uid,slot_date,minutes) VALUES(?,?,?,?)",task,uid,day,minutes);
    }

    private void event(String task,String kind,String oldDue,String newDue,long now) {
        jdbc.update("INSERT INTO learning_task_event(task_id,kind,old_due,new_due,occurred_ms,observed_ms) VALUES(?,?,?,?,?,?)",
                task,kind,oldDue,newDue,now,now);
    }

    static String todoTitle(String value) {
        if(value==null || value.trim().isEmpty() || value.length()>240 || value.indexOf('\0')>=0) throw badTodo();
        return value.trim();
    }

    static String todoDate(String value) {
        return value==null || value.isEmpty()?null:PlanningCommand.future(value,LocalDate.now(PlanningCommand.ZONE)).toString();
    }

    static int todoMinutes(Integer value) {
        if(value==null) return 0;
        if(value<0 || value>480) throw badTodo();
        return value;
    }

    private static ObjectiveException badTodo() { return new ObjectiveException(400,"请检查待办内容、日期或练习时长"); }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> importTodos(String uid,List<LegacyTodo> items) {
        access.requirePlanning(uid); schedules.lockOwner(uid);
        if(items==null || items.size()>100) throw new ObjectiveException(400,"每次最多导入 100 项待办");
        int count=0;
        for (LegacyTodo item:items) {
            if(item==null || item.id==null || item.id.length()>200 || item.id.trim().isEmpty() || item.title==null
                    || item.title.trim().isEmpty() || item.title.length()>240) throw new ObjectiveException(400,"旧待办格式无效");
            String key=hash(item.id);
            if(jdbc.queryForObject("SELECT COUNT(*) FROM learning_account_task WHERE uid=? AND import_key=?",Integer.class,uid,key)>0) continue;
            TodoChange todo=new TodoChange();
            todo.title=item.title;
            todo.completed=item.completed;
            insertTodo(uid,todo,key);
            count++;
        }
        access.requirePlanning(uid);
        return fields("imported",count);
    }
    public static class LegacyTodo { public String id,title; public boolean completed; }
}
