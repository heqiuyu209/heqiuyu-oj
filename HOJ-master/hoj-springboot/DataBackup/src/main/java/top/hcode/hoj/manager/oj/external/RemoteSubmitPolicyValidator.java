package top.hcode.hoj.manager.oj.external;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.config.NacosSwitchConfig;
import top.hcode.hoj.config.SwitchConfig;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.dao.training.TrainingEntityService;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.training.Training;

import java.util.*;

@Component
public class RemoteSubmitPolicyValidator {

    public static final String SYNC = "SYNC";
    public static final String PLUGIN = "PLUGIN";
    public static final String COOKIE = "COOKIE";
    public static final String PUBLIC = "PUBLIC";

    private static final List<String> ALL_ORDER = Collections.unmodifiableList(Arrays.asList(SYNC, PLUGIN, COOKIE, PUBLIC));
    public static final String DEFAULT_CONTEST_METHODS = SYNC;
    public static final String DEFAULT_TRAINING_METHODS = SYNC + "," + PLUGIN + "," + COOKIE;

    @Autowired private NacosSwitchConfig nacosSwitchConfig;
    @Autowired(required = false) private ContestEntityService contestEntityService;
    @Autowired(required = false) private TrainingEntityService trainingEntityService;

    public boolean isPublicPoolEnabled() {
        SwitchConfig cfg = nacosSwitchConfig == null ? null : nacosSwitchConfig.getSwitchConfig();
        return cfg != null && Boolean.TRUE.equals(cfg.getOpenPublicRemoteJudge());
    }

    public static String sanitizeMethods(String raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        Set<String> parsed = parseSet(raw);
        if (parsed.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String m : ALL_ORDER) {
            if (parsed.contains(m)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(m);
            }
        }
        return sb.toString();
    }

    public Set<String> resolveAllowed(Contest contest, Training training) {
        boolean publicPool = isPublicPoolEnabled();
        Set<String> allowed = new LinkedHashSet<>();
        if (contest != null) {
            String raw = contest.getRemoteSubmitMethods();
            allowed.addAll(parseSet(raw == null ? DEFAULT_CONTEST_METHODS : raw));
        } else if (training != null) {
            String raw = training.getRemoteSubmitMethods();
            allowed.addAll(parseSet(raw == null ? DEFAULT_TRAINING_METHODS : raw));
        } else {
            allowed.add(SYNC);
            allowed.add(PLUGIN);
            allowed.add(COOKIE);
            if (publicPool) {
                allowed.add(PUBLIC);
            }
        }
        if (!publicPool) {
            allowed.remove(PUBLIC);
        }
        return allowed;
    }

    public Set<String> resolveAllowedByIds(Long cid, Long tid) {
        Contest contest = (cid != null && contestEntityService != null) ? contestEntityService.getById(cid) : null;
        Training training = (contest == null && tid != null && trainingEntityService != null) ? trainingEntityService.getById(tid) : null;
        return resolveAllowed(contest, training);
    }

    public void requireAllowed(String method, Long cid, Long tid) {
        if (PUBLIC.equals(method) && !isPublicPoolEnabled()) {
            throw new ObjectiveException(403, "本站已关闭公共账号远程判题池，请使用个人账号同步或 CDUTETC Kit 插件提交");
        }
        Set<String> allowed = resolveAllowedByIds(cid, tid);
        if (!allowed.contains(method)) {
            String scopeName = cid != null ? "当前比赛" : (tid != null ? "当前训练" : "当前题目");
            throw new ObjectiveException(403, scopeName + "未开放「" + labelOf(method) + "」方式，请改用管理员允许的提交手段");
        }
    }

    public Map<String, Object> describePolicy(Long cid, Long tid) {
        Set<String> allowed = resolveAllowedByIds(cid, tid);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("openPublicRemoteJudge", isPublicPoolEnabled());
        res.put("allowedMethods", new ArrayList<>(allowed));
        res.put("allowSync", allowed.contains(SYNC));
        res.put("allowPlugin", allowed.contains(PLUGIN));
        res.put("allowCookie", allowed.contains(COOKIE));
        res.put("allowPublic", allowed.contains(PUBLIC));
        return res;
    }

    private static Set<String> parseSet(String raw) {
        Set<String> set = new LinkedHashSet<>();
        if (raw == null || raw.trim().isEmpty()) {
            return set;
        }
        for (String part : raw.split(",")) {
            String token = part.trim().toUpperCase(Locale.ROOT);
            if (ALL_ORDER.contains(token)) {
                set.add(token);
            }
        }
        return set;
    }

    private static String labelOf(String method) {
        if (SYNC.equals(method)) return "外站提交后同步记录";
        if (PLUGIN.equals(method)) return "CDUTETC Kit 插件个人提交";
        if (COOKIE.equals(method)) return "服务端个人 Cookie 提交";
        if (PUBLIC.equals(method)) return "公共账号池提交";
        return method;
    }
}
