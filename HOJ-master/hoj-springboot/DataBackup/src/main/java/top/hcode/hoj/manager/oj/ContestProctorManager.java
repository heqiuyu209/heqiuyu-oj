package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.pojo.dto.ContestProctorDTO;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.ShiroUtils;
import top.hcode.hoj.validator.GroupValidator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Component
public class ContestProctorManager {
    private static final int HEARTBEAT_TTL_SEC = 28;
    private static final int HEARTBEAT_GAP_THRESHOLD_SEC = 30;
    private static final int CLAIM_TTL_SEC = 90;
    private static final int TOKEN_TTL_HOURS = 12;
    private static final int MAX_SNAPSHOTS_PER_PROBLEM = 60;
    private static final int MAX_CODE_CHARS = 32768;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final List<String> DEFAULT_AI_DOMAINS = Collections.unmodifiableList(Arrays.asList(
            "chatgpt.com", "chat.openai.com", "openai.com", "chat.deepseek.com", "deepseek.com",
            "claude.ai", "gemini.google.com", "kimi.moonshot.cn", "kimi.com", "doubao.com",
            "tongyi.aliyun.com", "qianwen.aliyun.com", "yiyan.baidu.com", "poe.com", "perplexity.ai",
            "chatglm.cn", "yuanbao.tencent.com", "grok.com", "copilot.microsoft.com"
    ));
    private static final List<String> DEFAULT_SEARCH_DOMAINS = Collections.unmodifiableList(Arrays.asList(
            "luogu.com.cn", "csdn.net", "cnblogs.com", "zhihu.com", "stackoverflow.com",
            "baidu.com", "google.com", "bing.com", "sogou.com", "github.com"
    ));

    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ContestEntityService contestEntityService;
    @Autowired private GroupValidator groupValidator;
    @Autowired private ObjectMapper json;

    public Map<String, Object> initSession(ContestProctorDTO.SessionReq req, String ip, String userAgent) {
        AccountProfile user = requireUser();
        if (req == null || req.getCid() == null) throw new ObjectiveException(400, "缺少比赛 ID");
        Contest contest = requireContest(req.getCid());
        int mode = contest.getProctorMode() == null ? 0 : contest.getProctorMode();
        boolean allowLocalIde = Boolean.TRUE.equals(contest.getAllowLocalIde());
        boolean isAdmin = isContestAdmin(contest, user.getUid());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("cid", contest.getId());
        res.put("proctorMode", mode);
        res.put("allowLocalIde", allowLocalIde);
        res.put("active", mode > 0 && !isAdmin && isRunning(contest));
        res.put("heartbeatAlive", isHeartbeatAlive(contest.getId(), user.getUid()));
        res.put("requiredIntervalSec", 12);

        if (mode <= 0 || isAdmin || !isRunning(contest)) {
            return res;
        }

        ensureSessionRow(contest.getId(), user.getUid(), user.getUsername(), mode, ip, userAgent);

        if (mode == 2) {
            String claimToken = randomHex(32);
            String payload = contest.getId() + "|" + user.getUid() + "|" + user.getUsername();
            redis.opsForValue().set("proctor:claim:" + claimToken, payload, CLAIM_TTL_SEC, TimeUnit.SECONDS);
            res.put("claimToken", claimToken);
            res.put("aiDomains", DEFAULT_AI_DOMAINS);
            res.put("searchDomains", DEFAULT_SEARCH_DOMAINS);
        }
        return res;
    }

    public Map<String, Object> bindExtension(String claimToken, ContestProctorDTO.BindReq req, String ip) {
        if (claimToken == null || !claimToken.matches("[a-f0-9]{64}")) {
            throw new ObjectiveException(401, "无效的监考绑定令牌");
        }
        String key = "proctor:claim:" + claimToken;
        String payload = redis.opsForValue().get(key);
        if (payload == null) {
            throw new ObjectiveException(401, "监考绑定令牌已过期或已使用，请刷新比赛页面重试");
        }
        redis.delete(key);

        String[] parts = payload.split("\\|", 3);
        long cid = Long.parseLong(parts[0]);
        String uid = parts[1];
        String username = parts.length > 2 ? parts[2] : "";

        Contest contest = contestEntityService.getById(cid);
        if (contest == null || !isRunning(contest) || !Integer.valueOf(2).equals(contest.getProctorMode())) {
            throw new ObjectiveException(400, "当前比赛未开启 L2 插件监考或已结束");
        }

        ensureSessionRow(cid, uid, username, 2, ip, null);
        checkHeartbeatGap(cid, uid, Boolean.TRUE.equals(contest.getAllowLocalIde()));

        String extVersion = req == null ? "" : safe(req.getExtVersion(), 32);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("UPDATE contest_proctor_session SET ext_bound=1, ext_version=?, last_heartbeat_at=? WHERE cid=? AND uid=?",
                extVersion, now, cid, uid);

        String hbToken = randomHex(32);
        redis.opsForValue().set("proctor:token:" + hbToken, cid + "|" + uid, TOKEN_TTL_HOURS, TimeUnit.HOURS);
        markHeartbeatAlive(cid, uid, extVersion);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("cid", cid);
        res.put("heartbeatToken", hbToken);
        res.put("intervalSec", 12);
        res.put("aiDomains", DEFAULT_AI_DOMAINS);
        res.put("searchDomains", DEFAULT_SEARCH_DOMAINS);
        return res;
    }

    public Map<String, Object> heartbeat(String hbToken, ContestProctorDTO.HeartbeatReq req, String ip) {
        if (hbToken == null || !hbToken.matches("[a-f0-9]{64}")) {
            throw new ObjectiveException(401, "无效的监考心跳凭证");
        }
        String payload = redis.opsForValue().get("proctor:token:" + hbToken);
        if (payload == null) {
            throw new ObjectiveException(401, "监考心跳凭证已失效，请回到比赛页重新建立监考连接");
        }
        String[] parts = payload.split("\\|", 2);
        long cid = Long.parseLong(parts[0]);
        String uid = parts[1];

        Contest contest = contestEntityService.getById(cid);
        if (contest == null || !isRunning(contest)) {
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("ok", true);
            done.put("stop", true);
            return done;
        }

        boolean allowLocalIde = Boolean.TRUE.equals(contest.getAllowLocalIde());
        checkHeartbeatGap(cid, uid, allowLocalIde);
        checkIpChange(cid, uid, ip);

        Timestamp now = new Timestamp(System.currentTimeMillis());
        String extVersion = req == null ? "" : safe(req.getExtVersion(), 32);
        jdbc.update("UPDATE contest_proctor_session SET ext_bound=1, ext_version=IF(?='', ext_version, ?), last_heartbeat_at=? WHERE cid=? AND uid=?",
                extVersion, extVersion, now, cid, uid);
        markHeartbeatAlive(cid, uid, extVersion);

        int newHits = 0;
        if (req != null && req.getHits() != null) {
            for (ContestProctorDTO.HitDomain hit : req.getHits()) {
                if (newHits >= 10) break;
                String domain = safe(hit.getDomain(), 120).toLowerCase(Locale.ROOT);
                if (domain.isEmpty()) continue;
                String category = "AI".equalsIgnoreCase(hit.getCategory()) ? "AI" : "SEARCH";
                String severity = "AI".equals(category) ? "HIGH" : "WARN";
                int staySec = Math.max(0, Math.min(3600, hit.getStaySec() == null ? 0 : hit.getStaySec()));
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("domain", domain);
                detail.put("title", safe(hit.getTitle(), 160));
                detail.put("category", category);
                insertEvent(cid, uid, null, "BLACKLIST_TAB", severity, staySec, 0, detail);
                newHits++;
            }
        }
        if (newHits > 0) {
            jdbc.update("UPDATE contest_proctor_session SET blacklist_hit_count = blacklist_hit_count + ? WHERE cid=? AND uid=?",
                    newHits, cid, uid);
        }
        recomputeRiskScore(cid, uid, allowLocalIde);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", true);
        res.put("stop", false);
        res.put("serverTime", System.currentTimeMillis());
        return res;
    }

    public Map<String, Object> reportEvents(ContestProctorDTO.EventsReq req, String ip, String userAgent) {
        AccountProfile user = requireUser();
        if (req == null || req.getCid() == null || req.getEvents() == null || req.getEvents().isEmpty()) {
            return Collections.singletonMap("accepted", 0);
        }
        Contest contest = contestEntityService.getById(req.getCid());
        if (contest == null || !isRunning(contest) || (contest.getProctorMode() == null || contest.getProctorMode() <= 0)
                || isContestAdmin(contest, user.getUid())) {
            return Collections.singletonMap("accepted", 0);
        }
        boolean allowLocalIde = Boolean.TRUE.equals(contest.getAllowLocalIde());
        ensureSessionRow(contest.getId(), user.getUid(), user.getUsername(), contest.getProctorMode(), ip, userAgent);
        checkIpChange(contest.getId(), user.getUid(), ip);

        int accepted = 0;
        for (ContestProctorDTO.EventItem ev : req.getEvents()) {
            if (accepted >= 30) break;
            String type = safe(ev.getEventType(), 32).toUpperCase(Locale.ROOT);
            if (type.isEmpty()) continue;
            if (allowLocalIde && ("BLUR".equals(type) || "FOCUS".equals(type) || "PASTE".equals(type) || "FILE_IMPORT".equals(type))) {
                continue;
            }
            int duration = Math.max(0, Math.min(7200, ev.getDurationSec() == null ? 0 : ev.getDurationSec()));
            int chars = Math.max(0, Math.min(MAX_CODE_CHARS, ev.getCharCount() == null ? 0 : ev.getCharCount()));
            String displayId = safe(ev.getDisplayId(), 32);
            String severity = "INFO";

            if ("BLUR".equals(type)) {
                if (duration >= 15) severity = "WARN";
                jdbc.update("UPDATE contest_proctor_session SET blur_count = blur_count + 1, blur_total_sec = blur_total_sec + ? WHERE cid=? AND uid=?",
                        duration, contest.getId(), user.getUid());
            } else if ("PASTE".equals(type) || "FILE_IMPORT".equals(type)) {
                if (chars >= 120) {
                    severity = chars >= 250 ? "HIGH" : "WARN";
                    jdbc.update("UPDATE contest_proctor_session SET large_paste_count = large_paste_count + 1 WHERE cid=? AND uid=?",
                            contest.getId(), user.getUid());
                }
            } else if ("STATEMENT_COPY".equals(type)) {
                severity = "INFO";
            } else {
                continue;
            }
            insertEvent(contest.getId(), user.getUid(), displayId, type, severity, duration, chars, ev.getDetail());
            accepted++;
        }
        if (accepted > 0) {
            recomputeRiskScore(contest.getId(), user.getUid(), allowLocalIde);
        }
        return Collections.singletonMap("accepted", accepted);
    }

    public Map<String, Object> reportSnapshot(ContestProctorDTO.SnapshotReq req, String ip, String userAgent) {
        AccountProfile user = requireUser();
        if (req == null || req.getCid() == null || req.getDisplayId() == null || req.getCodeText() == null) {
            return Collections.singletonMap("saved", false);
        }
        Contest contest = contestEntityService.getById(req.getCid());
        if (contest == null || !isRunning(contest) || (contest.getProctorMode() == null || contest.getProctorMode() <= 0)
                || isContestAdmin(contest, user.getUid())) {
            return Collections.singletonMap("saved", false);
        }
        String displayId = safe(req.getDisplayId(), 32);
        String trigger = safe(req.getTriggerType(), 16).toUpperCase(Locale.ROOT);
        if (!"TIMER".equals(trigger) && !"PASTE".equals(trigger) && !"SUBMIT".equals(trigger)) {
            trigger = "TIMER";
        }
        if (Boolean.TRUE.equals(contest.getAllowLocalIde()) && !"SUBMIT".equals(trigger)) {
            return Collections.singletonMap("saved", false);
        }
        ensureSessionRow(contest.getId(), user.getUid(), user.getUsername(), contest.getProctorMode(), ip, userAgent);

        Integer existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contest_code_snapshot WHERE cid=? AND uid=? AND display_id=?",
                Integer.class, contest.getId(), user.getUid(), displayId);
        if (existing != null && existing >= MAX_SNAPSHOTS_PER_PROBLEM && !"SUBMIT".equals(trigger)) {
            return Collections.singletonMap("saved", false);
        }
        String code = req.getCodeText();
        if (code.length() > MAX_CODE_CHARS) code = code.substring(0, MAX_CODE_CHARS);
        int delta = req.getDeltaChars() == null ? 0 : Math.max(-MAX_CODE_CHARS, Math.min(MAX_CODE_CHARS, req.getDeltaChars()));
        jdbc.update("INSERT INTO contest_code_snapshot(cid, uid, display_id, language, trigger_type, char_count, delta_chars, code_text) VALUES(?,?,?,?,?,?,?,?)",
                contest.getId(), user.getUid(), displayId, safe(req.getLanguage(), 40), trigger, code.length(), delta, code);
        return Collections.singletonMap("saved", true);
    }

    public void requireL2HeartbeatIfNeeded(Contest contest, String uid, String actionLabel) throws StatusForbiddenException {
        if (contest == null || !Integer.valueOf(2).equals(contest.getProctorMode())) return;
        if (!isRunning(contest)) return;
        if (isContestAdmin(contest, uid)) return;
        if (!isHeartbeatAlive(contest.getId(), uid)) {
            throw new StatusForbiddenException("本场比赛已开启 L2 插件监考，请先开启并连接 CDUTETC Kit 浏览器插件监考模式后再" + actionLabel + "！");
        }
    }

    public void recordInternalAiAttempt(String uid, String pathHint) {
        try {
            Timestamp now = new Timestamp(System.currentTimeMillis());
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT s.cid, c.allow_local_ide FROM contest_proctor_session s "
                            + "INNER JOIN contest c ON c.id = s.cid "
                            + "WHERE s.uid = ? AND c.proctor_mode > 0 AND c.start_time <= ? AND (c.end_time > ? OR c.end_time IS NULL)",
                    uid, now, now);
            for (Map<String, Object> row : rows) {
                long cid = ((Number) row.get("cid")).longValue();
                boolean allowIde = row.get("allow_local_ide") != null && ((Number) row.get("allow_local_ide")).intValue() != 0;
                jdbc.update("UPDATE contest_proctor_session SET internal_ai_attempts = internal_ai_attempts + 1 WHERE cid=? AND uid=?", cid, uid);
                Map<String, Object> detail = Collections.singletonMap("target", safe(pathHint, 120));
                insertEvent(cid, uid, null, "INTERNAL_AI_ATTEMPT", "HIGH", 0, 0, detail);
                recomputeRiskScore(cid, uid, allowIde);
            }
        } catch (Exception ignored) {}
    }

    public Map<String, Object> adminSummary(Long cid) {
        AccountProfile user = requireUser();
        Contest contest = requireContest(cid);
        requireContestAdmin(contest, user.getUid());

        List<Map<String, Object>> sessions = jdbc.queryForList(
                "SELECT id, cid, uid, username, mode, ext_bound, ext_version, last_heartbeat_at, heartbeat_gap_count, "
                        + "last_ip, ip_change_count, blur_count, blur_total_sec, large_paste_count, blacklist_hit_count, "
                        + "internal_ai_attempts, risk_score, review_status, review_note, reviewed_by, gmt_create, gmt_modified "
                        + "FROM contest_proctor_session WHERE cid=? ORDER BY risk_score DESC, blacklist_hit_count DESC, heartbeat_gap_count DESC, id DESC",
                cid);
        int highRisk = 0, warnRisk = 0, onlineExt = 0;
        for (Map<String, Object> s : sessions) {
            String uid = String.valueOf(s.get("uid"));
            boolean alive = isHeartbeatAlive(cid, uid);
            s.put("heartbeatAlive", alive);
            if (alive) onlineExt++;
            int score = s.get("risk_score") == null ? 0 : ((Number) s.get("risk_score")).intValue();
            if (score >= 60) highRisk++;
            else if (score >= 30) warnRisk++;
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("cid", cid);
        res.put("proctorMode", contest.getProctorMode() == null ? 0 : contest.getProctorMode());
        res.put("allowLocalIde", Boolean.TRUE.equals(contest.getAllowLocalIde()));
        res.put("totalMonitored", sessions.size());
        res.put("onlineExtCount", onlineExt);
        res.put("highRiskCount", highRisk);
        res.put("warnRiskCount", warnRisk);
        res.put("sessions", sessions);
        return res;
    }

    public Map<String, Object> adminDetail(Long cid, String targetUid) {
        AccountProfile user = requireUser();
        Contest contest = requireContest(cid);
        requireContestAdmin(contest, user.getUid());
        if (targetUid == null || targetUid.trim().isEmpty()) throw new ObjectiveException(400, "缺少目标用户 uid");

        List<Map<String, Object>> sessionRows = jdbc.queryForList(
                "SELECT * FROM contest_proctor_session WHERE cid=? AND uid=?", cid, targetUid);
        Map<String, Object> session = sessionRows.isEmpty() ? null : sessionRows.get(0);
        if (session != null) {
            session.put("heartbeatAlive", isHeartbeatAlive(cid, targetUid));
        }

        List<Map<String, Object>> events = jdbc.queryForList(
                "SELECT id, display_id, event_type, severity, duration_sec, char_count, detail_json, created_at "
                        + "FROM contest_proctor_event WHERE cid=? AND uid=? ORDER BY created_at DESC, id DESC LIMIT 200",
                cid, targetUid);

        List<Map<String, Object>> snapshots = jdbc.queryForList(
                "SELECT id, display_id, language, trigger_type, char_count, delta_chars, code_text, created_at "
                        + "FROM contest_code_snapshot WHERE cid=? AND uid=? ORDER BY display_id ASC, created_at ASC, id ASC LIMIT 240",
                cid, targetUid);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("session", session);
        res.put("events", events);
        res.put("snapshots", snapshots);
        return res;
    }

    public Map<String, Object> adminReview(ContestProctorDTO.ReviewReq req) {
        AccountProfile user = requireUser();
        if (req == null || req.getCid() == null || req.getUid() == null) throw new ObjectiveException(400, "缺少复核参数");
        Contest contest = requireContest(req.getCid());
        requireContestAdmin(contest, user.getUid());
        String status = safe(req.getReviewStatus(), 20).toUpperCase(Locale.ROOT);
        if (!Arrays.asList("PENDING", "CLEARED", "SUSPECTED", "PENALIZED").contains(status)) {
            throw new ObjectiveException(400, "无效的复核状态");
        }
        jdbc.update("UPDATE contest_proctor_session SET review_status=?, review_note=?, reviewed_by=? WHERE cid=? AND uid=?",
                status, safe(req.getReviewNote(), 500), user.getUsername(), req.getCid(), req.getUid());
        return Collections.singletonMap("ok", true);
    }

    private void ensureSessionRow(long cid, String uid, String username, int mode, String ip, String userAgent) {
        String uaHash = userAgent == null ? null : sha256Short(userAgent);
        jdbc.update("INSERT INTO contest_proctor_session(cid, uid, username, mode, last_ip, ua_hash) VALUES(?,?,?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE mode=VALUES(mode), username=IF(username='', VALUES(username), username)",
                cid, uid, safe(username, 64), mode, safe(ip, 64), uaHash);
    }

    private void checkHeartbeatGap(long cid, String uid, boolean allowLocalIde) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT last_heartbeat_at FROM contest_proctor_session WHERE cid=? AND uid=?", cid, uid);
        if (rows.isEmpty()) return;
        Object lastObj = rows.get(0).get("last_heartbeat_at");
        if (!(lastObj instanceof Date)) return;
        long gapSec = (System.currentTimeMillis() - ((Date) lastObj).getTime()) / 1000L;
        if (gapSec > HEARTBEAT_GAP_THRESHOLD_SEC) {
            jdbc.update("UPDATE contest_proctor_session SET heartbeat_gap_count = heartbeat_gap_count + 1 WHERE cid=? AND uid=?", cid, uid);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("gapSec", gapSec);
            detail.put("note", "监考心跳中断后恢复（疑似中途关闭插件或切出受控浏览器）");
            insertEvent(cid, uid, null, "HEARTBEAT_LOST", "HIGH", (int) Math.min(7200L, gapSec), 0, detail);
            recomputeRiskScore(cid, uid, allowLocalIde);
        }
    }

    private void checkIpChange(long cid, String uid, String ip) {
        String cleanIp = safe(ip, 64);
        if (cleanIp.isEmpty()) return;
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT last_ip FROM contest_proctor_session WHERE cid=? AND uid=?", cid, uid);
        if (rows.isEmpty()) return;
        String prevIp = rows.get(0).get("last_ip") == null ? "" : String.valueOf(rows.get(0).get("last_ip"));
        if (!prevIp.isEmpty() && !prevIp.equals(cleanIp)) {
            jdbc.update("UPDATE contest_proctor_session SET last_ip=?, ip_change_count = ip_change_count + 1 WHERE cid=? AND uid=?",
                    cleanIp, cid, uid);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("fromIp", prevIp);
            detail.put("toIp", cleanIp);
            insertEvent(cid, uid, null, "IP_CHANGED", "WARN", 0, 0, detail);
        } else if (prevIp.isEmpty()) {
            jdbc.update("UPDATE contest_proctor_session SET last_ip=? WHERE cid=? AND uid=?", cleanIp, cid, uid);
        }
    }

    private void recomputeRiskScore(long cid, String uid, boolean allowLocalIde) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT blur_count, large_paste_count, blacklist_hit_count, internal_ai_attempts, heartbeat_gap_count, ip_change_count "
                        + "FROM contest_proctor_session WHERE cid=? AND uid=?", cid, uid);
        if (rows.isEmpty()) return;
        Map<String, Object> r = rows.get(0);
        int blurCount = asInt(r.get("blur_count"));
        int largePaste = asInt(r.get("large_paste_count"));
        int blacklistHits = asInt(r.get("blacklist_hit_count"));
        int internalAi = asInt(r.get("internal_ai_attempts"));
        int hbGaps = asInt(r.get("heartbeat_gap_count"));
        int ipChanges = asInt(r.get("ip_change_count"));

        int score = 0;
        score += Math.min(70, blacklistHits * 40);
        score += Math.min(70, internalAi * 35);
        score += Math.min(60, hbGaps * 35);
        score += Math.min(30, ipChanges * 20);
        if (!allowLocalIde) {
            score += Math.min(60, largePaste * 30);
            if (blurCount > 4) {
                score += Math.min(25, (blurCount - 4) * 5);
            }
        }
        score = Math.min(100, score);
        jdbc.update("UPDATE contest_proctor_session SET risk_score=? WHERE cid=? AND uid=?", score, cid, uid);
    }

    private void insertEvent(long cid, String uid, String displayId, String type, String severity,
                             int durationSec, int charCount, Map<String, Object> detail) {
        String detailJson = null;
        if (detail != null && !detail.isEmpty()) {
            try {
                String encoded = json.writeValueAsString(detail);
                detailJson = encoded.length() <= 1024 ? encoded : encoded.substring(0, 1024);
            } catch (Exception ignored) {}
        }
        jdbc.update("INSERT INTO contest_proctor_event(cid, uid, display_id, event_type, severity, duration_sec, char_count, detail_json) VALUES(?,?,?,?,?,?,?,?)",
                cid, uid, (displayId == null || displayId.isEmpty()) ? null : displayId, type, severity, durationSec, charCount, detailJson);
    }

    private void markHeartbeatAlive(long cid, String uid, String extVersion) {
        redis.opsForValue().set("proctor:hb:" + cid + ":" + uid, extVersion == null ? "1" : extVersion, HEARTBEAT_TTL_SEC, TimeUnit.SECONDS);
    }

    public boolean isHeartbeatAlive(long cid, String uid) {
        return Boolean.TRUE.equals(redis.hasKey("proctor:hb:" + cid + ":" + uid));
    }

    private boolean isRunning(Contest contest) {
        return contest != null && contest.getStatus() != null
                && contest.getStatus().intValue() == Constants.Contest.STATUS_RUNNING.getCode();
    }

    private boolean isContestAdmin(Contest contest, String uid) {
        if (SecurityUtils.getSubject().hasRole("root")) return true;
        if (contest.getUid() != null && contest.getUid().equals(uid)) return true;
        return Boolean.TRUE.equals(contest.getIsGroup()) && groupValidator.isGroupRoot(uid, contest.getGid());
    }

    private void requireContestAdmin(Contest contest, String uid) {
        if (!isContestAdmin(contest, uid)) {
            throw new ObjectiveException(403, "仅比赛管理员或超级管理员可查看监考风控面板");
        }
    }

    private Contest requireContest(Long cid) {
        Contest contest = contestEntityService.getById(cid);
        if (contest == null) throw new ObjectiveException(404, "比赛不存在");
        return contest;
    }

    private AccountProfile requireUser() {
        AccountProfile user = ShiroUtils.getProfile();
        if (user == null) throw new ObjectiveException(401, "请先登录");
        return user;
    }

    private static int asInt(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
    private static String safe(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
    private static String randomHex(int bytesLen) {
        byte[] buf = new byte[bytesLen];
        RANDOM.nextBytes(buf);
        StringBuilder sb = new StringBuilder(bytesLen * 2);
        for (byte b : buf) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }
    private static String sha256Short(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16 && i < digest.length; i++) sb.append(String.format("%02x", digest[i] & 0xff));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }
}
