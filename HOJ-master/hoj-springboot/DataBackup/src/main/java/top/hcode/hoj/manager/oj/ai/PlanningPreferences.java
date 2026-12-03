package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.time.LocalDate;
import java.util.*;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@Service
public class PlanningPreferences {
    @Autowired private JdbcTemplate jdbc;
    public static class Input { public Integer minutes; public List<Integer> weekdays; public String version; }

    public Map<String,Object> view(String uid) {
        List<Map<String,Object>> result=jdbc.queryForList("SELECT arm,minutes,weekday_mask,preference_id FROM learning_preference_trial WHERE uid=? AND expires_ms>?",uid,System.currentTimeMillis());
        if(result.isEmpty()) return null;
        Map<String,Object> row=result.get(0);
        if(!"MEMORY".equals(row.get("arm"))) return fields("arm","CONTROL");
        List<Integer> weekdays=new ArrayList<>();
        if(row.get("weekday_mask")!=null) for(int i=1;i<=7;i++) if((number(row.get("weekday_mask")) & (1<<(i-1)))!=0) weekdays.add(i);
        return fields("arm","MEMORY","minutes",row.get("minutes"),"weekdays",weekdays,"version",row.get("preference_id"));
    }

    @org.springframework.transaction.annotation.Transactional
    public Map<String,Object> save(String uid,Input in) {
        if(in==null || in.minutes==null || in.minutes<1 || in.minutes>480 || in.weekdays==null || in.weekdays.isEmpty() || in.weekdays.size()>7)
            throw new ObjectiveException(400,"请填写每次训练分钟数并选择可训练的星期");
        int mask=0;
        jdbc.queryForList("SELECT uuid FROM user_info WHERE uuid=? FOR UPDATE",uid);
        for(Integer day:in.weekdays) {
            if(day==null || day<1 || day>7 || (mask & 1<<(day-1))!=0) throw new ObjectiveException(400,"可训练星期无效");
            mask|=1<<(day-1);
        }
        int changed=jdbc.update("UPDATE learning_preference_trial SET minutes=?,weekday_mask=?,preference_id=? WHERE uid=? AND arm='MEMORY' AND expires_ms>? AND preference_id <=> ?",
                in.minutes,mask,id(),uid,System.currentTimeMillis(),in.version);
        if(changed!=1) throw conflict("偏好试验未开放或偏好已变化，请刷新");
        return view(uid);
    }
    @org.springframework.transaction.annotation.Transactional
    public void forget(String uid) {
        jdbc.queryForList("SELECT uuid FROM user_info WHERE uuid=? FOR UPDATE",uid);
        jdbc.update("UPDATE learning_preference_trial SET minutes=NULL,weekday_mask=NULL,preference_id=NULL WHERE uid=?",uid);
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000)
    public void expire() { jdbc.update("DELETE FROM learning_preference_trial WHERE expires_ms<? LIMIT 500",System.currentTimeMillis()); }

    public Map<String,Object> verify(String uid,String version) {
        Map<String,Object> saved=view(uid);
        if(version==null || saved==null || !version.equals(saved.get("version"))) throw conflict("已保存偏好已变化，请重新选择");
        return saved;
    }
    public JsonNode fill(JsonNode args,Map<String,Object> saved,LocalDate start) {
        if(saved==null || args==null || !args.isObject() || !"CREATE".equals(args.path("operation").asText())) return args;
        ObjectNode output=((ObjectNode)args).deepCopy();
        if(!output.has("minutes")) output.put("minutes",number(saved.get("minutes")));
        if(!output.has("dates")) {
            com.fasterxml.jackson.databind.node.ArrayNode dates=output.putArray("dates");
            List<?> weekdays=(List<?>)saved.get("weekdays");
            for(int i=0;i<7;i++) { LocalDate day=start.plusDays(i);if(weekdays.contains(day.getDayOfWeek().getValue())) dates.add(day.toString()); }
        }
        return output;
    }
}
