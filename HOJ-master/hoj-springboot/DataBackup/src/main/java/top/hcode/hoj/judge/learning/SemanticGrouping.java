package top.hcode.hoj.judge.learning;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 卡点分组与合并提案。
 *
 * D4 约束：合并只建关系，不动原记录。拆开 = 删成员行，卡点本身完全不受影响。
 * 一条卡点只能属于一个分组（learning_claim_group_member.uk_claim 保证）。
 *
 * D4.1：拒绝合并也是要留痕的动作，提案的拒绝必须记下学生的原话备注。
 */
@Service
public class SemanticGrouping {

    private static final int PROPOSAL_PENDING = 0;
    private static final int PROPOSAL_ACCEPTED = 1;
    private static final int PROPOSAL_REJECTED = 2;

    private final JdbcTemplate jdbc;

    public SemanticGrouping(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 直接建组（人工合并）。用于学生已确认「这几条是同一个问题」的场景。
     */
    @Transactional
    public Map<String, Object> createGroup(String uid, List<Long> claimIds) {
        long owner = SemanticClaimStore.uidOf(jdbc, uid);
        List<Long> members = normalize(claimIds);
        requireOwned(owner, members);
        requireUngrouped(members);

        long groupId = insertGroup(owner);
        join(groupId, members);

        Map<String, Object> response = groupDetail(owner, groupId);
        response.put("created", true);
        return response;
    }

    /**
     * 提合并建议。与直接建组的差别：这是待决状态，需要学生确认或拒绝。
     */
    @Transactional
    public Map<String, Object> propose(String uid, List<Long> claimIds, String reason) {
        long owner = SemanticClaimStore.uidOf(jdbc, uid);
        List<Long> members = normalize(claimIds);
        requireOwned(owner, members);
        requireUngrouped(members);

        String json = toJson(members);
        String trimmedReason = SemanticClaimStore.truncate(reason, 500);

        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO learning_claim_merge_proposal (uid,claim_ids,reason,status) "
                            + "VALUES (?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, owner);
            ps.setString(2, json);
            ps.setString(3, trimmedReason);
            ps.setInt(4, PROPOSAL_PENDING);
            return ps;
        }, keys);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("proposal_id", keyOf(keys));
        response.put("claim_ids", members);
        response.put("reason", trimmedReason);
        response.put("status", PROPOSAL_PENDING);
        response.put("status_name", "待决");
        return response;
    }

    /**
     * 审核提案。接受则立即建组；拒绝必须带备注。
     */
    @Transactional
    public Map<String, Object> reviewProposal(String uid, long proposalId, boolean accept, String note) {
        long owner = SemanticClaimStore.uidOf(jdbc, uid);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM learning_claim_merge_proposal WHERE id=? AND uid=?", proposalId, owner);
        if (rows.size() != 1) {
            throw new ObjectiveException(404, "找不到这条合并提案");
        }

        Map<String, Object> proposal = rows.get(0);
        Integer status = SemanticClaimStore.number(proposal, "status");
        if (status == null || status != PROPOSAL_PENDING) {
            throw new ObjectiveException(409, "这条提案已处理过，不能重复审核");
        }

        List<Long> members = parseIds(String.valueOf(proposal.get("claim_ids")));
        if (members.size() < 2) {
            throw new ObjectiveException(409, "提案中的卡点不足两条，无法合并");
        }

        String trimmedNote = SemanticClaimStore.truncate(note, 500);

        if (!accept) {
            jdbc.update("UPDATE learning_claim_merge_proposal SET status=?,note=? "
                    + "WHERE id=? AND uid=?", PROPOSAL_REJECTED, trimmedNote, proposalId, owner);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("proposal_id", proposalId);
            response.put("status", PROPOSAL_REJECTED);
            response.put("status_name", "已拒绝");
            response.put("note", trimmedNote);
            return response;
        }

        requireOwned(owner, members);
        requireUngrouped(members);
        long groupId = insertGroup(owner);
        join(groupId, members);

        jdbc.update("UPDATE learning_claim_merge_proposal SET status=?,note=? "
                + "WHERE id=? AND uid=?", PROPOSAL_ACCEPTED, trimmedNote, proposalId, owner);

        Map<String, Object> response = groupDetail(owner, groupId);
        response.put("proposal_id", proposalId);
        response.put("status", PROPOSAL_ACCEPTED);
        response.put("status_name", "已接受");
        return response;
    }

    /**
     * 拆开一条卡点。只删成员行，组内剩余成员不受影响。
     */
    @Transactional
    public Map<String, Object> remove(String uid, long groupId, long claimId) {
        long owner = SemanticClaimStore.uidOf(jdbc, uid);
        requireGroup(owner, groupId);

        int deleted = jdbc.update(
                "DELETE FROM learning_claim_group_member WHERE group_id=? AND claim_id=?", groupId, claimId);
        if (deleted == 0) {
            throw new ObjectiveException(404, "该卡点不在这个分组里");
        }

        List<Long> rest = jdbc.queryForList(
                "SELECT claim_id FROM learning_claim_group_member WHERE group_id=? ORDER BY claim_id",
                Long.class, groupId);

        Map<String, Object> response = groupDetail(owner, groupId);
        response.put("removed", claimId);
        response.put("rest", rest);
        response.put("note", rest.size() < 2 ? "组内成员不足两条，该分组已无合并意义，可考虑清理" : null);
        return response;
    }

    /**
     * 列出该账号的全部分组及其成员。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> groups(String uid) {
        long owner = SemanticClaimStore.uidOf(jdbc, uid);
        List<Map<String, Object>> groups = jdbc.queryForList(
                "SELECT group_id, created_at FROM learning_claim_group WHERE uid=? ORDER BY group_id DESC", owner);
        for (Map<String, Object> group : groups) {
            Object groupId = group.get("group_id");
            if (groupId instanceof Number) {
                group.put("members", members(((Number) groupId).longValue()));
            }
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("total", groups.size());
        response.put("groups", groups);
        return response;
    }

    /**
     * 列出该账号的合并提案。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> proposals(String uid, Integer status) {
        long owner = SemanticClaimStore.uidOf(jdbc, uid);
        StringBuilder sql = new StringBuilder(
                "SELECT id,claim_ids,reason,status,note "
                        + "FROM learning_claim_merge_proposal WHERE uid=?");
        List<Object> args = new ArrayList<>();
        args.add(owner);
        if (status != null) {
            sql.append(" AND status=?");
            args.add(status);
        }
        sql.append(" ORDER BY id DESC LIMIT 50");

        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        for (Map<String, Object> row : rows) {
            Integer value = SemanticClaimStore.number(row, "status");
            row.put("status_name", proposalStatusName(value == null ? PROPOSAL_PENDING : value));
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("total", rows.size());
        response.put("proposals", rows);
        return response;
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private long insertGroup(long owner) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO learning_claim_group (uid,created_at) VALUES (?,NOW())",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, owner);
            return ps;
        }, keys);
        return keyOf(keys);
    }

    private void join(long groupId, List<Long> members) {
        for (Long claimId : members) {
            jdbc.update("INSERT INTO learning_claim_group_member (group_id,claim_id,joined_at) "
                    + "VALUES (?,?,NOW())", groupId, claimId);
        }
    }

    private Map<String, Object> groupDetail(long owner, long groupId) {
        requireGroup(owner, groupId);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("group_id", groupId);
        response.put("members", members(groupId));
        return response;
    }

    private List<Map<String, Object>> members(long groupId) {
        return jdbc.queryForList(
                "SELECT m.claim_id, c.title, c.status, c.version "
                        + "FROM learning_claim_group_member m "
                        + "JOIN learning_claim c ON c.id=m.claim_id "
                        + "WHERE m.group_id=? ORDER BY m.claim_id", groupId);
    }

    private void requireGroup(long owner, long groupId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT group_id FROM learning_claim_group WHERE group_id=? AND uid=?", groupId, owner);
        if (rows.size() != 1) {
            throw new ObjectiveException(404, "找不到这个分组");
        }
    }

    private void requireOwned(long owner, List<Long> members) {
        List<Object> args = new ArrayList<>();
        args.add(owner);
        args.addAll(members);
        List<Long> owned = jdbc.queryForList(
                "SELECT id FROM learning_claim WHERE uid=? AND id IN (" + placeholders(members.size()) + ")",
                Long.class, args.toArray());
        if (owned.size() != members.size()) {
            throw new ObjectiveException(404, "部分卡点不存在或不属于当前账号");
        }
    }

    private void requireUngrouped(List<Long> members) {
        List<Long> grouped = jdbc.queryForList(
                "SELECT claim_id FROM learning_claim_group_member WHERE claim_id IN ("
                        + placeholders(members.size()) + ")",
                Long.class, members.toArray());
        if (!grouped.isEmpty()) {
            throw new ObjectiveException(409, "以下卡点已在分组中，请先拆开：" + grouped);
        }
    }

    private static List<Long> normalize(List<Long> claimIds) {
        if (claimIds == null) {
            throw new ObjectiveException(400, "卡点列表不能为空");
        }
        List<Long> clean = new ArrayList<>();
        for (Long id : claimIds) {
            if (id == null) {
                continue;
            }
            if (!clean.contains(id)) {
                clean.add(id);
            }
        }
        if (clean.size() < 2) {
            throw new ObjectiveException(400, "合并至少需要两条卡点");
        }
        return clean;
    }

    private static String placeholders(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('?');
        }
        return sb.toString();
    }

    private static String toJson(List<Long> ids) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ids.get(i));
        }
        return sb.append(']').toString();
    }

    private static List<Long> parseIds(String json) {
        List<Long> ids = new ArrayList<>();
        if (json == null) {
            return ids;
        }
        String trimmed = json.trim();
        if (trimmed.startsWith("[")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.endsWith("]")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        for (String part : trimmed.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            try {
                ids.add(Long.parseLong(token));
            } catch (NumberFormatException ignored) {
                // 脏数据跳过，不因单条异常中断整批
            }
        }
        return ids;
    }

    private static long keyOf(KeyHolder keys) {
        Number key = keys.getKey();
        if (key == null) {
            throw new ObjectiveException(409, "写入后未能取回自增编号，请重试");
        }
        return key.longValue();
    }

    private static String proposalStatusName(int status) {
        switch (status) {
            case PROPOSAL_PENDING:
                return "待决";
            case PROPOSAL_ACCEPTED:
                return "已接受";
            case PROPOSAL_REJECTED:
                return "已拒绝";
            default:
                return "未知";
        }
    }
}
