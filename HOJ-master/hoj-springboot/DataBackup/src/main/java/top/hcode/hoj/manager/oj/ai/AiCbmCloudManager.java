package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.judge.learning.SemanticClaimStore;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.utils.ShiroUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AiCbmCloudManager {
    public static final int MIN_NON_EMPTY_LINES = 15;
    public static final int DAILY_L2_LIMIT = 8;
    public static final long COOLDOWN_CLOUD_SECONDS = 900L;
    public static final long COOLDOWN_CLEAN_SECONDS = 120L;
    public static final double L2_CONFIDENCE_THRESHOLD = 0.85d;
    public static final int MAX_QUESTION_CHARS = 45;
    private static final int L2_EXTRACT_MAX_TOKENS = 4096;
    private static final int L2_VERIFY_MAX_TOKENS = 4096;
    private static final long L2_TIMEOUT_MS = 25_000L;
    private static final String EXTRACTOR_VERSION = "v2";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DefaultRedisScript<Long> RESERVE_DAILY_L2 = new DefaultRedisScript<>(
            "local n = tonumber(redis.call('GET', KEYS[1]) or '0') " +
            "if n >= tonumber(ARGV[1]) then return 0 end " +
            "if n <= 0 or redis.call('TTL', KEYS[1]) == -1 then " +
            "  redis.call('SET', KEYS[1], math.max(n, 0) + 1, 'EX', 86400) " +
            "else redis.call('INCR', KEYS[1]) end return 1", Long.class);
    private static final DefaultRedisScript<Long> REFUND_DAILY_L2 = new DefaultRedisScript<>(
            "if tonumber(redis.call('GET', KEYS[1]) or '0') > 0 then " +
            "  return redis.call('DECR', KEYS[1]) end return 0", Long.class);

    private static final Set<String> VALID_EVENTS = new HashSet<>(Arrays.asList("SHOWN", "CLICKED", "DISMISSED", "MUTE_TODAY"));
    private static final Pattern PRINTF_PRECISION = Pattern.compile("\\bprintf\\s*\\(\\s*\"[^\"]*%\\.\\d+l?[fge]");
    private static final Pattern MOD_EXPR = Pattern.compile("(?:998244353|1000000007|10\\s*\\^\\s*\\{?9\\}?\\s*\\+\\s*7|10\\s*\\^\\s*\\{?9\\}?\\s*\\+\\s*9|1000000009)");
    private static final Pattern PRECISION_STMT = Pattern.compile("保留\\s*\\d+\\s*位小数|绝对或相对误差(?:不超过|小于)|10\\s*\\^\\s*\\{?-[0-9]+\\}?");
    private static final Pattern LARGE_RANGE = Pattern.compile("10\\s*\\^\\s*\\{?(1[0-8]|9)\\}?|2\\s*\\^\\s*\\{?(3[2-9]|[4-6][0-9])\\}?");
    private static final Pattern LARGE_SIZE_STMT = Pattern.compile("(?:[nNmM]|长度|点数|边数|数据规模)\\s*(?:\\\\le|<=|≤|<|=|达|至|为)?\\s*(?:[125]\\s*(?:\\\\times|\\*|×)?\\s*)?(?:10\\s*\\^\\s*\\{?[5-7]\\}?|100000|200000|500000|1000000)");
    private static final Pattern SUM_OR_PRODUCT_CUE = Pattern.compile("和|总和|乘积|距离|路径长度|方案数|答案可能|sum|product|total");
    private static final Pattern UNDIRECTED_CUE = Pattern.compile("无向图|无向边|双向边|undirected|bidirectional");
    private static final Pattern MULTI_TEST_CUE = Pattern.compile("多组测试|多组数据|\\$T\\$\\s*(?:组|次)|第一行[^。\\n]{0,20}表示(?:测试|数据)?组数");
    private static final Pattern OUTPUT_EXACT_YES_NO = Pattern.compile("输出[^。\\n]{0,25}(`?Yes`?\\s*[/或]\\s*`?No`?|`?YES`?\\s*[/或]\\s*`?NO`?)");
    private static final Pattern SPOILER_WORDS = Pattern.compile(
            "改成|替换为|直接用|应当写|建议改为|动态规划|状态转移|线段树|并查集|Dijkstra|Floyd|Bellman|SPFA|二分查找|二分答案|单调栈|单调队列|前缀和|差分数组|拓扑排序|Kruskal|Prim",
            Pattern.CASE_INSENSITIVE
    );

    @Autowired private JdbcTemplate jdbc;
    @Autowired(required = false) private StringRedisTemplate redis;
    @Autowired private AiAccessGuard access;
    @Autowired private AiProblemContextManager problemContexts;
    @Autowired private AiAssistantManager assistantManager;
    @Autowired private AiSecretStore secrets;
    @Autowired private AiProviderClient provider;
    @Autowired(required = false) private SemanticClaimStore claimStore;
    @Autowired(required = false) private AiCbmPolicyService cbmPolicyService;
    @Autowired(required = false) private AiTraceService traceService;
    @Autowired(required = false) private AiPolicyRegistry policyRegistry;
    @Autowired(required = false) private AiPolicyEngine policyEngine;
    @Autowired private ObjectMapper json;

    public static final class ConstraintItem {
        public String id;
        public String category;
        public String rule;
        public String exact;
        public String prefix;
        public String suffix;
        public String texSnippet;
        public String contextProse;
        public String checkHint;
        public String meta;
    }

    static final class CloudMatch {
        String constraintId;
        String category;
        String tier;
        double confidence;
        int evidenceLine;
        String checkQuestion;
        Map<String, String> anchor;
    }

    protected String uid() {
        if (ShiroUtils.getProfile() == null) {
            throw new ObjectiveException(401, "请先登录");
        }
        return ShiroUtils.getProfile().getUid();
    }

    public Map<String, Object> check(AiDTO.CbmCheck dto) {
        String uid = uid();
        try (AiTraceContext.Scope ignored = AiTraceContext.open("CBM", uid)) {
            if (policyEngine != null) {
                PolicyDecision decision = policyEngine.evaluate(
                        new PolicyRequest().setScene("CBM").setUid(uid).setEnforceContestFence(true));
                if (decision.isDeny()) {
                    if ("CONTEST_ACTIVE".equals(decision.ruleCode) || "CONTEST_CHECK_FAILED".equals(decision.ruleCode)) {
                        return blockedResult();
                    }
                    throw new ObjectiveException(decision.httpStatus, decision.reason);
                }
            } else {
                access.requireActiveUser(uid);
                if (access.contestBlocked(uid)) {
                    if (traceService != null) traceService.recordGuard(uid, "CBM", "DENY", "CONTEST_ACTIVE", "HTTP_403");
                    return blockedResult();
                }
            }
            return doCheck(uid, dto);
        }
    }

    private Map<String, Object> doCheck(String uid, AiDTO.CbmCheck dto) {
        if (dto == null || dto.getReference() == null || dto.getReference().getContestId() != null
                || dto.getReference().getRunId() != null || !"PROGRAMMING".equals(dto.getReference().getKind())) {
            throw new ObjectiveException(403, "题面云朵仅适用于非比赛公开编程题");
        }

        AiProblemContextManager.Context context;
        try {
            context = problemContexts.publicCbm(uid, dto.getReference());
        } catch (ObjectiveException e) {
            if (e.getStatus() == 403 && access.contestBlocked(uid)) {
                return blockedResult();
            }
            throw e;
        }
        if (context == null || context.problemId == null) {
            return emptyResult(null, null, "NO_PROBLEM");
        }

        AiCbmPolicyService.Policy policy = resolvePolicy(uid);
        if (policy.mutedToday) {
            Map<String, Object> muted = emptyResult(context.problemId, context.fingerprint, "MUTED_TODAY");
            muted.put("cbmPolicy", policy.toMap());
            return muted;
        }

        String rawCode = dto.getCode() == null ? "" : dto.getCode();
        if (rawCode.length() > 32000) {
            rawCode = rawCode.substring(0, 32000);
        }
        if (countNonEmptyLines(rawCode) < MIN_NON_EMPTY_LINES) {
            Map<String, Object> res = emptyResult(context.problemId, context.fingerprint, "SHORT_CODE");
            res.put("cbmPolicy", policy.toMap());
            return res;
        }

        String language = dto.getLanguage() == null ? "" : dto.getLanguage().trim();
        String serverCodeHash = sha256(language + "\n" + rawCode.trim());
        String cooldownKey = "ai:cbm:cooldown:" + uid + ":" + context.problemId;
        String prevHash = readRedis(cooldownKey);
        if (serverCodeHash.equals(prevHash)) {
            Map<String, Object> res = emptyResult(context.problemId, context.fingerprint, "UNCHANGED_CODE");
            res.put("cbmPolicy", policy.toMap());
            return res;
        }
        if (prevHash != null) {
            Map<String, Object> res = emptyResult(context.problemId, context.fingerprint, "COOLDOWN");
            res.put("cbmPolicy", policy.toMap());
            return res;
        }

        List<String> activeClaimTitles = loadActiveClaimTitles(uid);
        List<ConstraintItem> cached = readCachedConstraints(context);
        List<ConstraintItem> constraints = cached != null ? cached : extractDeterministicConstraints(context.material);
        CloudMatch match = verifyDeterministic(language, rawCode, dto.getVerdict(), constraints, activeClaimTitles);
        boolean usedL2 = false;
        if (match == null) {
            boolean enrichedCompleted = false;
            if (cached == null && constraints.size() < 2 && assistantManager != null && !access.contestBlocked(uid)) {
                List<ConstraintItem> enriched = enrichConstraintsWithLlm(uid, context, constraints);
                if (!access.contestBlocked(uid) && enriched != null) {
                    constraints = enriched;
                    enrichedCompleted = true;
                }
            }
            if (cached == null && (constraints.size() >= 2 || enrichedCompleted)) {
                persistCachedConstraints(context, constraints);
            }
            if (!constraints.isEmpty()) {
                match = verifyWithLlm(uid, context, language, rawCode, constraints, activeClaimTitles);
                if (access.contestBlocked(uid)) {
                    return blockedResult();
                }
                usedL2 = match != null;
            }
        } else if (cached == null && constraints.size() >= 2) {
            persistCachedConstraints(context, constraints);
        }

        long ttl = (match != null || usedL2) ? policy.cooldownSeconds : COOLDOWN_CLEAN_SECONDS;
        writeRedis(cooldownKey, serverCodeHash, ttl);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eligible", true);
        result.put("blocked", false);
        result.put("problemId", context.problemId);
        result.put("problemFingerprint", context.fingerprint);
        result.put("cbmPolicy", policy.toMap());
        if (match != null) {
            Map<String, Object> cloud = new LinkedHashMap<>();
            cloud.put("constraintId", match.constraintId);
            cloud.put("category", match.category);
            cloud.put("tier", match.tier);
            cloud.put("confidence", match.confidence);
            cloud.put("evidenceLine", match.evidenceLine);
            cloud.put("checkQuestion", match.checkQuestion);
            cloud.put("anchor", match.anchor);
            result.put("clouds", Collections.singletonList(cloud));
        } else {
            result.put("clouds", Collections.emptyList());
        }
        return result;
    }

    public Map<String, Object> recordFeedback(AiDTO.ProactiveFeedback dto) {
        String uid = uid();
        access.requireNonContestSilent(uid);
        if (dto == null || dto.getPid() == null || dto.getPid() <= 0
                || dto.getProblemFingerprint() == null || !dto.getProblemFingerprint().matches("[a-f0-9]{64}")
                || dto.getConstraintId() == null || dto.getConstraintId().trim().isEmpty() || dto.getConstraintId().trim().length() > 32
                || dto.getCategory() == null || dto.getCategory().trim().isEmpty() || dto.getCategory().trim().length() > 32
                || dto.getEventType() == null || !VALID_EVENTS.contains(dto.getEventType().trim())) {
            throw new ObjectiveException(400, "主动提示反馈参数无效");
        }
        String eventType = dto.getEventType().trim();
        if ("MUTE_TODAY".equals(eventType) && cbmPolicyService != null) {
            cbmPolicyService.muteToday(uid);
        }
        jdbc.update(
                "INSERT INTO ai_proactive_hint_event(uid, pid, problem_fingerprint, constraint_id, category, event_type) VALUES(?,?,?,?,?,?)",
                uid,
                dto.getPid(),
                dto.getProblemFingerprint(),
                dto.getConstraintId().trim(),
                dto.getCategory().trim(),
                eventType
        );
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("recorded", true);
        res.put("cbmPolicy", resolvePolicy(uid).toMap());
        return res;
    }

    private List<ConstraintItem> readCachedConstraints(AiProblemContextManager.Context context) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT constraints_json FROM ai_problem_constraint_cache WHERE pid=? AND problem_fingerprint=? AND extractor_version=?",
                context.problemId, context.fingerprint, EXTRACTOR_VERSION
        );
        if (!rows.isEmpty()) {
            Object raw = rows.get(0).get("constraints_json");
            if (raw instanceof String && !((String) raw).trim().isEmpty()) {
                try {
                    return json.readValue((String) raw, new TypeReference<List<ConstraintItem>>() {});
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private void persistCachedConstraints(AiProblemContextManager.Context context, List<ConstraintItem> items) {
        try {
            String encoded = json.writeValueAsString(items);
            jdbc.update(
                    "INSERT INTO ai_problem_constraint_cache(pid, problem_fingerprint, extractor_version, constraints_json) "
                            + "VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE constraints_json=VALUES(constraints_json)",
                    context.problemId, context.fingerprint, EXTRACTOR_VERSION, encoded
            );
        } catch (Exception ignored) {
        }
    }

    static List<ConstraintItem> extractDeterministicConstraints(Map<String, Object> material) {
        List<ConstraintItem> items = new ArrayList<>();
        if (material == null) return items;
        StringBuilder combined = new StringBuilder();
        for (String key : Arrays.asList("stem", "input", "output", "hint")) {
            Object val = material.get(key);
            if (val != null && !String.valueOf(val).trim().isEmpty()) {
                if (combined.length() > 0) combined.append('\n');
                combined.append(String.valueOf(val));
            }
        }
        String text = combined.toString();
        if (text.trim().isEmpty()) return items;

        int seq = 1;
        Matcher modMatcher = MOD_EXPR.matcher(text);
        if (modMatcher.find()) {
            String hit = modMatcher.group();
            String normMod = hit.contains("998244353") ? "998244353" : (hit.contains("9") && hit.endsWith("9") ? "1000000009" : "1000000007");
            ConstraintItem item = buildAnchorItem("c" + (seq++), "MODULO",
                    "结果需要对 " + normMod + " 取模", text, modMatcher.start(), modMatcher.end(),
                    "检查代码是否按要求对 " + normMod + " 取模");
            item.meta = normMod;
            items.add(item);
        }

        Matcher rangeMatcher = LARGE_RANGE.matcher(text);
        while (rangeMatcher.find()) {
            int start = rangeMatcher.start();
            int end = rangeMatcher.end();
            int exp = parseExponent(rangeMatcher.group(1), rangeMatcher.group(2));
            String window = slice(text, start - 28, end + 32);
            boolean highRisk = exp >= 10 || SUM_OR_PRODUCT_CUE.matcher(text).find();
            if (highRisk) {
                ConstraintItem item = buildAnchorItem("c" + (seq++), "DATA_RANGE_OVERFLOW",
                        "数据范围或累加值可能超过 32 位整型上限", text, start, end,
                        "确认相关变量与累加值是否需要使用 64 位整数");
                item.meta = window;
                items.add(item);
                break;
            }
        }

        Matcher graphMatcher = UNDIRECTED_CUE.matcher(text);
        if (graphMatcher.find()) {
            items.add(buildAnchorItem("c" + (seq++), "GRAPH_DIRECTION",
                    "题目描述的是无向图/双向边", text, graphMatcher.start(), graphMatcher.end(),
                    "确认每条边是否在两个方向都建立了邻接关系"));
        }

        Matcher multiMatcher = MULTI_TEST_CUE.matcher(text);
        if (multiMatcher.find()) {
            items.add(buildAnchorItem("c" + (seq++), "MULTI_TEST",
                    "单组输入包含多组测试数据", text, multiMatcher.start(), multiMatcher.end(),
                    "检查每组测试数据开始前状态与容器是否清空"));
        }

        Matcher precisionMatcher = PRECISION_STMT.matcher(text);
        if (precisionMatcher.find()) {
            items.add(buildAnchorItem("c" + (seq++), "PRECISION",
                    "浮点输出有特定精度要求", text, precisionMatcher.start(), precisionMatcher.end(),
                    "确认浮点输出是否显式固定小数位数"));
        }

        Matcher yesNoMatcher = OUTPUT_EXACT_YES_NO.matcher(text);
        if (yesNoMatcher.find()) {
            String snippet = yesNoMatcher.group(1);
            ConstraintItem item = buildAnchorItem("c" + (seq++), "OUTPUT_FORMAT",
                    "输出大小写需严格匹配 " + snippet, text, yesNoMatcher.start(1), yesNoMatcher.end(1),
                    "核对输出字符串的大小写是否与题面一致");
            item.meta = snippet != null && snippet.contains("Yes") ? "TitleCase" : "UpperCase";
            items.add(item);
        }

        Matcher sizeMatcher = LARGE_SIZE_STMT.matcher(text);
        if (sizeMatcher.find()) {
            String matched = sizeMatcher.group();
            boolean ultraLarge = matched.contains("10^6") || matched.contains("10^{6}") || matched.contains("1000000")
                    || matched.contains("10^7") || matched.contains("10^{7}");
            ConstraintItem item = buildAnchorItem("c" + (seq++), "COMPLEXITY_RISK",
                    "数据规模较大，需控制时间复杂度", text, sizeMatcher.start(), sizeMatcher.end(),
                    "确认循环嵌套深度是否匹配当前数据规模");
            item.meta = ultraLarge ? "N>=1e6" : "N>=1e5";
            items.add(item);
        }

        return items;
    }

    static CloudMatch verifyDeterministic(String language, String rawCode, List<ConstraintItem> constraints) {
        return verifyDeterministic(language, rawCode, null, constraints, Collections.<String>emptyList());
    }

    static CloudMatch verifyDeterministic(String language, String rawCode, String verdict,
                                            List<ConstraintItem> constraints, List<String> activeClaimTitles) {
        if (constraints == null || constraints.isEmpty() || rawCode == null) return null;
        String noComments = stripCommentsKeepStrings(rawCode);
        String stripped = stripStringsAndComments(rawCode);
        boolean isCpp = isCppOrC(language);
        boolean isTle = "1".equals(verdict) || "TLE".equalsIgnoreCase(verdict);
        List<CloudMatch> candidates = new ArrayList<>();

        for (ConstraintItem c : constraints) {
            if ("MODULO".equals(c.category)) {
                String expectedMod = c.meta != null ? c.meta : "1000000007";
                boolean hasModOp = stripped.contains("%") || stripped.toLowerCase(Locale.ROOT).contains("mod");
                boolean hasExpectedMod = stripped.contains(expectedMod)
                        || ("1000000007".equals(expectedMod) && stripped.matches("(?s).*1e9\\s*\\+\\s*7.*"));
                String wrongMod = null;
                for (String candidateMod : Arrays.asList("998244353", "1000000007", "1000000009")) {
                    if (expectedMod.equals(candidateMod)) continue;
                    if (stripped.contains(candidateMod)
                            || ("1000000007".equals(candidateMod) && stripped.matches("(?s).*1e9\\s*\\+\\s*7.*"))) {
                        wrongMod = candidateMod;
                        break;
                    }
                }
                if (wrongMod != null && !hasExpectedMod) {
                    candidates.add(buildL0Match(c, 0.96d, findLine(noComments, wrongMod),
                            "题面模数是 " + expectedMod + "，代码里的取模常数是否写成了 " + wrongMod + "？"));
                } else if (!hasModOp) {
                    candidates.add(buildL0Match(c, 0.92d, lastNonEmptyLine(noComments),
                            "题面要求对 " + expectedMod + " 取模，是否遗漏了取模操作？"));
                }
            } else if ("DATA_RANGE_OVERFLOW".equals(c.category) && isCpp) {
                boolean hasWideInt = Pattern.compile("#define\\s+int\\s+long\\s+long|\\blong\\s+long\\b|\\bint64_t\\b|\\buint64_t\\b|__int128")
                        .matcher(stripped).find();
                boolean hasIntVars = Pattern.compile("\\bint\\b(?!\\s+main\\s*\\()").matcher(stripped).find();
                if (!hasWideInt && hasIntVars) {
                    candidates.add(buildL0Match(c, 0.91d, findLineRegex(stripped, "\\bint\\b(?!\\s+main\\s*\\()"),
                            "题面数据规模或累加结果较大，使用 int 会不会发生溢出？"));
                }
            } else if ("GRAPH_DIRECTION".equals(c.category) && isCpp) {
                Matcher pushM = Pattern.compile("\\b([A-Za-z_]\\w*)\\s*\\[\\s*([A-Za-z_]\\w*)\\s*\\]\\s*\\.\\s*(?:push_back|emplace_back)\\s*\\(\\s*([A-Za-z_]\\w*)").matcher(stripped);
                if (pushM.find()) {
                    String gName = pushM.group(1), u = pushM.group(2), v = pushM.group(3);
                    if (!u.equals(v)) {
                        String revRegex = "\\b" + Pattern.quote(gName) + "\\s*\\[\\s*" + Pattern.quote(v) + "\\s*\\]\\s*\\.\\s*(?:push_back|emplace_back)\\s*\\(\\s*" + Pattern.quote(u);
                        if (!Pattern.compile(revRegex).matcher(stripped).find()) {
                            candidates.add(buildL0Match(c, 0.92d, lineNumberAt(stripped, pushM.start()),
                                    "题面是无向图，建边时这里是不是只连了单向边？"));
                        }
                    }
                }
                Matcher addEdgeM = Pattern.compile("\\b(add(?:Edge)?)\\s*\\(\\s*([A-Za-z_]\\w*)\\s*,\\s*([A-Za-z_]\\w*)").matcher(stripped);
                if (addEdgeM.find()) {
                    String fn = addEdgeM.group(1), u = addEdgeM.group(2), v = addEdgeM.group(3);
                    if (!u.equals(v)) {
                        String revCall = "\\b" + Pattern.quote(fn) + "\\s*\\(\\s*" + Pattern.quote(v) + "\\s*,\\s*" + Pattern.quote(u);
                        if (!Pattern.compile(revCall).matcher(stripped).find()) {
                            candidates.add(buildL0Match(c, 0.90d, lineNumberAt(stripped, addEdgeM.start()),
                                    "题面描述的是无向图，加边函数这里是否需要双向连边？"));
                        }
                    }
                }
            } else if ("MULTI_TEST".equals(c.category) && isCpp) {
                Matcher loopM = Pattern.compile("while\\s*\\(\\s*[Tt]\\s*--\\s*\\)|for\\s*\\([^)]*;\\s*[Tt]\\s*--|for\\s*\\([^)]*tc").matcher(stripped);
                if (loopM.find()) {
                    boolean hasGlobalContainer = Pattern.compile("\\b(?:vector|set|map|queue|stack)\\s*<[^>]+>\\s+[A-Za-z_]\\w*\\s*\\[").matcher(stripped).find()
                            || Pattern.compile("\\b(?:bool|int|long\\s+long)\\s+(?:vis|used|dp|dist)\\s*\\[").matcher(stripped).find();
                    boolean hasClear = Pattern.compile("\\.clear\\s*\\(|\\.assign\\s*\\(|\\bmemset\\s*\\(|\\bfill\\s*\\(").matcher(stripped).find();
                    if (hasGlobalContainer && !hasClear) {
                        candidates.add(buildL0Match(c, 0.90d, lineNumberAt(stripped, loopM.start()),
                                "题面包含多组测试数据，全局容器/标记在每组开始前清零了吗？"));
                    }
                }
            } else if ("PRECISION".equals(c.category) && isCpp) {
                boolean hasCout = stripped.contains("cout");
                boolean hasFixed = stripped.contains("fixed") && stripped.contains("setprecision");
                boolean hasPrintfPrecision = PRINTF_PRECISION.matcher(noComments).find();
                if (hasCout && !hasFixed && !hasPrintfPrecision) {
                    candidates.add(buildL0Match(c, 0.93d, findLine(stripped, "cout"),
                            "题面对小数精度有要求，当前 cout 默认输出位数够用吗？"));
                }
            } else if ("OUTPUT_FORMAT".equals(c.category)) {
                if ("TitleCase".equals(c.meta) && noComments.contains("\"YES\"") && !noComments.contains("\"Yes\"")) {
                    candidates.add(buildL0Match(c, 0.94d, findLine(noComments, "\"YES\""),
                            "题面要求输出 Yes/No，代码里输出全大写 YES 是否符合格式？"));
                }
                if ("UpperCase".equals(c.meta) && noComments.contains("\"Yes\"") && !noComments.contains("\"YES\"")) {
                    candidates.add(buildL0Match(c, 0.94d, findLine(noComments, "\"Yes\""),
                            "题面要求输出 YES/NO，代码里输出首字母大写 Yes 是否符合格式？"));
                }
            } else if ("COMPLEXITY_RISK".equals(c.category) && isCpp) {
                int loopDepth = estimateMaxLoopDepth(stripped);
                boolean nestedHit = (isTle && loopDepth >= 2)
                        || loopDepth >= 3
                        || ("N>=1e6".equals(c.meta) && loopDepth >= 2);
                if (nestedHit) {
                    String q = isTle
                            ? "本题数据规模较大，超时代码的嵌套循环复杂度是否超标？"
                            : "题面数据规模达 10^5 以上，这里的嵌套循环会不会超时？";
                    candidates.add(buildL0Match(c, isTle ? 0.94d : 0.89d, findLoopLine(stripped), q));
                }
            }
        }

        if (candidates.isEmpty()) return null;

        CloudMatch best = null;
        double bestScore = -1.0d;
        for (CloudMatch m : candidates) {
            double score = m.confidence;
            if (isTle && "COMPLEXITY_RISK".equals(m.category)) {
                score += 0.08d;
            }
            String matchedTitle = findMatchingClaimTitle(m.category, activeClaimTitles);
            if (matchedTitle != null) {
                score += 0.15d;
                String shortTitle = truncate(matchedTitle.replaceAll("\\s+", " ").trim(), 16);
                String recurringQ = sanitizeQuestion("你之前在「" + shortTitle + "」踩过坑，这里是否再次遗漏？");
                if (recurringQ == null) {
                    recurringQ = sanitizeQuestion("曾记录同类易错点，" + m.checkQuestion);
                }
                if (recurringQ != null) {
                    m.category = "RECURRING_MISTAKE";
                    m.checkQuestion = recurringQ;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        return best;
    }

    private List<ConstraintItem> enrichConstraintsWithLlm(String uid, AiProblemContextManager.Context context, List<ConstraintItem> base) {
        Map<String, Object> row = assistantManager.setting(uid);
        if (row == null) return null;
        String counterKey = dailyKey(uid);
        if (dailyL2Count(counterKey) >= effectiveDailyL2Limit()) return null;
        boolean quotaConsumed = false;
        boolean l2Counted = false;
        boolean upstreamDone = false;
        try {
            if (access.contestBlocked(uid)) return null;
            String baseUrl = (String) row.get("base_url");
            String model = (String) row.get("model");
            String key = secrets.decrypt(AiAssistantManager.secretOwner(row, uid), baseUrl, model, (String) row.get("key_ciphertext"));
            List<Map<String, String>> messages = buildExtractionMessages(context.material);
            if (!incrementDailyL2Count(counterKey)) return null;
            l2Counted = true;
            quotaConsumed = assistantManager.consumeSharedQuota(uid, row);
            AiProviderClient.Completion comp = provider.tutor(baseUrl, model, key, messages, L2_EXTRACT_MAX_TOKENS, System.currentTimeMillis() + L2_TIMEOUT_MS);
            upstreamDone = true;
            if (access.contestBlocked(uid)) return null;
            List<ConstraintItem> parsed = parseConstraintItems(comp.content, context.material, base.size());
            if (parsed.isEmpty()) return new ArrayList<>(base);
            List<ConstraintItem> merged = new ArrayList<>(base);
            merged.addAll(parsed);
            return merged;
        } catch (ObjectiveException e) {
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (l2Counted && !upstreamDone) {
                decrementDailyL2Count(counterKey);
            }
            if (quotaConsumed && !upstreamDone) {
                assistantManager.refundSharedQuota(uid, true);
            }
        }
    }

    private CloudMatch verifyWithLlm(String uid, AiProblemContextManager.Context context, String language, String rawCode,
                                      List<ConstraintItem> constraints, List<String> activeClaimTitles) {
        if (assistantManager == null) return null;
        Map<String, Object> row = assistantManager.setting(uid);
        if (row == null) return null;
        if (access.contestBlocked(uid)) return null;
        String counterKey = dailyKey(uid);
        if (dailyL2Count(counterKey) >= effectiveDailyL2Limit()) {
            return maybeDegradeToL0(uid, constraints, "DEGRADE_L0_QUOTA");
        }

        boolean quotaConsumed = false;
        boolean l2Counted = false;
        boolean upstreamDone = false;
        try {
            String baseUrl = (String) row.get("base_url");
            String model = (String) row.get("model");
            String key = secrets.decrypt(AiAssistantManager.secretOwner(row, uid), baseUrl, model, (String) row.get("key_ciphertext"));
            List<Map<String, String>> messages = buildVerificationMessages(language, rawCode, constraints, activeClaimTitles);
            if (!incrementDailyL2Count(counterKey)) {
                return maybeDegradeToL0(uid, constraints, "DEGRADE_L0_QUOTA");
            }
            l2Counted = true;
            quotaConsumed = assistantManager.consumeSharedQuota(uid, row);
            AiProviderClient.Completion comp = provider.tutor(baseUrl, model, key, messages, L2_VERIFY_MAX_TOKENS, System.currentTimeMillis() + L2_TIMEOUT_MS);
            upstreamDone = true;
            if (access.contestBlocked(uid)) {
                return null;
            }
            return parseL2Verification(comp.content, constraints, activeClaimTitles);
        } catch (ObjectiveException e) {
            if (e.getStatus() == 429) {
                return maybeDegradeToL0(uid, constraints, "DEGRADE_L0_QUOTA");
            }
            if (e.getStatus() == 502 || e.getStatus() == 503 || e.getStatus() == 504) {
                return maybeDegradeToL0(uid, constraints, "DEGRADE_L0_TIMEOUT");
            }
            return null;
        } catch (Exception e) {
            return maybeDegradeToL0(uid, constraints, "DEGRADE_L0_TIMEOUT");
        } finally {
            if (l2Counted && !upstreamDone) {
                decrementDailyL2Count(counterKey);
            }
            if (quotaConsumed && !upstreamDone) {
                assistantManager.refundSharedQuota(uid, true);
            }
        }
    }

    private CloudMatch maybeDegradeToL0(String uid, List<ConstraintItem> constraints, String ruleCode) {
        if (policyRegistry == null || !policyRegistry.isFallbackToL0Enabled()) {
            return null;
        }
        CloudMatch fallback = buildL0FallbackMatch(constraints);
        if (fallback != null && traceService != null) {
            traceService.recordGuard(uid, "CBM", "DEGRADE", ruleCode, "DEGRADED");
        }
        return fallback;
    }

    static CloudMatch buildL0FallbackMatch(List<ConstraintItem> constraints) {
        if (constraints == null || constraints.isEmpty()) {
            return null;
        }
        for (ConstraintItem item : constraints) {
            if (item == null) continue;
            String rawQ = item.checkHint != null && !item.checkHint.trim().isEmpty()
                    ? item.checkHint.trim()
                    : (item.rule != null ? "请核对：" + item.rule.trim() : null);
            String sanitized = sanitizeQuestion(rawQ);
            if (sanitized != null) {
                return buildL0Match(item, 0.70d, 1, sanitized);
            }
        }
        return null;
    }

    private int effectiveDailyL2Limit() {
        return policyRegistry != null ? policyRegistry.cbmUserDailyLimit() : DAILY_L2_LIMIT;
    }

    private List<Map<String, String>> buildExtractionMessages(Map<String, Object> material) {
        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("role", "system");
        sys.put("content", "你是算法题面约束提取器。从题面（非代码）提取最容易被学生读错或漏掉的显式约束（数据范围、模数、图向性、多测清空、边界条件、0/1下标、输出格式），最多 6 条。"
                + "只输出 JSON 数组，每项字段为 category, rule, exact, texSnippet, contextProse, checkHint。"
                + "其中 exact 必须逐字复制题面中的原词/短句（或不含$的TeX内容放入texSnippet），不得编造。");
        Map<String, Object> compact = new LinkedHashMap<>();
        compact.put("stem", truncate(String.valueOf(material.getOrDefault("stem", "")), 2200));
        compact.put("input", truncate(String.valueOf(material.getOrDefault("input", "")), 800));
        compact.put("output", truncate(String.valueOf(material.getOrDefault("output", "")), 800));
        compact.put("hint", truncate(String.valueOf(material.getOrDefault("hint", "")), 600));
        String body;
        try { body = json.writeValueAsString(compact); } catch (Exception e) { body = "{}"; }
        Map<String, String> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", body);
        return Arrays.asList(sys, user);
    }

    private List<ConstraintItem> parseConstraintItems(String content, Map<String, Object> material, int existingCount) {
        String extractedJson = extractJsonSegment(content, true);
        if (extractedJson == null) return Collections.emptyList();
        String fullText = String.valueOf(material.getOrDefault("stem", "")) + "\n"
                + String.valueOf(material.getOrDefault("input", "")) + "\n"
                + String.valueOf(material.getOrDefault("output", "")) + "\n"
                + String.valueOf(material.getOrDefault("hint", ""));
        try {
            JsonNode arr = json.readTree(extractedJson);
            if (!arr.isArray()) return Collections.emptyList();
            List<ConstraintItem> out = new ArrayList<>();
            int idx = existingCount + 1;
            for (JsonNode node : arr) {
                if (out.size() >= 6) break;
                String exact = node.path("exact").asText("").trim();
                String tex = node.path("texSnippet").asText("").trim();
                String rule = node.path("rule").asText("").trim();
                if (rule.isEmpty() || (exact.isEmpty() && tex.isEmpty())) continue;
                ConstraintItem item = new ConstraintItem();
                item.id = "c" + (idx++);
                item.category = sanitizeCategory(node.path("category").asText("STATEMENT"));
                item.rule = truncate(rule, 80);
                item.exact = truncate(exact, 80);
                item.texSnippet = truncate(tex, 80);
                item.contextProse = truncate(node.path("contextProse").asText("").trim(), 80);
                item.checkHint = truncate(node.path("checkHint").asText("").trim(), 80);
                int pos = !exact.isEmpty() ? fullText.indexOf(exact) : -1;
                if (pos >= 0) {
                    item.prefix = slice(fullText, pos - 16, pos);
                    item.suffix = slice(fullText, pos + exact.length(), pos + exact.length() + 16);
                } else {
                    item.prefix = "";
                    item.suffix = "";
                }
                out.add(item);
            }
            return out;
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private List<Map<String, String>> buildVerificationMessages(String language, String rawCode,
                                                              List<ConstraintItem> constraints, List<String> activeClaimTitles) {
        Map<String, String> sys = new LinkedHashMap<>();
        sys.put("role", "system");
        sys.put("content", "你是严格的算法题题意核对助手。只检查学生代码是否明确违背题面中的某条显式约束。"
                + "不要猜测普通算法逻辑错误，只有具备明确代码行证据（confidence >= 0.85）才报告 matched=true；不确定一律返回 {\"matched\":false}。"
                + "若用户提供了 unresolvedMistakes（近期未毕业错因），当违背与某条未毕业错因一致时优先核对并设 recurring=true。"
                + "当 matched=true 时，checkQuestion 必须是 <= 45 个汉字的非剧透反问句（以问号结尾），禁止包含代码片段、修复代码或算法名称。"
                + "只输出单个 JSON 对象：{\"matched\":boolean,\"constraintId\":string,\"confidence\":number,\"evidenceLine\":number,\"recurring\":boolean,\"checkQuestion\":string}。");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("language", language);
        payload.put("constraints", constraints);
        if (activeClaimTitles != null && !activeClaimTitles.isEmpty()) {
            payload.put("unresolvedMistakes", activeClaimTitles);
        }
        payload.put("numberedCode", numberLines(truncate(rawCode, 6000)));
        String body;
        try { body = json.writeValueAsString(payload); } catch (Exception e) { body = "{}"; }
        Map<String, String> user = new LinkedHashMap<>();
        user.put("role", "user");
        user.put("content", body);
        return Arrays.asList(sys, user);
    }

    CloudMatch parseL2Verification(String content, List<ConstraintItem> constraints) {
        return parseL2Verification(content, constraints, Collections.<String>emptyList());
    }

    CloudMatch parseL2Verification(String content, List<ConstraintItem> constraints, List<String> activeClaimTitles) {
        String objJson = extractJsonSegment(content, false);
        if (objJson == null) return null;
        try {
            JsonNode root = json.readTree(objJson);
            if (!root.path("matched").asBoolean(false)) return null;
            double confidence = root.path("confidence").asDouble(0.0d);
            if (confidence < L2_CONFIDENCE_THRESHOLD) return null;
            String cid = root.path("constraintId").asText("").trim();
            ConstraintItem target = null;
            for (ConstraintItem item : constraints) {
                if (cid.equals(item.id)) {
                    target = item;
                    break;
                }
            }
            if (target == null) return null;
            String q = sanitizeQuestion(root.path("checkQuestion").asText(""));
            if (q == null) return null;

            CloudMatch match = new CloudMatch();
            match.constraintId = target.id;
            boolean recurring = root.path("recurring").asBoolean(false)
                    && activeClaimTitles != null && !activeClaimTitles.isEmpty();
            match.category = recurring ? "RECURRING_MISTAKE" : target.category;
            match.tier = "L2";
            match.confidence = Math.min(1.0d, confidence);
            match.evidenceLine = Math.max(1, root.path("evidenceLine").asInt(1));
            match.checkQuestion = q;
            match.anchor = anchorMap(target);
            return match;
        } catch (Exception ignored) {
            return null;
        }
    }

    static String sanitizeQuestion(String raw) {
        if (raw == null) return null;
        String q = raw.replaceAll("[\\r\\n]+", " ").trim();
        if (q.isEmpty() || q.contains("```")) return null;
        if (SPOILER_WORDS.matcher(q).find()) return null;
        if (q.length() > MAX_QUESTION_CHARS) return null;
        if (!q.endsWith("？") && !q.endsWith("?")) {
            if (q.length() >= MAX_QUESTION_CHARS) return null;
            q = q + "？";
        }
        return q;
    }

    private int dailyL2Count(String key) {
        if (redis == null) return 0;
        try {
            String raw = redis.opsForValue().get(key);
            return raw == null ? 0 : Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return effectiveDailyL2Limit();
        }
    }

    private boolean incrementDailyL2Count(String key) {
        if (redis == null) return true;
        int limit = effectiveDailyL2Limit();
        if (limit <= 0) return false;
        try {
            return Long.valueOf(1).equals(redis.execute(RESERVE_DAILY_L2,
                    Collections.singletonList(key), Integer.toString(limit)));
        } catch (Exception e) {
            return false;
        }
    }

    private void decrementDailyL2Count(String key) {
        if (redis == null) return;
        try {
            redis.execute(REFUND_DAILY_L2, Collections.singletonList(key));
        } catch (Exception ignored) {
        }
    }

    private String dailyKey(String uid) {
        String day = LocalDate.now(SHANGHAI).format(DateTimeFormatter.BASIC_ISO_DATE);
        return "ai:cbm:daily:" + uid + ":" + day;
    }

    private String readRedis(String key) {
        if (redis == null) return null;
        try { return redis.opsForValue().get(key); } catch (Exception e) { return null; }
    }

    private void writeRedis(String key, String value, long ttlSeconds) {
        if (redis == null) return;
        try { redis.opsForValue().set(key, value, ttlSeconds, TimeUnit.SECONDS); } catch (Exception ignored) {}
    }

    private static ConstraintItem buildAnchorItem(String id, String category, String rule, String fullText, int start, int end, String checkHint) {
        ConstraintItem item = new ConstraintItem();
        item.id = id;
        item.category = category;
        item.rule = rule;
        item.exact = slice(fullText, start, end);
        item.prefix = slice(fullText, start - 16, start);
        item.suffix = slice(fullText, end, end + 16);
        item.texSnippet = findSurroundingTex(fullText, start, end);
        item.contextProse = extractProseAround(fullText, start, end);
        item.checkHint = checkHint;
        return item;
    }

    private static String findSurroundingTex(String text, int start, int end) {
        int left = text.lastIndexOf('$', start);
        int right = text.indexOf('$', end);
        if (left >= 0 && right > left && (right - left) <= 80) {
            String inner = text.substring(left, right + 1).replaceAll("^\\$+|\\$+$", "").trim();
            if (!inner.contains("\n") && !inner.isEmpty()) return inner;
        }
        return "";
    }

    private static String extractProseAround(String text, int start, int end) {
        String window = slice(text, start - 30, end + 30)
                .replaceAll("\\$\\$?[^$]*\\$\\$?", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return truncate(window, 40);
    }

    private static CloudMatch buildL0Match(ConstraintItem c, double conf, int line, String q) {
        CloudMatch m = new CloudMatch();
        m.constraintId = c.id;
        m.category = c.category;
        m.tier = "L0";
        m.confidence = conf;
        m.evidenceLine = Math.max(1, line);
        m.checkQuestion = q;
        m.anchor = anchorMap(c);
        return m;
    }

    private static Map<String, String> anchorMap(ConstraintItem c) {
        Map<String, String> anchor = new LinkedHashMap<>();
        anchor.put("exact", nullToEmpty(c.exact));
        anchor.put("prefix", nullToEmpty(c.prefix));
        anchor.put("suffix", nullToEmpty(c.suffix));
        anchor.put("texSnippet", nullToEmpty(c.texSnippet));
        anchor.put("contextProse", nullToEmpty(c.contextProse));
        return anchor;
    }

    private static Map<String, Object> blockedResult() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("eligible", false);
        r.put("blocked", true);
        r.put("clouds", Collections.emptyList());
        return r;
    }

    private static Map<String, Object> emptyResult(Long pid, String fp, String reason) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("eligible", false);
        r.put("blocked", false);
        if (pid != null) r.put("problemId", pid);
        if (fp != null) r.put("problemFingerprint", fp);
        if (reason != null) r.put("reason", reason);
        r.put("clouds", Collections.emptyList());
        return r;
    }

    private static String extractJsonSegment(String content, boolean arrayExpected) {
        if (content == null) return null;
        char open = arrayExpected ? '[' : '{';
        char close = arrayExpected ? ']' : '}';
        int start = content.indexOf(open);
        int end = content.lastIndexOf(close);
        if (start < 0 || end <= start) return null;
        return content.substring(start, end + 1);
    }

    private static String sanitizeCategory(String raw) {
        String c = raw == null ? "STATEMENT" : raw.trim().toUpperCase(Locale.ROOT);
        if (!c.matches("[A-Z0-9_]{2,32}")) return "STATEMENT";
        return c;
    }

    private static boolean isCppOrC(String language) {
        if (language == null || language.trim().isEmpty()) return true;
        String lower = language.toLowerCase(Locale.ROOT);
        return lower.contains("c++") || lower.contains("g++") || lower.contains("gcc")
                || lower.contains("clang") || lower.equals("c");
    }

    static String stripCommentsKeepStrings(String src) {
        if (src == null) return "";
        Matcher m = Pattern.compile("/\\*[\\s\\S]*?\\*/").matcher(src);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String block = m.group();
            StringBuilder preserved = new StringBuilder(block.length());
            for (int i = 0; i < block.length(); i++) {
                preserved.append(block.charAt(i) == '\n' ? '\n' : ' ');
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(preserved.toString()));
        }
        m.appendTail(sb);
        return Pattern.compile("//.*").matcher(sb.toString()).replaceAll("");
    }

    static String stripStringsAndComments(String src) {
        String noComments = stripCommentsKeepStrings(src);
        String noDouble = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"").matcher(noComments).replaceAll("\"\"");
        return Pattern.compile("'(?:\\\\.|[^'\\\\])*'").matcher(noDouble).replaceAll("''");
    }

    private static int countNonEmptyLines(String code) {
        if (code == null || code.isEmpty()) return 0;
        int count = 0;
        for (String line : code.split("\\r?\\n")) {
            if (!line.trim().isEmpty()) count++;
        }
        return count;
    }

    private static String numberLines(String code) {
        String[] lines = code.split("\\r?\\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            sb.append(i + 1).append(": ").append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    private static int findLine(String src, String token) {
        if (src == null || token == null) return 1;
        int idx = src.indexOf(token);
        return idx < 0 ? 1 : lineNumberAt(src, idx);
    }

    private AiCbmPolicyService.Policy resolvePolicy(String uid) {
        return cbmPolicyService == null ? AiCbmPolicyService.defaultPolicy() : cbmPolicyService.resolve(uid);
    }

    private List<String> loadActiveClaimTitles(String uid) {
        if (claimStore == null || access.contestBlocked(uid)) {
            return Collections.emptyList();
        }
        try {
            List<Map<String, Object>> rows = claimStore.recentActiveSummary(uid, 5);
            if (rows == null || rows.isEmpty()) return Collections.emptyList();
            List<String> titles = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                Object t = row == null ? null : row.get("title");
                if (t != null) {
                    String s = String.valueOf(t).trim();
                    if (!s.isEmpty()) titles.add(s);
                }
            }
            return titles;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static String findMatchingClaimTitle(String category, List<String> activeClaimTitles) {
        if (category == null || activeClaimTitles == null || activeClaimTitles.isEmpty()) return null;
        Pattern cue;
        if ("MODULO".equals(category)) cue = Pattern.compile("取模|mod", Pattern.CASE_INSENSITIVE);
        else if ("DATA_RANGE_OVERFLOW".equals(category)) cue = Pattern.compile("溢出|long\\s*long|32|64", Pattern.CASE_INSENSITIVE);
        else if ("GRAPH_DIRECTION".equals(category)) cue = Pattern.compile("无向|双向|建边|单向");
        else if ("MULTI_TEST".equals(category)) cue = Pattern.compile("多测|多组|清空|清零|memset", Pattern.CASE_INSENSITIVE);
        else if ("PRECISION".equals(category)) cue = Pattern.compile("精度|小数|setprecision|printf", Pattern.CASE_INSENSITIVE);
        else if ("OUTPUT_FORMAT".equals(category)) cue = Pattern.compile("格式|大小写|yes|no", Pattern.CASE_INSENSITIVE);
        else if ("COMPLEXITY_RISK".equals(category)) cue = Pattern.compile("超时|tle|复杂度|嵌套|循环", Pattern.CASE_INSENSITIVE);
        else return null;
        for (String title : activeClaimTitles) {
            if (title != null && cue.matcher(title).find()) {
                return title;
            }
        }
        return null;
    }

    static int estimateMaxLoopDepth(String strippedCode) {
        if (strippedCode == null || strippedCode.isEmpty()) return 0;
        Deque<Integer> loopBraces = new ArrayDeque<>();
        int braceDepth = 0;
        int inlinePending = 0;
        int maxDepth = 0;
        int n = strippedCode.length();
        int i = 0;
        while (i < n) {
            char ch = strippedCode.charAt(i);
            if (Character.isJavaIdentifierStart(ch)) {
                int start = i;
                while (i < n && Character.isJavaIdentifierPart(strippedCode.charAt(i))) i++;
                String word = strippedCode.substring(start, i);
                if ("for".equals(word) || "while".equals(word)) {
                    int j = skipSpaces(strippedCode, i);
                    boolean testDriverLoop = false;
                    if (j < n && strippedCode.charAt(j) == '(') {
                        int closeParen = findMatchingParen(strippedCode, j);
                        if (closeParen > j) {
                            String cond = strippedCode.substring(j + 1, closeParen).trim();
                            testDriverLoop = "while".equals(word)
                                    && (cond.matches("[Tt]\\s*--") || cond.startsWith("cin"));
                            j = skipSpaces(strippedCode, closeParen + 1);
                        }
                    }
                    if (!testDriverLoop && (j >= n || strippedCode.charAt(j) != ';')) {
                        inlinePending++;
                        maxDepth = Math.max(maxDepth, loopBraces.size() + inlinePending);
                    }
                    i = j;
                    continue;
                }
                continue;
            }
            if (ch == '{') {
                if (inlinePending > 0) {
                    while (inlinePending > 0) {
                        loopBraces.push(braceDepth);
                        inlinePending--;
                    }
                }
                braceDepth++;
                maxDepth = Math.max(maxDepth, loopBraces.size() + inlinePending);
            } else if (ch == '}') {
                if (braceDepth > 0) braceDepth--;
                while (!loopBraces.isEmpty() && loopBraces.peek() >= braceDepth) {
                    loopBraces.pop();
                }
                inlinePending = 0;
            } else if (ch == ';') {
                inlinePending = 0;
            }
            i++;
        }
        return maxDepth;
    }

    private static int skipSpaces(String s, int idx) {
        int i = idx;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static int findMatchingParen(String s, int openIdx) {
        int depth = 0;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static int findLoopLine(String src) {
        Matcher m = Pattern.compile("\\b(?:for|while)\\s*\\(").matcher(src);
        return m.find() ? lineNumberAt(src, m.start()) : 1;
    }

    private static int findLineRegex(String src, String regex) {
        Matcher m = Pattern.compile(regex).matcher(src);
        return m.find() ? lineNumberAt(src, m.start()) : 1;
    }

    private static int lineNumberAt(String src, int index) {
        int line = 1;
        int end = Math.min(index, src.length());
        for (int i = 0; i < end; i++) {
            if (src.charAt(i) == '\n') line++;
        }
        return line;
    }

    private static int lastNonEmptyLine(String src) {
        String[] lines = src.split("\\r?\\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].trim().isEmpty()) return i + 1;
        }
        return 1;
    }

    private static int parseExponent(String g1, String g2) {
        String g = g1 != null ? g1 : g2;
        if (g == null) return 0;
        try { return Integer.parseInt(g.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static String slice(String s, int from, int to) {
        if (s == null) return "";
        int f = Math.max(0, from);
        int t = Math.min(s.length(), to);
        return f >= t ? "" : s.substring(f, t);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String sha256(String input) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b & 255));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
