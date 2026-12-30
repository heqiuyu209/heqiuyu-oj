package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.shiro.SecurityUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusAccessDeniedException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.judge.JudgeEntityService;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.exception.AccessException;
import top.hcode.hoj.manager.oj.external.CodeforcesTrainingImportManager;
import top.hcode.hoj.manager.oj.external.CodeforcesVirtualResults;
import top.hcode.hoj.pojo.dto.VirtualContestDTO;
import top.hcode.hoj.pojo.dto.SubmitJudgeDTO;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.ShiroUtils;
import top.hcode.hoj.validator.ContestValidator;
import top.hcode.hoj.validator.JudgeValidator;
import top.hcode.hoj.validator.TrainingValidator;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class ProgrammingVirtualManager {
    private static final long DEFAULT_TRAINING_MINUTES = 120;
    private static final Pattern CF_PROBLEM = Pattern.compile("^CF-([1-9][0-9]{0,8})([A-Z][A-Z0-9]*)$");
    private static final String VERIFIED_ACCOUNT =
            " FROM external_account WHERE uid=? AND platform='CODEFORCES' AND verified_identity=handle_key";
    private static final String ATTEMPTS =
            "SELECT v.run_id AS runId,v.slot_id AS slotId,v.submit_id AS submitId,v.cf_submit_id AS cfSubmitId,"
                    + " COALESCE(j.status,v.cf_status) AS status,"
                    + " COALESCE(j.score, CASE WHEN j.status=0 THEN p.max_score ELSE 0 END) AS score,"
                    + " COALESCE(j.language,v.cf_language) AS language,"
                    + " TIMESTAMPDIFF(SECOND,r.started_at,v.submitted_at) AS elapsedSeconds"
                    + " FROM contest_virtual_run r JOIN virtual_run_submission v ON v.run_id=r.id"
                    + " JOIN virtual_run_problem p ON p.run_id=v.run_id AND p.slot_id=v.slot_id"
                    + " LEFT JOIN judge j ON j.submit_id=v.submit_id";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ContestValidator contestValidator;
    private final TrainingValidator trainingValidator;
    private final CodeforcesTrainingImportManager rounds;
    private final CodeforcesVirtualResults codeforces;
    private final JudgeValidator judgeValidator;
    private final JudgeEntityService judges;
    private final ProblemEntityService problems;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private top.hcode.hoj.manager.oj.external.RemoteSubmitPolicyValidator remoteSubmitPolicyValidator;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private top.hcode.hoj.manager.oj.external.ContestGhostBoardManager ghostBoards;

    public ProgrammingVirtualManager(JdbcTemplate jdbc, PlatformTransactionManager manager,
                                     ContestValidator contestValidator, TrainingValidator trainingValidator,
                                     CodeforcesTrainingImportManager rounds, CodeforcesVirtualResults codeforces,
                                     JudgeValidator judgeValidator, JudgeEntityService judges, ProblemEntityService problems) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.contestValidator = contestValidator;
        this.trainingValidator = trainingValidator;
        this.rounds = rounds;
        this.codeforces = codeforces;
        this.judgeValidator = judgeValidator;
        this.judges = judges;
        this.problems = problems;
    }

    protected long now() { return System.currentTimeMillis(); }
    protected AccountProfile actor() { return ShiroUtils.getProfile(); }

    public Map<String, Object> current(String kind, long targetId) {
        Target target = target(kind, targetId, false);
        Map<String, Object> run = one("SELECT * FROM contest_virtual_run WHERE " + target.column() +
                "=? AND uid=? AND program_kind IS NOT NULL ORDER BY id DESC LIMIT 1", target.id, uid());
        List<Map<String, Object>> accounts = target.cfRound == null ? Collections.emptyList()
                : jdbc.queryForList("SELECT id,handle_key AS handle" + VERIFIED_ACCOUNT + " ORDER BY id", uid());
        return values("run", run == null ? null : header(run, target), "cfContestId", target.cfRound,
                "accounts", accounts, "minutes", target.duration / 60_000);
    }

    public Map<String, Object> start(String kind, long targetId, VirtualContestDTO request) {
        if (request == null || request.getRequestId() == null || !request.getRequestId().matches("[A-Za-z0-9_-]{8,64}")) {
            throw new ObjectiveException(400, "请求标识无效");
        }
        Target target = target(kind, targetId, false);
        Map<String, Object> previous = existing(target, request.getRequestId());
        if (previous != null) return header(previous, target);

        RemoteWindow window = target.cfRound == null ? null : findRemoteWindow(target.cfRound, request.getAccountId());
        try {
            return transaction.execute(status -> {
                requireActiveUser(true);
                Target latest = target(kind, targetId, true);
                Map<String, Object> duplicate = existing(latest, request.getRequestId());
                if (duplicate != null) return header(duplicate, latest);
                if (latest.problems.isEmpty()) throw new ObjectiveException(400, "题单还没有可练习的题目");
                if (!Objects.equals(latest.cfRound, target.cfRound)) throw new ObjectiveException(409, "题单已更新，请重新开始");
                if (window != null) {
                    requireSameAccount(window.accountId, window.handle);
                    Map<String, Object> linked = one("SELECT * FROM contest_virtual_run WHERE cf_round_id=? AND cf_handle=? AND started_at=?",
                            latest.cfRound, window.handle, time(window.start));
                    if (linked != null) {
                        if (latest.matches(linked) && Objects.equals(linked.get("uid"), uid())) return header(linked, latest);
                        throw new ObjectiveException(409, "这轮 CF VP 已绑定到其他记录");
                    }
                }

                long start = window == null ? now() : window.start;
                long end = window == null ? start + duration(latest, request) : window.end;
                jdbc.update("INSERT INTO contest_virtual_run(uid,cid,tid,request_id,title,started_at,ends_at,"
                                + "program_kind,oi_score_type,cf_round_id,cf_account_id,cf_handle,cf_checked_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        uid(), latest.training ? null : targetId, latest.training ? targetId : null, request.getRequestId(),
                        latest.title, time(start), time(end), window == null ? latest.mode : 0, window == null ? latest.scoreType : null,
                        latest.cfRound, window == null ? null : window.accountId, window == null ? null : window.handle,
                        window == null ? null : time(window.checkedAt));
                Map<String, Object> run = one("SELECT * FROM contest_virtual_run WHERE uid=? AND request_id=?", uid(), request.getRequestId());
                long runId = number(run.get("id"));
                List<Object[]> rows = new ArrayList<>();
                for (Map<String, Object> slot : latest.problems) {
                    rows.add(new Object[]{runId, slot.get("slot_id"), slot.get("pid"), slot.get("display_id"),
                            slot.get("problem_id"), slot.get("title"), rows.size(), slot.get("is_remote"), slot.get("max_score")});
                }
                jdbc.batchUpdate("INSERT INTO virtual_run_problem(run_id,slot_id,pid,display_id,problem_id,title,sort_order,is_remote,max_score)"
                        + " VALUES(?,?,?,?,?,?,?,?,?)", rows);
                if (window != null) saveRemote(run, window.receipts);
                return header(run, latest);
            });
        } catch (DuplicateKeyException duplicate) {
            throw new ObjectiveException(409, "这轮 CF VP 已绑定到其他题单");
        }
    }

    public Map<String, Object> detail(long runId) {
        Map<String, Object> run = owned(runId, false);
        Target target = targetOf(run);
        Map<String, Object> result = header(run, target);
        List<Map<String, Object>> slots = jdbc.queryForList("SELECT slot_id AS slotId,display_id AS displayId,"
                + "problem_id AS problemId,title,is_remote AS remote FROM virtual_run_problem WHERE run_id=? ORDER BY sort_order,slot_id", runId);
        List<Map<String, Object>> submissions = jdbc.queryForList(ATTEMPTS
                + " WHERE r.id=? ORDER BY v.submitted_at,v.id", runId);
        result.put("problems", slots);
        result.put("submissions", submissions);
        result.put("result", ProgrammingVirtualRank.score(submissions, run));
        result.put("rank", rank(run, target));
        return result;
    }

    public Map<String, Object> sync(long runId) {
        Map<String, Object> run = owned(runId, false);
        targetOf(run);
        if (run.get("cf_round_id") == null) throw new ObjectiveException(400, "该轮使用 HOJ 判题记录");
        long accountId = number(run.get("cf_account_id"));
        String handle = (String) run.get("cf_handle");
        requireSameAccount(accountId, handle);
        long checkedAt = now();
        JsonNode receipts = codeforces.submissions(((Number) run.get("cf_round_id")).intValue(), handle);
        transaction.execute(status -> {
            Map<String, Object> locked = owned(runId, true);
            targetOf(locked);
            requireSameAccount(accountId, handle);
            if (locked.get("cf_checked_at") == null || checkedAt > timestamp(locked, "cf_checked_at")) {
                saveRemote(locked, receipts);
                jdbc.update("UPDATE contest_virtual_run SET cf_checked_at=? WHERE id=?", time(checkedAt), runId);
            }
            return null;
        });
        return detail(runId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveLocal(SubmitJudgeDTO request, Judge judge)
            throws StatusForbiddenException, StatusFailException, AccessException {
        long runId = request.getVirtualRunId();
        Map<String, Object> run = owned(runId, true);
        Target target = targetOf(run);
        long submitted = judge.getSubmitTime().getTime();
        if (run.get("cf_round_id") != null || submitted < timestamp(run, "started_at") || submitted >= timestamp(run, "ends_at")) {
            throw new StatusForbiddenException("本轮 VP 当前无法在 HOJ 提交");
        }
        Map<String, Object> slot = one("SELECT * FROM virtual_run_problem WHERE run_id=? AND display_id=? ORDER BY slot_id LIMIT 1",
                runId, request.getPid());
        if (slot == null) throw new StatusForbiddenException("该题不在本轮 VP 题单中");
        Problem problem = problems.getById(number(slot.get("pid")));
        if (problem == null || Objects.equals(problem.getAuth(), 2)
                || target.training && !Objects.equals(problem.getAuth(), 1)
                || Boolean.TRUE.equals(request.getIsRemote()) != Boolean.TRUE.equals(problem.getIsRemote())) {
            throw new StatusForbiddenException("题目当前不可提交");
        }
        if (Boolean.TRUE.equals(problem.getIsRemote()) && remoteSubmitPolicyValidator != null) {
            try {
                remoteSubmitPolicyValidator.requireAllowed(
                        top.hcode.hoj.manager.oj.external.RemoteSubmitPolicyValidator.PUBLIC,
                        target.training ? null : target.id,
                        target.training ? target.id : null);
            } catch (ObjectiveException e) {
                throw new StatusForbiddenException(e.getMessage());
            }
        }
        request.setGid(target.gid).setCid(target.training ? 0L : target.id).setIsRemote(Boolean.TRUE.equals(problem.getIsRemote()));
        judgeValidator.validateSubmissionInfo(request);
        judge.setCid(0L).setCpid(0L).setGid(target.gid).setPid(problem.getId()).setDisplayPid(problem.getProblemId());
        if (!judges.save(judge)) throw new IllegalStateException("保存 VP 提交失败");
        jdbc.update("INSERT INTO virtual_run_submission(run_id,slot_id,submit_id,submitted_at) VALUES(?,?,?,?)",
                runId, slot.get("slot_id"), judge.getSubmitId(), time(submitted));
    }

    Long runForSubmission(long submitId) {
        Map<String, Object> row = one("SELECT run_id FROM virtual_run_submission WHERE submit_id=?", submitId);
        return row == null ? null : number(row.get("run_id"));
    }

    void requireReadableRun(long runId) throws StatusAccessDeniedException {
        try {
            targetOf(owned(runId, false));
        } catch (ObjectiveException denied) {
            throw new StatusAccessDeniedException("请从本人的 VP 查看此提交");
        }
    }

    private RemoteWindow findRemoteWindow(int round, Long accountId) {
        if (accountId == null) throw new ObjectiveException(400, "请选择已验证的 CF 账号");
        Map<String, Object> account = account(accountId);
        if (account == null) throw new ObjectiveException(403, "请先绑定并验证 CF 账号");
        String handle = (String) account.get("handle_key");
        long duration = rounds.virtualDurationSeconds(round);
        long checkedAt = now();
        JsonNode receipts = codeforces.submissions(round, handle);
        long latest = 0;
        long second = now() / 1000;
        for (JsonNode row : receipts) {
            long start = CodeforcesVirtualResults.startSeconds(row, round, handle);
            if (start > 0 && start <= second) latest = Math.max(latest, start);
        }
        if (latest == 0) throw new ObjectiveException(409, "待同步。请在 CF 开始 VP 并提交一次，公开记录出现后再同步。");
        return new RemoteWindow(accountId, handle, latest * 1000, (latest + duration) * 1000, checkedAt, receipts);
    }

    private void saveRemote(Map<String, Object> run, JsonNode receipts) {
        long id = number(run.get("id"));
        int round = ((Number) run.get("cf_round_id")).intValue();
        String handle = (String) run.get("cf_handle");
        long start = timestamp(run, "started_at") / 1000;
        long end = timestamp(run, "ends_at") / 1000;
        Map<String, Long> slots = new LinkedHashMap<>();
        jdbc.queryForList("SELECT slot_id,problem_id FROM virtual_run_problem WHERE run_id=?", id)
                .forEach(slot -> slots.putIfAbsent((String) slot.get("problem_id"), number(slot.get("slot_id"))));
        List<Object[]> rows = new ArrayList<>();
        for (JsonNode row : receipts) {
            if (CodeforcesVirtualResults.startSeconds(row, round, handle) != start) continue;
            long submitted = row.path("creationTimeSeconds").asLong();
            Long slot = slots.get("CF-" + round + row.path("problem").path("index").asText());
            if (submitted >= start && submitted < end && slot != null) {
                Integer verdict = CodeforcesVirtualResults.verdict(row);
                rows.add(new Object[]{id, slot, row.path("id").asLong(), time(submitted * 1000),
                        verdict == null ? 7 : verdict, CodeforcesVirtualResults.language(row)});
            }
        }
        jdbc.batchUpdate("INSERT INTO virtual_run_submission(run_id,slot_id,cf_submit_id,submitted_at,cf_status,cf_language)"
                + " VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE "
                + "cf_status=CASE WHEN run_id=VALUES(run_id) AND slot_id=VALUES(slot_id) THEN VALUES(cf_status) ELSE cf_status END,"
                + "cf_language=CASE WHEN run_id=VALUES(run_id) AND slot_id=VALUES(slot_id) THEN VALUES(cf_language) ELSE cf_language END", rows);
    }

    private List<Map<String, Object>> rank(Map<String, Object> run, Target target) {
        String firstRuns = "SELECT MIN(id) AS id FROM contest_virtual_run WHERE " + target.column()
                + "=? AND program_kind=? AND COALESCE(oi_score_type,'')=? AND cf_round_id <=> ?"
                + " AND TIMESTAMPDIFF(SECOND,started_at,ends_at)=? GROUP BY uid";
        Object[] criteria = {target.id, run.get("program_kind"), Objects.toString(run.get("oi_score_type"), ""),
                run.get("cf_round_id"), (timestamp(run, "ends_at") - timestamp(run, "started_at")) / 1000};
        List<Map<String, Object>> peers = jdbc.queryForList("SELECT r.id,r.uid,u.username FROM (" + firstRuns
                + ") first_run JOIN contest_virtual_run r ON r.id=first_run.id JOIN user_info u ON u.uuid=r.uid", criteria);
        Map<Long, List<Map<String, Object>>> submissions = new LinkedHashMap<>();
        jdbc.queryForList(ATTEMPTS + " JOIN (" + firstRuns + ") first_run ON first_run.id=r.id"
                + " ORDER BY r.id,v.submitted_at,v.id", criteria).forEach(row ->
                submissions.computeIfAbsent(number(row.get("runId")), ignored -> new ArrayList<>()).add(row));
        List<Map<String, Object>> scores = new ArrayList<>();
        for (Map<String, Object> peer : peers) {
            Map<String, Object> score = ProgrammingVirtualRank.score(
                    submissions.getOrDefault(number(peer.get("id")), Collections.emptyList()), run);
            score.put("username", peer.get("username"));
            score.put("mine", Objects.equals(run.get("uid"), peer.get("uid")));
            scores.add(score);
        }
        if (ghostBoards != null && "cid".equals(target.column()) && number(run.get("program_kind")) == 0
                && ghostBoards.hasGhostBoard(target.id)) {
            long startMs = timestamp(run, "started_at");
            long endMs = timestamp(run, "ends_at");
            long elapsedSeconds = Math.max(0L, (Math.min(now(), endMs) - startMs) / 1000L);
            scores.addAll(ghostBoards.virtualRankRows(target.id, elapsedSeconds));
        }
        return ProgrammingVirtualRank.order(scores);
    }

    private Map<String, Object> existing(Target target, String requestId) {
        Map<String, Object> duplicate = one("SELECT * FROM contest_virtual_run WHERE uid=? AND request_id=?", uid(), requestId);
        if (duplicate != null) {
            if (!target.matches(duplicate)) throw new ObjectiveException(409, "请求已用于其他 VP");
            return duplicate;
        }
        Map<String, Object> active = one("SELECT * FROM contest_virtual_run WHERE uid=? AND ends_at>? ORDER BY id DESC LIMIT 1",
                uid(), time(now()));
        if (active == null) return null;
        if (target.matches(active)) return active;
        throw new ObjectiveException(409, "已有进行中的虚拟练习，请结束后再开始本场");
    }

    private Target targetOf(Map<String, Object> run) {
        return run.get("tid") != null ? target("training", number(run.get("tid")), false)
                : target("contest", number(run.get("cid")), false);
    }

    private Target target(String kind, long id, boolean lock) {
        if (id <= 0 || !Arrays.asList("training", "contest").contains(kind)) {
            throw new ObjectiveException(400, "VP 题单无效");
        }
        String suffix = lock ? " FOR UPDATE" : "";
        try {
            if ("training".equals(kind)) {
                List<Training> records = jdbc.query("SELECT * FROM training WHERE id=?" + suffix,
                        new BeanPropertyRowMapper<>(Training.class), id);
                if (records.isEmpty() || !Boolean.TRUE.equals(records.get(0).getStatus())) {
                    throw new ObjectiveException(404, "训练未开放");
                }
                Training training = records.get(0);
                trainingValidator.validateTrainingAuth(training, actor());
                return new Target(true, id, training.getGid(), training.getTitle(), 0, null, DEFAULT_TRAINING_MINUTES * 60_000,
                        jdbc.queryForList("SELECT tp.id AS slot_id,tp.pid,tp.display_id,p.problem_id,p.title,p.is_remote,COALESCE(p.io_score,100) AS max_score"
                                + " FROM training_problem tp JOIN problem p ON p.id=tp.pid WHERE tp.tid=? AND p.auth=1 ORDER BY tp.rank,tp.id", id));
            }
            List<Contest> records = jdbc.query("SELECT * FROM contest WHERE id=?" + suffix,
                    new BeanPropertyRowMapper<>(Contest.class), id);
            if (records.isEmpty()) throw new ObjectiveException(404, "比赛不存在");
            Contest contest = records.get(0);
            if (contest.getStartTime() == null || contest.getEndTime() == null || contest.getStartTime().getTime() > now()) {
                throw new ObjectiveException(403, "比赛题单尚未开放");
            }
            long duration = contest.getEndTime().getTime() - contest.getStartTime().getTime();
            if (duration <= 0) throw new ObjectiveException(400, "比赛时长无效");
            contest.setStatus(now() < contest.getEndTime().getTime() ? 0 : 1);
            contestValidator.validateContestAuth(contest, actor(), SecurityUtils.getSubject().hasRole("root"));
            if (one("SELECT contest_id FROM contest_paper WHERE contest_id=?", id) != null) {
                throw new ObjectiveException(400, "混合赛请从虚拟答卷入口参加");
            }
            return new Target(false, id, contest.getGid(), contest.getTitle(), contest.getType(), contest.getOiRankScoreType(), duration,
                    jdbc.queryForList("SELECT cp.id AS slot_id,cp.pid,cp.display_id,p.problem_id,p.title,p.is_remote,COALESCE(p.io_score,100) AS max_score"
                            + " FROM contest_problem cp JOIN problem p ON p.id=cp.pid WHERE cp.cid=? AND p.auth<>2 ORDER BY cp.id", id));
        } catch (StatusAccessDeniedException | StatusForbiddenException | StatusFailException denied) {
            throw new ObjectiveException(403, denied.getMessage());
        }
    }

    private Map<String, Object> owned(long runId, boolean lock) {
        requireActiveUser(false);
        Map<String, Object> run = one("SELECT * FROM contest_virtual_run WHERE id=? AND uid=? AND program_kind IS NOT NULL"
                + (lock ? " FOR UPDATE" : ""), runId, uid());
        if (run == null) throw new ObjectiveException(404, "找不到本人的 VP 记录");
        return run;
    }

    private void requireActiveUser(boolean lock) {
        Map<String, Object> user = one("SELECT status FROM user_info WHERE uuid=?" + (lock ? " FOR UPDATE" : ""), uid());
        if (user == null || number(user.get("status")) != 0) throw new ObjectiveException(403, "当前账号不可参加 VP");
    }

    private Map<String, Object> account(long id) {
        return one("SELECT handle_key" + VERIFIED_ACCOUNT + " AND id=?", uid(), id);
    }

    private void requireSameAccount(long id, String handle) {
        Map<String, Object> current = account(id);
        if (current == null || !Objects.equals(current.get("handle_key"), handle)) {
            throw new ObjectiveException(403, "本轮关联的 CF 账号已变更");
        }
    }

    private String uid() {
        AccountProfile actor = actor();
        if (actor == null) throw new ObjectiveException(401, "请先登录");
        return actor.getUid();
    }

    private long duration(Target target, VirtualContestDTO request) {
        if (!target.training || request.getMinutes() == null) return target.duration;
        int minutes = request.getMinutes();
        if (minutes < 1 || minutes > 1440) throw new ObjectiveException(400, "输入 1 到 1440 的整数分钟");
        return minutes * 60_000L;
    }

    private Map<String, Object> header(Map<String, Object> run, Target target) {
        long end = timestamp(run, "ends_at");
        long current = now();
        return values("id", run.get("id"), "kind", target.training ? "training" : "contest", "targetId", target.id,
                "groupId", target.gid, "title", run.get("title"), "mode", run.get("program_kind"),
                "startedAt", timestamp(run, "started_at"), "endsAt", end, "serverNow", current,
                "state", current < end ? "RUNNING" : "ENDED", "cfContestId", run.get("cf_round_id"),
                "cfHandle", run.get("cf_handle"));
    }

    private Map<String, Object> one(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }
    private static Timestamp time(long millis) { return new Timestamp(millis); }
    private static long timestamp(Map<String, Object> row, String column) { return ((Date) row.get(column)).getTime(); }
    private static long number(Object value) { return ((Number) value).longValue(); }
    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

    private static final class Target {
        final boolean training;
        final long id;
        final Long gid;
        final String title;
        final int mode;
        final String scoreType;
        final long duration;
        final List<Map<String, Object>> problems;
        final Integer cfRound;

        Target(boolean training, long id, Long gid, String title, int mode, String scoreType,
               long duration, List<Map<String, Object>> problems) {
            this.training = training;
            this.id = id;
            this.gid = gid;
            this.title = title;
            this.mode = mode;
            this.scoreType = scoreType;
            this.duration = duration;
            this.problems = problems;
            Integer round = null;
            for (Map<String, Object> problem : problems) {
                Matcher match = CF_PROBLEM.matcher((String) problem.get("problem_id"));
                Object remote = problem.get("is_remote");
                if (!match.matches() || !(Boolean.TRUE.equals(remote) || remote instanceof Number && number(remote) == 1)) {
                    round = null;
                    break;
                }
                int n = Integer.parseInt(match.group(1));
                if (round != null && round != n) {
                    round = null;
                    break;
                }
                round = n;
            }
            this.cfRound = round;
        }

        String column() { return training ? "tid" : "cid"; }
        boolean matches(Map<String, Object> run) {
            Object target = run.get(column());
            return run.get("program_kind") != null && target instanceof Number && number(target) == id;
        }
    }

    private static final class RemoteWindow {
        final long accountId;
        final String handle;
        final long start;
        final long end;
        final long checkedAt;
        final JsonNode receipts;

        RemoteWindow(long accountId, String handle, long start, long end, long checkedAt, JsonNode receipts) {
            this.accountId = accountId;
            this.handle = handle;
            this.start = start;
            this.end = end;
            this.checkedAt = checkedAt;
            this.receipts = receipts;
        }
    }
}
