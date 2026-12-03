package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.utils.ShiroUtils;

import java.util.*;

@Component
public class AiProblemHelpStore {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private AiProblemContextManager contexts;
    @Autowired private AiTutoringTopics topics;

    static final class Published {
        final long revision;
        final AiDTO.ProblemHelp material;

        Published(long revision, AiDTO.ProblemHelp material) {
            this.revision = revision;
            this.material = material;
        }
    }

    Published load(AiProblemContextManager.Context context) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT revision,material_json FROM ai_problem_help WHERE pid=? AND statement_hash=? AND published=1",
                context.problemId, context.fingerprint);
        if (rows.isEmpty()) return null;
        Map<String, Object> row = rows.get(0);
        try {
            AiDTO.ProblemHelp material = json.readValue((String) row.get("material_json"), AiDTO.ProblemHelp.class);
            validate(material);
            return new Published(((Number) row.get("revision")).longValue(), material);
        } catch (JsonProcessingException | ObjectiveException e) {
            throw new ObjectiveException(503, "本题助教资料暂不可用");
        }
    }

    void verify(AiProblemContextManager.Context context, Published material) {
        if (material == null) return;
        List<Long> revisions = jdbc.queryForList(
                "SELECT revision FROM ai_problem_help WHERE pid=? AND statement_hash=? AND published=1",
                Long.class, context.problemId, context.fingerprint);
        if (revisions.isEmpty() || revisions.get(0) != material.revision)
            throw new ObjectiveException(409, "本题助教资料已更新，请重新提问");
    }

    public Map<String, Object> preview(String problemId) {
        return current(problemId).view();
    }

    public Map<String, Object> publish(AiDTO.ProblemHelpPublication request) {
        AiProblemContextManager.Context context = confirmed(request);
        AiDTO.ProblemHelp material = request.getMaterial();
        validate(material);
        try {
            jdbc.update("INSERT INTO ai_problem_help(pid,statement_hash,revision,published,material_json) VALUES(?,?,1,1,?)"
                            + " ON DUPLICATE KEY UPDATE revision=revision+1,published=1,material_json=VALUES(material_json)",
                    context.problemId, context.fingerprint, json.writeValueAsString(material));
        } catch (JsonProcessingException e) {
            throw new ObjectiveException(400, "题目辅导资料格式无效");
        }
        return Collections.singletonMap("problemFingerprint", context.fingerprint);
    }

    public Map<String, Object> withdraw(String problemId, String fingerprint) {
        AiProblemContextManager.Context context = current(problemId);
        if (!validFingerprint(fingerprint)) throw new ObjectiveException(400, "题面版本无效");
        jdbc.update("UPDATE ai_problem_help SET revision=revision+1,published=0 WHERE pid=? AND statement_hash=? AND published=1",
                context.problemId, fingerprint);
        return Collections.singletonMap("problemFingerprint", fingerprint);
    }

    private AiProblemContextManager.Context confirmed(AiDTO.ProblemHelpPublication request) {
        if (request == null || !validFingerprint(request.getProblemFingerprint()))
            throw new ObjectiveException(400, "请先核对要发布资料的题面版本");
        AiProblemContextManager.Context context = current(request.getProblemId());
        if (!context.fingerprint.equals(request.getProblemFingerprint()))
            throw new ObjectiveException(409, "题面已变化，请重新核对资料");
        return context;
    }

    private AiProblemContextManager.Context current(String problemId) {
        if (ShiroUtils.getProfile() == null) throw new ObjectiveException(401, "请先登录");
        AiDTO.ProblemReference reference = new AiDTO.ProblemReference();
        reference.setKind("PROGRAMMING");
        reference.setProblemId(problemId);
        return contexts.teaching(ShiroUtils.getProfile().getUid(), reference);
    }

    private boolean validFingerprint(String fingerprint) {
        return fingerprint != null && fingerprint.matches("[a-f0-9]{64}");
    }

    private void validate(AiDTO.ProblemHelp material) {
        if (material == null || !bounded(material.getSummary(), 1600)
                || !size(material.getHints(), 1, 4) || !size(material.getApproaches(), 1, 6))
            throw new ObjectiveException(400, "请填写题意摘要、1 至 4 条提示和 1 至 6 种解法");
        for (String hint : material.getHints()) {
            if (!bounded(hint, 600)) throw new ObjectiveException(400, "每条提示最多 600 字符");
        }
        for (AiDTO.Approach approach : material.getApproaches()) {
            if (approach == null || !bounded(approach.getName(), 80) || !bounded(approach.getExplanation(), 1200)
                    || !size(approach.getTopics(), 1, 8) || approach.getTopics().stream().anyMatch(code -> topics.get(code) == null))
                throw new ObjectiveException(400, "解法需包含名称、简要讲解及有效的知识点编号");
        }
    }

    private boolean bounded(String text, int max) {
        return text != null && !text.trim().isEmpty() && text.length() <= max && text.indexOf('\0') < 0;
    }

    private boolean size(List<?> list, int min, int max) {
        return list != null && list.size() >= min && list.size() <= max;
    }
}
