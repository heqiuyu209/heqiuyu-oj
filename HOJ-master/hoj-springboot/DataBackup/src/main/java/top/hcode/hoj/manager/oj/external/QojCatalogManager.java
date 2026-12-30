package top.hcode.hoj.manager.oj.external;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.manager.admin.training.AdminTrainingManager;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO.Content;
import top.hcode.hoj.pojo.dto.TrainingDTO;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingCategory;
import top.hcode.hoj.pojo.entity.training.TrainingProblem;
import top.hcode.hoj.utils.ShiroUtils;
import top.hcode.hoj.utils.TrainingPlatform;

import java.sql.Timestamp;
import java.util.*;

/** Manages manually registered and browser-captured QOJ (qoj.ac) problems and trainings. */
@Component
public class QojCatalogManager {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    @Autowired(required = false) private AdminTrainingManager trainings;
    @Autowired(required = false) private TrainingProblemEntityService trainingProblems;

    public QojCatalogManager(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, ObjectMapper json) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.json = json;
    }

    public Map<String, Object> status() {
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM remote_qoj_problem WHERE available=1", Long.class);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", "IDLE");
        status.put("total", total);
        status.put("added", 0);
        status.put("changed", 0);
        status.put("removed", 0);
        status.put("lastSuccessAt", null);
        status.put("lastError", null);
        return status;
    }

    public Map<String, Object> list(int page, String keyword) {
        return list(page, keyword, null);
    }

    public Map<String, Object> list(int page, String keyword, Boolean importedOnly) {
        if (page < 1 || page > 10000 || (keyword != null && keyword.length() > 100)) {
            throw new ObjectiveException(400, "目录筛选条件无效");
        }
        String where = " WHERE q.available=1";
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            String k = "%" + keyword.trim() + "%";
            where += " AND (q.title LIKE ? OR q.problem_key LIKE ? OR CAST(q.qoj_problem_id AS CHAR) LIKE ?)";
            args.add(k);
            args.add(k);
            args.add(k);
        }
        if (importedOnly != null) {
            where += importedOnly ? " AND EXISTS" : " AND NOT EXISTS";
            where += " (SELECT 1 FROM problem lp WHERE lp.problem_id = CASE WHEN q.contest_id IS NULL THEN CONCAT('QOJ-', q.qoj_problem_id) ELSE CONCAT('QOJ-', q.contest_id, '-', q.qoj_problem_id) END)";
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM remote_qoj_problem q" + where, Long.class, args.toArray());
        args.add((page - 1) * 30);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT q.*,i.state AS import_state,i.last_error AS import_error,i.catalog_hash,"
                        + "en.content_hash AS statement_hash,tr.source_hash AS translation_source_hash "
                        + "FROM remote_qoj_problem q "
                        + "LEFT JOIN remote_problem_import i ON i.problem_key=q.problem_key "
                        + "LEFT JOIN remote_statement_current sc ON sc.problem_key=q.problem_key "
                        + "LEFT JOIN remote_statement_version en ON en.id=sc.version_id "
                        + "LEFT JOIN remote_statement_version tr ON tr.id=sc.translation_version_id"
                        + where + " ORDER BY q.qoj_problem_id DESC LIMIT 30 OFFSET ?",
                args.toArray());
        List<Map<String, Object>> records = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String key = (String) row.get("problem_key");
            QojStatementClient.ParsedRef ref = QojStatementClient.parseKey(key);
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("problemKey", key);
            view.put("displayId", ref.displayId);
            view.put("title", row.get("title"));
            view.put("rating", null);
            try {
                view.put("tags", json.readTree((String) row.get("tags_json")));
            } catch (Exception e) {
                view.put("tags", Collections.emptyList());
            }
            view.put("revision", row.get("revision"));
            view.put("changedAt", row.get("changed_at"));
            view.put("sourceUrl", ref.sourceUrl);
            List<Map<String, Object>> local = jdbc.queryForList(
                    "SELECT id,auth,is_remote,is_group,gid FROM problem WHERE problem_id=?", ref.displayId);
            boolean conflict = !local.isEmpty()
                    && (!ExternalAccountManager.flag(local.get(0).get("is_remote"))
                    || ExternalAccountManager.flag(local.get(0).get("is_group"))
                    || local.get(0).get("gid") != null);
            view.put("localId", local.isEmpty() ? null : local.get(0).get("id"));
            view.put("localAuth", local.isEmpty() ? null : local.get(0).get("auth"));
            view.put("importState", conflict ? "CONFLICT" : row.get("import_state"));
            view.put("importError", row.get("import_error"));
            view.put("hasTranslation", row.get("translation_source_hash") != null
                    && Objects.equals(row.get("translation_source_hash"), row.get("statement_hash")));
            view.put("translationStale", row.get("translation_source_hash") != null
                    && !Objects.equals(row.get("translation_source_hash"), row.get("statement_hash")));
            view.put("metadataChanged", row.get("catalog_hash") != null
                    && !Objects.equals(row.get("catalog_hash"), row.get("content_hash")));
            records.add(view);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", records);
        result.put("total", total);
        result.put("status", status());
        return result;
    }

    public Map<String, Object> register(String input, String title, List<String> tags) {
        QojStatementClient.ParsedRef ref = QojStatementClient.parseKeyFromInput(input);
        String resolvedTitle = (title == null || title.trim().isEmpty()) ? ref.displayId : title.trim();
        if (resolvedTitle.length() > 255) {
            resolvedTitle = resolvedTitle.substring(0, 255);
        }
        List<String> cleanTags = new ArrayList<>();
        if (tags != null) {
            for (String tag : tags) {
                if (tag != null && !tag.trim().isEmpty() && cleanTags.size() < 20) {
                    String trimmed = tag.trim();
                    cleanTags.add(trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed);
                }
            }
        }
        String tagsJson;
        try {
            tagsJson = json.writeValueAsString(cleanTags);
        } catch (Exception e) {
            tagsJson = "[]";
        }
        String hash = RemoteCatalogManager.hash(resolvedTitle + "|" + tagsJson + "|" + ref.sourceUrl);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update(
                "INSERT INTO remote_qoj_problem(problem_key,qoj_problem_id,contest_id,problem_index,title,tags_json,source_url,content_hash,revision,available,changed_at,created_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,1,1,?,?) "
                        + "ON DUPLICATE KEY UPDATE title=VALUES(title),tags_json=VALUES(tags_json),"
                        + "revision=CASE WHEN content_hash<>VALUES(content_hash) THEN revision+1 ELSE revision END,"
                        + "content_hash=VALUES(content_hash),available=1,changed_at=VALUES(changed_at)",
                ref.problemKey, ref.problemId, ref.contestId, null, resolvedTitle, tagsJson, ref.sourceUrl, hash, now, now);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("problemKey", ref.problemKey);
        view.put("displayId", ref.displayId);
        view.put("title", resolvedTitle);
        view.put("sourceUrl", ref.sourceUrl);
        view.put("tags", cleanTags);
        return view;
    }

    public Map<String, Object> previewHtml(String problemKey, String html) {
        QojStatementClient.ParsedRef ref = QojStatementClient.parseKey(problemKey);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT title FROM remote_qoj_problem WHERE problem_key=? AND available=1", ref.problemKey);
        if (rows.isEmpty()) {
            throw new ObjectiveException(404, "请先登记该 QOJ 题目");
        }
        Content content = QojStatementClient.preview(html, ref.problemKey);
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("content", content);
        preview.put("catalogTitle", rows.get(0).get("title"));
        return preview;
    }

    public Map<String, Object> importTraining(Long contestId, String title, String description, List<String> problemInputs) {
        if (title == null || title.trim().isEmpty()) {
            throw new ObjectiveException(400, "请输入训练名称");
        }
        if (problemInputs == null || problemInputs.isEmpty() || problemInputs.size() > 50) {
            throw new ObjectiveException(400, "请提供 1~50 道 QOJ 题目编号或链接");
        }
        List<QojStatementClient.ParsedRef> refs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : problemInputs) {
            if (raw == null || raw.trim().isEmpty()) {
                continue;
            }
            QojStatementClient.ParsedRef ref = QojStatementClient.parseKeyFromInput(raw);
            if (seen.add(ref.problemKey)) {
                refs.add(ref);
            }
        }
        if (refs.isEmpty()) {
            throw new ObjectiveException(400, "没有有效的 QOJ 题目");
        }
        String author = ShiroUtils.getProfile() == null ? "root" : ShiroUtils.getProfile().getUsername();
        return transactions.execute(status -> {
            List<Long> localIds = new ArrayList<>();
            for (int i = 0; i < refs.size(); i++) {
                QojStatementClient.ParsedRef ref = refs.get(i);
                register(ref.problemKey.startsWith("qoj:contest:") ? ref.displayId : String.valueOf(ref.problemId),
                        ref.displayId, Collections.singletonList("QOJ"));
                List<Map<String, Object>> existing = jdbc.queryForList(
                        "SELECT id,is_remote,is_group,gid FROM problem WHERE problem_id=?", ref.displayId);
                long pid;
                if (!existing.isEmpty()) {
                    pid = ExternalAccountManager.number(existing.get(0).get("id"));
                } else {
                    String descHtml = "<p>本题来源：<a href=\"" + ref.sourceUrl + "\" target=\"_blank\" rel=\"noopener noreferrer\">"
                            + ref.sourceUrl + "</a>。由于 QOJ 开启 Cloudflare 人机验证，可在后台「远程题目 → QOJ」粘贴题面 HTML 或通过 CDUTETC Kit 采集补全原文与译文。</p>";
                    Timestamp now = new Timestamp(System.currentTimeMillis());
                    jdbc.update(
                            "INSERT INTO problem(problem_id,title,author,type,judge_mode,judge_case_mode,auth,is_remote,is_group,open_case_result,is_remove_end_blank,difficulty,time_limit,memory_limit,description,source,gmt_create,gmt_modified) "
                                    + "VALUES(?,?,?,0,'default','default',1,1,0,1,0,1,1000,256,?,?,?,?)",
                            ref.displayId, ref.displayId, author, descHtml,
                            "<a href=\"" + ref.sourceUrl + "\" target=\"_blank\" rel=\"noopener noreferrer\">QOJ</a>",
                            now, now);
                    pid = jdbc.queryForObject("SELECT id FROM problem WHERE problem_id=?", Long.class, ref.displayId);
                }
                localIds.add(pid);
            }

            TrainingCategory category = new TrainingCategory().setName("QOJ 比赛");
            List<Map<String, Object>> catRows = jdbc.queryForList(
                    "SELECT id FROM training_category WHERE name='QOJ 比赛' AND gid IS NULL LIMIT 1");
            if (!catRows.isEmpty()) {
                category.setId(ExternalAccountManager.number(catRows.get(0).get("id")));
            }
            String desc = (description == null || description.trim().isEmpty())
                    ? (contestId != null && contestId > 0
                    ? "来源比赛：https://qoj.ac/contest/" + contestId
                    : "由管理员导入的 QOJ 训练题单")
                    : description.trim();
            Training training = new Training()
                    .setTitle(title.trim())
                    .setDescription(desc)
                    .setAuthor(author)
                    .setAuth("Public")
                    .setStatus(true)
                    .setSourcePlatform(TrainingPlatform.QOJ.name())
                    .setRank(0);
            if (trainings == null || trainingProblems == null) {
                throw new ObjectiveException(500, "训练服务未就绪");
            }
            try {
                trainings.addTraining(new TrainingDTO().setTraining(training).setTrainingCategory(category));
            } catch (StatusFailException e) {
                throw new ObjectiveException(400, e.getMessage());
            }
            Long tid = jdbc.queryForObject(
                    "SELECT id FROM training WHERE title=? AND source_platform='QOJ' ORDER BY id DESC LIMIT 1",
                    Long.class, title.trim());
            List<TrainingProblem> links = new ArrayList<>();
            for (int i = 0; i < localIds.size(); i++) {
                links.add(new TrainingProblem()
                        .setTid(tid)
                        .setPid(localIds.get(i))
                        .setDisplayId(refs.get(i).displayId));
            }
            trainingProblems.saveBatch(links);
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("trainingId", tid);
            res.put("importedCount", localIds.size());
            res.put("problemIds", localIds);
            return res;
        });
    }
}
