package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.List;
import java.util.Map;

import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

/** An editable proposal for the current conversation. Account tasks are written separately. */
@Component
public class AiChatPlans {
    private static final long TTL_MS=30*60*1000L;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlanningData data;

    private Map<String,Object> owned(String uid,String id,boolean locked) {
        if (id==null) throw new ObjectiveException(422,"当前没有可执行的学习方案，请先生成一份。");
        if (!id.matches("[0-9a-f]{32}")) throw new ObjectiveException(400,"学习方案标识无效。");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM ai_chat_plan WHERE id=? AND uid=?"+(locked?" FOR UPDATE":""),id,uid);
        if (rows.isEmpty() || millis(rows.get(0).get("expires_ms"))<=System.currentTimeMillis())
            throw new ObjectiveException(404,"学习方案已过期或不可用，请重新规划。");
        return rows.get(0);
    }

    Map<String,Object> version(String uid,String scope,String id,Integer revision,boolean locked) {
        Map<String,Object> row=owned(uid,id,locked);
        if (!scope.equals(row.get("scope_hash"))) throw conflict("对话或发送范围已变化，请重新规划。");
        if (revision==null || number(row.get("revision"))!=revision) throw conflict("学习方案已更新，请查看当前版本后再执行。");
        return row;
    }

    List<Map<String,Object>> slots(Map<String,Object> row) {
        return rows(data.decode(row.get("plan_json")),"slots");
    }

    List<Map<String,Object>> editable(String uid,String scope,String id,Integer revision,boolean locked) {
        Map<String,Object> row=version(uid,scope,id,revision,locked);
        if (flag(row.get("confirmed"))) throw conflict("这份学习方案已保存，请重新规划或直接调整待办。");
        return slots(row);
    }

    Map<String,Object> save(String uid,String scope,String id,Integer revision,List<Map<String,Object>> slots) {
        long expiry=System.currentTimeMillis()+TTL_MS;
        String snapshot=data.encode(fields("slots",slots));
        if (id==null) {
            id=id();
            jdbc.update("INSERT INTO ai_chat_plan(id,uid,scope_hash,revision,plan_json,expires_ms) VALUES(?,?,?,1,?,?)",id,uid,scope,snapshot,expiry);
            return fields("id",id,"revision",1);
        }
        editable(uid,scope,id,revision,true);
        jdbc.update("UPDATE ai_chat_plan SET revision=revision+1,plan_json=?,expires_ms=? WHERE id=? AND uid=?",snapshot,expiry,id,uid);
        return fields("id",id,"revision",revision+1);
    }

    Map<String,Object> view(String uid,String id) {
        Map<String,Object> row=owned(uid,id,false);
        return fields("id",id,"revision",row.get("revision"),"expiresAt",row.get("expires_ms"),
                "confirmed",flag(row.get("confirmed")),"slots",slots(row));
    }

    void markConfirmed(String uid,String id) {
        jdbc.update("UPDATE ai_chat_plan SET confirmed=TRUE,expires_ms=? WHERE id=? AND uid=?",System.currentTimeMillis()+TTL_MS,id,uid);
    }

    static boolean flag(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number && number(value)!=0;
    }

    @Scheduled(fixedDelay=120000)
    public void expire() { jdbc.update("DELETE FROM ai_chat_plan WHERE expires_ms<=? LIMIT 1000",System.currentTimeMillis()); }
}
