package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.List;
import java.util.Map;

@Component
public class AiDiagramResults {
    private static final long TTL_MS = 30 * 60 * 1000L;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlanningData data;

    void save(String uid, String runId, String diagram) {
        jdbc.update("INSERT INTO ai_diagram_result(run_id,uid,diagram_json,expires_ms) VALUES(?,?,?,?)",
                runId, uid, diagram, System.currentTimeMillis() + TTL_MS);
    }

    Map<String, Object> get(String uid, String runId) {
        List<String> result = jdbc.queryForList("SELECT diagram_json FROM ai_diagram_result WHERE run_id=? AND uid=? AND expires_ms>?",
                String.class, runId, uid, System.currentTimeMillis());
        if (result.isEmpty()) throw new ObjectiveException(404, "这次绘图结果已过期，请重新提交。");
        return data.decode(result.get(0));
    }

    @Scheduled(fixedDelay = 120000)
    public void expire() {
        jdbc.update("DELETE FROM ai_diagram_result WHERE expires_ms<=? LIMIT 1000", System.currentTimeMillis());
    }
}
