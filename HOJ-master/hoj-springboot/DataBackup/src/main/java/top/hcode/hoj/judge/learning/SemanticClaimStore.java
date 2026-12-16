package top.hcode.hoj.judge.learning;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语义层正式卡点表（learning_claim / learning_claim_evidence）的读写。
 *
 * 与 learning_claim_v0 的边界：
 *   v0 是 U5 阶段的实验表，单证据、无版本、无适用范围；
 *   本类把 v0 抽出的卡点升级为正式卡点（双时间轴、实体版本、多证据累积、证据翻转检测）。
 *   本类不修改 v0，也不改判题主链路——升级由调用方显式触发。
 *
 * uid 类型差异：
 *   v0 用 VARCHAR(32)（Java 侧 uid 是 String），正式表按 schema.sql 用 BIGINT UNSIGNED。
 *   跨表查询必须显式 CAST，否则 MySQL 会把两侧都转成浮点比较，索引失效。
 *   本类统一用 uidOf() 转换，拒绝非法输入。
 */
@Service
public class SemanticClaimStore {
    private static final Logger LOG = LoggerFactory.getLogger(SemanticClaimStore.class);

    /** 卡点状态，与 schema.sql 注释一致 */
    static final int PENDING = 10;
    static final int REPRODUCED = 20;
    static final int REVERIFIED = 30;
    static final int NEEDS_REVIEW = 40;
    static final int DISPUTED = 50;
    static final int RESOLVED = 60;
    static final int NEEDS_GROUPING = 70;

    /** 证据种类 */
    static final int EVIDENCE_SUBMIT = 1;
    static final int EVIDENCE_DIAG = 2;
    static final int EVIDENCE_ACTION = 3;
    static final int EVIDENCE_DISPLAY = 4;

    /** 证据方向 */
    static final int SUPPORTS = 1;
    static final int REFUTES = 2;

    /** 适用范围：单题 */
    static final int SCOPE_PROBLEM = 2;

    private final JdbcTemplate jdbc;

    public SemanticClaimStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 把某次提交在 v0 中抽出的卡点升级为正式卡点，并把提交本身、诊断重跑分别挂成一条证据。
     * 幂等：同一 (uid, claim_type, title, 范围) 的未解决卡点会被复用，不会重复建。
     */
    @Transactional
    public Map<String, Object> upgradeFromV0(String uid, long submitId) {
        long owner = uidOf(jdbc, uid);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id,pid,claim_type,signal_no,signal_name,err_file,err_line,case_seq,evidence_state "
                        + "FROM learning_claim_v0 WHERE uid=? AND submit_id=? ORDER BY id", uid, submitId);
        if (rows.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("upgraded", 0);
            empty.put("claims", new ArrayList<>());
            empty.put("note", "该提交没有可升级的卡点记录");
            return empty;
        }

        List<Map<String, Object>> upgraded = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object pidValue = row.get("pid");
            if (!(pidValue instanceof Number)) {
                continue;
            }
            long pid = ((Number) pidValue).longValue();
            int claimType = row.get("claim_type") == null ? 1 : ((Number) row.get("claim_type")).intValue();
            String title = titleOf(row);
            String scopeNote = scopeNoteOf(row);

            long claimId = upsert(owner, claimType, title, SCOPE_PROBLEM, pid, scopeNote);

            // 该卡点的原证据：本次提交的裁决
            attach(claimId, EVIDENCE_SUBMIT, String.valueOf(submitId), null, SUPPORTS, scopeNote);

            // 若已有诊断重跑记录，作为第二条证据挂上；证据翻转检测依赖它
            List<Map<String, Object>> replay = jdbc.queryForList(
                    "SELECT evidence_state FROM diag_replay WHERE submit_id=?", submitId);
            if (!replay.isEmpty()) {
                attach(claimId, EVIDENCE_DIAG, String.valueOf(submitId), null, SUPPORTS, scopeNote);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("claim_id", claimId);
            item.put("title", title);
            item.put("source_v0_id", row.get("id"));
            upgraded.add(item);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("upgraded", upgraded.size());
        response.put("claims", upgraded);
        return response;
    }

    /**
     * 挂证据。同 (claim_id, evidence_kind, evidence_ref) 视为同一条证据，重复挂载更新方向而不新增。
     * 方向翻转时重算卡点状态，返回 flipped=true 供调用方审计。
     */
    @Transactional
    public Map<String, Object> attachEvidence(String uid, long claimId, int kind, String ref, Long revision,
                                              int supports, String scopeNote) {
        long owner = uidOf(jdbc, uid);
        requireClaim(owner, claimId);
        if (ref == null || ref.trim().isEmpty()) {
            throw new ObjectiveException(400, "证据编号不能为空");
        }
        if (kind < 1 || kind > 4) {
            throw new ObjectiveException(400, "证据种类不合法");
        }
        if (supports != SUPPORTS && supports != REFUTES) {
            throw new ObjectiveException(400, "证据方向只能是支持或反驳");
        }

        boolean flipped = attach(claimId, kind, ref.trim(), revision, supports, scopeNote);
        int status = recount(owner, claimId);
        bumpVersion(claimId);

        Map<String, Object> response = detail(uid, claimId);
        response.put("flipped", flipped);
        response.put("status_after", status);
        response.put("status_name", statusName(status));
        if (flipped) {
            LOG.info("Learning claim {} flipped evidence direction on ref {}", claimId, ref);
        }
        return response;
    }

    @Transactional
    public Map<String, Object> createManual(String uid, String title, Integer scopeKind, Long scopeRef,
                                            String scopeNote, String sourceRef) {
        long owner = uidOf(jdbc, uid);
        String cleanTitle = title == null ? "" : title.trim();
        if (cleanTitle.isEmpty()) {
            throw new ObjectiveException(400, "请填写学习卡点内容");
        }
        cleanTitle = truncate(cleanTitle, 200);
        int kind = (scopeKind != null && scopeKind >= 1 && scopeKind <= 3) ? scopeKind : 1;
        String cleanNote = scopeNote == null || scopeNote.trim().isEmpty() ? null : truncate(scopeNote.trim(), 200);
        String ref = sourceRef != null && !sourceRef.trim().isEmpty()
                ? truncate(sourceRef.trim(), 64)
                : "manual:" + System.currentTimeMillis();

        long claimId = upsert(owner, 1, cleanTitle, kind, scopeRef, cleanNote);
        attach(claimId, EVIDENCE_ACTION, ref, null, SUPPORTS, cleanNote);
        bumpVersion(claimId);
        return detail(uid, claimId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> recentActiveSummary(String uid, int limit) {
        if (uid == null || uid.trim().isEmpty() || limit <= 0) {
            return new ArrayList<>();
        }
        int size = Math.min(limit, 20);
        try {
            long owner = uidOf(jdbc, uid);
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT c.id,c.title,c.scope_kind,c.scope_ref,c.status,"
                            + "(SELECT e.scope_note FROM learning_claim_evidence e "
                            + "WHERE e.claim_id=c.id AND e.scope_note IS NOT NULL AND e.scope_note<>'' "
                            + "ORDER BY e.recorded_at DESC LIMIT 1) AS scope_note "
                            + "FROM learning_claim c WHERE c.uid=? AND c.status<? "
                            + "ORDER BY c.event_at DESC, c.id DESC LIMIT ?",
                    owner, RESOLVED, size);
            List<Map<String, Object>> decorated = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                decorated.add(decorate(row));
            }
            return decorated;
        } catch (Exception e) {
            LOG.debug("Skipping learning claim summary for uid {}: {}", uid, e.getMessage());
            return new ArrayList<>();
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String uid, Integer status, int limit) {
        long owner = uidOf(jdbc, uid);
        int size = limit <= 0 ? 20 : Math.min(limit, 100);

        StringBuilder sql = new StringBuilder(
                "SELECT c.id,c.claim_type,c.title,c.scope_kind,c.scope_ref,c.status,"
                        + "c.diagnostic_coverage,c.next_review_at,c.version,c.event_at,c.recorded_at "
                        + "FROM learning_claim c WHERE c.uid=?");
        List<Object> args = new ArrayList<>();
        args.add(owner);
        if (status != null) {
            sql.append(" AND c.status=?");
            args.add(status);
        }
        sql.append(" ORDER BY c.event_at DESC, c.id DESC LIMIT ?");
        args.add(size);

        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> decorated = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            decorated.add(decorate(row));
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("total", decorated.size());
        response.put("claims", decorated);
        return response;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(String uid, long claimId) {
        long owner = uidOf(jdbc, uid);
        Map<String, Object> claim = requireClaim(owner, claimId);

        List<Map<String, Object>> evidence = jdbc.queryForList(
                "SELECT evidence_kind,evidence_ref,verdict_revision,supports,scope_note "
                        + "FROM learning_claim_evidence WHERE claim_id=? "
                        + "ORDER BY evidence_kind, evidence_ref", claimId);

        int supported = 0;
        int refuted = 0;
        for (Map<String, Object> item : evidence) {
            Integer direction = number(item, "supports");
            if (direction != null && direction == SUPPORTS) {
                supported++;
            } else if (direction != null && direction == REFUTES) {
                refuted++;
            }
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("claim", decorate(claim));
        response.put("evidence", evidence);
        response.put("evidence_count", evidence.size());
        response.put("supported", supported);
        response.put("refuted", refuted);
        response.put("groups", jdbc.queryForList(
                "SELECT group_id FROM learning_claim_group_member WHERE claim_id=?", claimId));
        return response;
    }

    /**
     * 转已解决。D19：至少一条支持证据，且不存在未处理的反驳证据。
     * 已解决的卡点不因后续新证据自动回退，回退必须走人工复核。
     */
    @Transactional
    public Map<String, Object> resolve(String uid, long claimId) {
        long owner = uidOf(jdbc, uid);
        Map<String, Object> claim = requireClaim(owner, claimId);
        Integer current = number(claim, "status");

        if (current != null && current == RESOLVED) {
            Map<String, Object> response = detail(uid, claimId);
            response.put("changed", false);
            response.put("note", "该卡点已是已解决状态");
            return response;
        }

        Map<String, Object> counts = jdbc.queryForMap(
                "SELECT COALESCE(SUM(supports=1),0) AS supported, "
                        + "COALESCE(SUM(supports=2),0) AS refuted "
                        + "FROM learning_claim_evidence WHERE claim_id=?", claimId);
        int supported = ((Number) counts.get("supported")).intValue();
        int refuted = ((Number) counts.get("refuted")).intValue();

        if (supported == 0) {
            throw new ObjectiveException(409, "证据不满足关闭条件：至少需要一条支持证据");
        }
        if (refuted > 0) {
            throw new ObjectiveException(409, "证据不满足关闭条件：存在未处理的反驳证据，需先复核");
        }

        jdbc.update("UPDATE learning_claim SET status=?,version=version+1,updated_at=NOW() "
                + "WHERE id=? AND uid=?", RESOLVED, claimId, owner);

        Map<String, Object> response = detail(uid, claimId);
        response.put("changed", true);
        return response;
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    /**
     * 幂等建卡：同 (uid, claim_type, title, 范围) 且未解决的卡点直接复用。
     * 并发下依赖 INSERT ... WHERE NOT EXISTS 保证不重复插入；取回过期 id 时以最早一条为准。
     */
    private long upsert(long owner, int claimType, String title, int scopeKind, Long scopeRef, String scopeNote) {
        jdbc.update("INSERT INTO learning_claim "
                        + "(uid,claim_type,title,scope_kind,scope_ref,diagnostic_coverage,status,version,"
                        + "event_at,recorded_at,updated_at) "
                        + "SELECT ?,?,?,?,?,NULL,?,1,NOW(),NOW(),NOW() FROM DUAL WHERE NOT EXISTS "
                        + "(SELECT 1 FROM learning_claim WHERE uid=? AND claim_type=? AND title=? "
                        + "AND scope_kind=? AND scope_ref<=>? AND status<?)",
                owner, claimType, title, scopeKind, scopeRef, PENDING,
                owner, claimType, title, scopeKind, scopeRef, RESOLVED);

        List<Long> ids = jdbc.queryForList(
                "SELECT id FROM learning_claim WHERE uid=? AND claim_type=? AND title=? "
                        + "AND scope_kind=? AND scope_ref<=>? AND status<? ORDER BY id",
                Long.class, owner, claimType, title, scopeKind, scopeRef, RESOLVED);
        if (ids.isEmpty()) {
            throw new ObjectiveException(409, "卡点写入后未能取回，请重试");
        }
        if (ids.size() > 1) {
            LOG.warn("Duplicate live claims for uid {} title {}: {}", owner, title, ids);
        }
        return ids.get(0);
    }

    /**
     * 写一条证据，返回方向是否发生变化。
     * verdict_revision 现阶段可能为 null，MySQL 驱动按 NULL 写入。
     */
    private boolean attach(long claimId, int kind, String ref, Long revision, int supports, String scopeNote) {
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT supports,verdict_revision FROM learning_claim_evidence "
                        + "WHERE claim_id=? AND evidence_kind=? AND evidence_ref=?", claimId, kind, ref);

        boolean flipped = false;
        if (!existing.isEmpty()) {
            Integer previous = number(existing.get(0), "supports");
            flipped = previous != null && previous != supports;
        }

        jdbc.update("INSERT INTO learning_claim_evidence "
                        + "(claim_id,evidence_kind,evidence_ref,verdict_revision,supports,scope_note,recorded_at) "
                        + "VALUES (?,?,?,?,?,?,NOW()) "
                        + "ON DUPLICATE KEY UPDATE verdict_revision=VALUES(verdict_revision),"
                        + "supports=VALUES(supports),scope_note=VALUES(scope_note)",
                claimId, kind, ref, revision, supports, truncate(scopeNote, 200));
        return flipped;
    }

    /**
     * 按证据分布重算状态：只剩反驳证据则转「证据冲突」，反驳清空则回到「待验证」。
     * 已解决状态不在此处回退。
     */
    private int recount(long owner, long claimId) {
        Map<String, Object> counts = jdbc.queryForMap(
                "SELECT COALESCE(SUM(supports=1),0) AS supported, "
                        + "COALESCE(SUM(supports=2),0) AS refuted "
                        + "FROM learning_claim_evidence WHERE claim_id=?", claimId);
        int supported = ((Number) counts.get("supported")).intValue();
        int refuted = ((Number) counts.get("refuted")).intValue();

        Map<String, Object> claim = requireClaim(owner, claimId);
        Integer currentValue = number(claim, "status");
        int current = currentValue == null ? PENDING : currentValue;

        if (current == RESOLVED) {
            return RESOLVED;
        }

        int next = current;
        if (supported == 0 && refuted > 0) {
            next = DISPUTED;
        } else if (current == DISPUTED && refuted == 0) {
            next = PENDING;
        }

        if (next != current) {
            jdbc.update("UPDATE learning_claim SET status=?,updated_at=NOW() WHERE id=? AND uid=?",
                    next, claimId, owner);
        }
        return next;
    }

    private void bumpVersion(long claimId) {
        jdbc.update("UPDATE learning_claim SET version=version+1,updated_at=NOW() WHERE id=?", claimId);
    }

    private Map<String, Object> requireClaim(long owner, long claimId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM learning_claim WHERE id=? AND uid=?", claimId, owner);
        if (rows.size() != 1) {
            throw new ObjectiveException(404, "找不到这条学习卡点");
        }
        return rows.get(0);
    }

    private Map<String, Object> decorate(Map<String, Object> row) {
        Map<String, Object> item = new LinkedHashMap<>(row);
        Integer status = number(row, "status");
        item.put("status_name", status == null ? "未知" : statusName(status));
        return item;
    }

    static String statusName(int status) {
        switch (status) {
            case PENDING:
                return "待验证";
            case REPRODUCED:
                return "已复现";
            case REVERIFIED:
                return "已复验通过";
            case NEEDS_REVIEW:
                return "待复核";
            case DISPUTED:
                return "证据冲突·待复验";
            case RESOLVED:
                return "已解决";
            case NEEDS_GROUPING:
                return "待归类";
            default:
                return "未知";
        }
    }

    /**
     * v0 记录转标题。不推断语义，只用已抽取到的结构化字段拼装，
     * 避免把「期望 5 实际 1」这类差异自动解释成具体错因（D3 红线）。
     */
    private static String titleOf(Map<String, Object> row) {
        StringBuilder sb = new StringBuilder();
        Object name = row.get("signal_name");
        Object no = row.get("signal_no");
        if (name != null && !String.valueOf(name).trim().isEmpty()) {
            sb.append(String.valueOf(name).trim());
        } else if (no != null) {
            sb.append("信号 ").append(no);
        } else {
            sb.append("类型 ").append(row.get("claim_type"));
        }
        Object line = row.get("err_line");
        if (line != null) {
            sb.append("（第 ").append(line).append(" 行）");
        }
        return truncate(sb.toString(), 200);
    }

    private static String scopeNoteOf(Map<String, Object> row) {
        StringBuilder sb = new StringBuilder();
        Object file = row.get("err_file");
        Object line = row.get("err_line");
        Object seq = row.get("case_seq");
        if (file != null && !String.valueOf(file).trim().isEmpty()) {
            sb.append(String.valueOf(file).trim());
        }
        if (line != null) {
            if (sb.length() > 0) {
                sb.append(':');
            }
            sb.append(line);
        }
        if (seq != null) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append("测试点 ").append(seq);
        }
        return sb.length() == 0 ? null : truncate(sb.toString(), 200);
    }

    static Integer number(Map<String, Object> row, String field) {
        Object value = row.get(field);
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 把登录身份映射成正式表使用的数字账号键。
     *
     * HOJ 的登录身份是 user_info.uuid（32 位字符串），正式表的 uid 用的是
     * user_record.id（数字）。v0 实验表存的是字符串 uid，所以两边都不能直接 CAST。
     * 这里沿用 StudyResumeStore 的同一套口径：只接受在 user_record 中一一对应、
     * 且建号时间已到的账号；出现一对多就拒绝，宁可看不到，也不张冠李戴。
     */
    static long uidOf(JdbcTemplate jdbc, String uid) {
        if (uid == null || uid.trim().isEmpty()) {
            throw new ObjectiveException(401, "未登录");
        }
        List<Long> ids = jdbc.queryForList(
                "SELECT a.id FROM user_record a WHERE a.uid=? AND a.id>0 AND a.gmt_create<=NOW() "
                        + "AND NOT EXISTS (SELECT 1 FROM user_record d WHERE d.uid=a.uid AND d.id<>a.id) "
                        + "AND NOT EXISTS (SELECT 1 FROM user_record d WHERE d.id=a.id AND d.uid<>a.uid)",
                Long.class, uid.trim());
        if (ids.isEmpty()) {
            throw new ObjectiveException(403, "当前账号没有可用的学习记忆账本");
        }
        return ids.get(0);
    }
}
