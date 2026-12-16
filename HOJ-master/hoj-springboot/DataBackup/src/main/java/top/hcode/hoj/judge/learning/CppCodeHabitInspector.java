package top.hcode.hoj.judge.learning;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static top.hcode.hoj.utils.Constants.Judge.STATUS_ACCEPTED;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_MEMORY_LIMIT_EXCEEDED;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_RUNTIME_ERROR;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_TIME_LIMIT_EXCEEDED;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_WRONG_ANSWER;

public final class CppCodeHabitInspector {

    public static final String HABIT_STACK_LARGE_ARRAY = "habit:stack_large_array";
    public static final String HABIT_CIN_UNSYNCED = "habit:cin_unsynced";
    public static final String HABIT_LOOP_LARGE_MEMSET = "habit:loop_large_memset";
    public static final String HABIT_INT_OVERFLOW = "habit:int_overflow_risk";

    private static final long STACK_ARRAY_THRESHOLD_BYTES = 256L * 1024L;
    private static final long MEMSET_ARRAY_THRESHOLD_BYTES = 64L * 1024L;
    private static final int MAX_CODE_CHARS = 65536;

    private static final Pattern CONST_DEF = Pattern.compile(
            "(?:#define\\s+([A-Za-z_][A-Za-z0-9_]*)\\s+([0-9]+(?:e[0-9]+)?(?:\\s*\\+\\s*[0-9]+)?)"
                    + "|\\bconst(?:expr)?\\s+(?:unsigned\\s+)?(?:long\\s+long|int|size_t)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*([0-9]+(?:e[0-9]+)?(?:\\s*\\+\\s*[0-9]+)?))");
    private static final Pattern ARRAY_DECL = Pattern.compile(
            "\\b(static\\s+|extern\\s+)?(unsigned\\s+)?(long\\s+long|double|float|int|short|char|bool|ll|int64_t)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\[([^\\]]+)\\](?:\\s*\\[([^\\]]+)\\])?");
    private static final Pattern MEMSET_CALL = Pattern.compile(
            "\\bmemset\\s*\\(\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*,[^,]+,\\s*sizeof\\s*\\(\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\)\\s*\\)");
    private static final Pattern LOOP_HEADER = Pattern.compile("\\b(for|while)\\s*\\(");
    private static final Pattern CIN_COUT = Pattern.compile("\\b(?:std::)?(?:cin|cout)\\b");
    private static final Pattern FAST_IO = Pattern.compile("sync_with_stdio\\s*\\(\\s*(?:false|0)\\s*\\)|\\bscanf\\s*\\(|\\bfread\\s*\\(");
    private static final Pattern VECTOR_USE = Pattern.compile("\\b(?:std::)?vector\\s*<");
    private static final Pattern LONG_LONG_USE = Pattern.compile("\\b(?:long\\s+long|int64_t|__int128)\\b|typedef\\s+long\\s+long|#define\\s+int\\s+long\\s+long");
    private static final Pattern BIG_CONSTRAINT = Pattern.compile("10\\^\\{?(?:9|1[0-8])\\}?|1e(?:9|1[0-8])|1000000000");
    private static final Pattern PARTIAL_CLEAR = Pattern.compile("\\b(?:std::)?fill\\s*\\(|\\bfor\\s*\\([^;]*;[^;]*<=?\\s*[a-zA-Z_]");

    private static final Map<String, HabitMeta> META = new LinkedHashMap<>();

    static {
        META.put(HABIT_STACK_LARGE_ARRAY, new HabitMeta(
                HABIT_STACK_LARGE_ARRAY,
                "局部大数组开在栈区（易爆栈 RE）",
                "C++ 栈空间 栈溢出 全局数组 vector 内存分配"));
        META.put(HABIT_CIN_UNSYNCED, new HabitMeta(
                HABIT_CIN_UNSYNCED,
                "使用 cin/cout 未关闭同步流（大数据易 TLE）",
                "C++ 快读 sync_with_stdio cin cout 优化 TLE"));
        META.put(HABIT_LOOP_LARGE_MEMSET, new HabitMeta(
                HABIT_LOOP_LARGE_MEMSET,
                "循环内对大数组整块 memset（易 TLE）",
                "多测 清空数组 memset 超时 时间复杂度"));
        META.put(HABIT_INT_OVERFLOW, new HabitMeta(
                HABIT_INT_OVERFLOW,
                "大范围题目未使用 long long（32 位 int 溢出风险）",
                "C++ int 溢出 long long 数据范围"));
    }

    private CppCodeHabitInspector() {
    }

    public static HabitMeta metaOf(String habitKey) {
        return META.get(habitKey);
    }

    public static boolean isCppLanguage(String language) {
        if (language == null) {
            return false;
        }
        String lower = language.toLowerCase(Locale.ROOT);
        return lower.contains("c++") || lower.equals("c") || lower.startsWith("c ") || lower.startsWith("gcc") || lower.startsWith("g++");
    }

    public static Inspection inspectSubmission(String language, String rawCode, Integer judgeStatus, String problemText) {
        if (!isCppLanguage(language) || rawCode == null || rawCode.trim().isEmpty() || rawCode.length() > MAX_CODE_CHARS) {
            return Inspection.empty();
        }
        String clean = stripCommentsAndStrings(rawCode);
        Map<String, Long> constants = parseConstants(clean);
        ArrayScan arrays = scanArrays(clean, constants);

        boolean usesVector = VECTOR_USE.matcher(clean).find();
        boolean usesStaticLarge = arrays.maxGlobalOrStaticBytes >= STACK_ARRAY_THRESHOLD_BYTES;
        boolean usesFastIo = FAST_IO.matcher(clean).find();
        boolean usesLongLong = LONG_LONG_USE.matcher(clean).find();
        boolean usesCinCout = CIN_COUT.matcher(clean).find();
        boolean hasBigConstraint = problemText != null && BIG_CONSTRAINT.matcher(problemText).find();

        StyleObservation style = new StyleObservation(usesVector, usesStaticLarge, usesFastIo, usesLongLong);
        List<Hit> violations = new ArrayList<>();
        Set<String> positiveKeys = new LinkedHashSet<>();

        boolean isReOrMle = STATUS_RUNTIME_ERROR.getStatus().equals(judgeStatus)
                || STATUS_MEMORY_LIMIT_EXCEEDED.getStatus().equals(judgeStatus);
        boolean isTle = STATUS_TIME_LIMIT_EXCEEDED.getStatus().equals(judgeStatus);
        boolean isWa = STATUS_WRONG_ANSWER.getStatus().equals(judgeStatus);
        boolean isAc = STATUS_ACCEPTED.getStatus().equals(judgeStatus);

        if (arrays.maxLocalStackBytes >= STACK_ARRAY_THRESHOLD_BYTES && isReOrMle) {
            long kb = arrays.maxLocalStackBytes / 1024L;
            violations.add(new Hit(HABIT_STACK_LARGE_ARRAY,
                    "函数内局部数组 " + arrays.largestLocalName + " 约占 " + kb + " KB"));
        } else if (isAc && arrays.maxLocalStackBytes < STACK_ARRAY_THRESHOLD_BYTES && (usesStaticLarge || usesVector)) {
            positiveKeys.add(HABIT_STACK_LARGE_ARRAY);
        }

        if (usesCinCout && !usesFastIo && isTle) {
            violations.add(new Hit(HABIT_CIN_UNSYNCED, "TLE 提交中使用 cin/cout 且未关闭流同步"));
        } else if (isAc && usesFastIo) {
            positiveKeys.add(HABIT_CIN_UNSYNCED);
        }

        boolean loopMemsetHit = hasLoopLargeMemset(clean, arrays.sizeByName);
        if (loopMemsetHit && isTle) {
            violations.add(new Hit(HABIT_LOOP_LARGE_MEMSET, "循环体内对大数组执行整块 memset(..., sizeof(...))"));
        } else if (isAc && !loopMemsetHit && (PARTIAL_CLEAR.matcher(clean).find() || usesVector)) {
            positiveKeys.add(HABIT_LOOP_LARGE_MEMSET);
        }

        if (!usesLongLong && hasBigConstraint && isWa) {
            violations.add(new Hit(HABIT_INT_OVERFLOW, "题面含大范围约束（>=1e9），代码未使用 long long"));
        } else if (isAc && usesLongLong && hasBigConstraint) {
            positiveKeys.add(HABIT_INT_OVERFLOW);
        }

        return new Inspection(true, style, violations, new ArrayList<>(positiveKeys));
    }

    public static List<Hit> inspectLiveEditorCode(String language, String rawCode, String problemText) {
        if (!isCppLanguage(language) || rawCode == null || rawCode.trim().isEmpty() || rawCode.length() > MAX_CODE_CHARS) {
            return Collections.emptyList();
        }
        String clean = stripCommentsAndStrings(rawCode);
        Map<String, Long> constants = parseConstants(clean);
        ArrayScan arrays = scanArrays(clean, constants);
        List<Hit> hits = new ArrayList<>();

        if (arrays.maxLocalStackBytes >= STACK_ARRAY_THRESHOLD_BYTES) {
            long kb = arrays.maxLocalStackBytes / 1024L;
            hits.add(new Hit(HABIT_STACK_LARGE_ARRAY,
                    "当前编辑器中局部数组 " + arrays.largestLocalName + " 约占 " + kb + " KB，存在爆栈风险"));
        }
        if (hasLoopLargeMemset(clean, arrays.sizeByName)) {
            hits.add(new Hit(HABIT_LOOP_LARGE_MEMSET, "当前编辑器循环内存在整块大数组 memset"));
        }
        if (CIN_COUT.matcher(clean).find() && !FAST_IO.matcher(clean).find()
                && problemText != null && BIG_CONSTRAINT.matcher(problemText).find()) {
            hits.add(new Hit(HABIT_CIN_UNSYNCED, "当前编辑器使用 cin/cout 且未关闭流同步"));
        }
        if (!LONG_LONG_USE.matcher(clean).find()
                && problemText != null && BIG_CONSTRAINT.matcher(problemText).find()) {
            hits.add(new Hit(HABIT_INT_OVERFLOW, "本题含大范围约束，当前代码未使用 long long"));
        }
        return hits;
    }

    static String stripCommentsAndStrings(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        int i = 0;
        while (i < n) {
            char c = src.charAt(i);
            char next = i + 1 < n ? src.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                i += 2;
                while (i < n && src.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
                    if (src.charAt(i) == '\n') {
                        out.append('\n');
                    }
                    i++;
                }
                i = Math.min(n, i + 2);
            } else if (c == '"' || c == '\'') {
                char quote = c;
                out.append(' ');
                i++;
                while (i < n && src.charAt(i) != quote) {
                    if (src.charAt(i) == '\\' && i + 1 < n) {
                        i += 2;
                    } else {
                        i++;
                    }
                }
                if (i < n) {
                    i++;
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static Map<String, Long> parseConstants(String clean) {
        Map<String, Long> map = new HashMap<>();
        Matcher m = CONST_DEF.matcher(clean);
        while (m.find()) {
            String name = m.group(1) != null ? m.group(1) : m.group(3);
            String expr = m.group(2) != null ? m.group(2) : m.group(4);
            Long val = evalSizeExpr(expr, map);
            if (name != null && val != null && val > 0) {
                map.put(name, val);
            }
        }
        return map;
    }

    private static ArrayScan scanArrays(String clean, Map<String, Long> constants) {
        ArrayScan scan = new ArrayScan();
        int[] depthAt = new int[clean.length() + 1];
        boolean[] inTypeAt = new boolean[clean.length() + 1];
        int depth = 0;
        boolean inTypeDecl = false;
        int typeDeclDepth = -1;
        for (int i = 0; i < clean.length(); i++) {
            depthAt[i] = depth;
            inTypeAt[i] = inTypeDecl;
            char c = clean.charAt(i);
            if (c == '{') {
                String before = clean.substring(Math.max(0, i - 64), i);
                if (!inTypeDecl && before.matches("(?s).*\\b(struct|class)\\s+[A-Za-z_][A-Za-z0-9_]*[^{;]*$")) {
                    inTypeDecl = true;
                    typeDeclDepth = depth;
                }
                depth++;
            } else if (c == '}') {
                depth = Math.max(0, depth - 1);
                if (inTypeDecl && depth <= typeDeclDepth) {
                    inTypeDecl = false;
                    typeDeclDepth = -1;
                }
            }
        }
        Matcher m = ARRAY_DECL.matcher(clean);
        while (m.find()) {
            String storage = m.group(1);
            String type = m.group(3);
            String name = m.group(4);
            Long d1 = evalSizeExpr(m.group(5), constants);
            Long d2 = m.group(6) == null ? 1L : evalSizeExpr(m.group(6), constants);
            if (d1 == null || d2 == null || d1 <= 0 || d2 <= 0) {
                continue;
            }
            long elemBytes = typeSizeBytes(type);
            long totalBytes = safeMul(safeMul(d1, d2), elemBytes);
            scan.sizeByName.put(name, totalBytes);
            boolean isStaticOrExtern = storage != null && !storage.trim().isEmpty();
            int pos = m.start();
            if (depthAt[pos] >= 1 && !isStaticOrExtern && !inTypeAt[pos]) {
                if (totalBytes > scan.maxLocalStackBytes) {
                    scan.maxLocalStackBytes = totalBytes;
                    scan.largestLocalName = name;
                }
            } else {
                if (totalBytes > scan.maxGlobalOrStaticBytes) {
                    scan.maxGlobalOrStaticBytes = totalBytes;
                }
            }
        }
        return scan;
    }

    private static boolean hasLoopLargeMemset(String clean, Map<String, Long> sizeByName) {
        if (sizeByName.isEmpty()) {
            return false;
        }
        int depth = 0;
        int loopDepth = -1;
        for (String line : clean.split("\\r?\\n")) {
            if (loopDepth < 0 && LOOP_HEADER.matcher(line).find()) {
                loopDepth = depth;
            }
            if (loopDepth >= 0) {
                Matcher m = MEMSET_CALL.matcher(line);
                while (m.find()) {
                    String target = m.group(1);
                    String sized = m.group(2);
                    if (target.equals(sized)) {
                        Long bytes = sizeByName.get(target);
                        if (bytes != null && bytes >= MEMSET_ARRAY_THRESHOLD_BYTES) {
                            return true;
                        }
                    }
                }
            }
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth = Math.max(0, depth - 1);
                    if (loopDepth >= 0 && depth <= loopDepth) {
                        loopDepth = -1;
                    }
                }
            }
        }
        return false;
    }

    private static Long evalSizeExpr(String raw, Map<String, Long> constants) {
        if (raw == null) {
            return null;
        }
        String expr = raw.trim();
        if (expr.isEmpty()) {
            return null;
        }
        long sum = 0;
        for (String term : expr.split("\\+")) {
            String t = term.trim();
            if (t.isEmpty()) {
                return null;
            }
            Long val = parseAtom(t, constants);
            if (val == null) {
                return null;
            }
            sum = safeAdd(sum, val);
        }
        return sum;
    }

    private static Long parseAtom(String token, Map<String, Long> constants) {
        if (constants.containsKey(token)) {
            return constants.get(token);
        }
        if (token.matches("[0-9]+")) {
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (token.matches("[0-9]+e[0-9]+")) {
            try {
                return (long) Double.parseDouble(token);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static long typeSizeBytes(String type) {
        String normalized = type.replaceAll("\\s+", " ").trim();
        if ("long long".equals(normalized) || "double".equals(normalized) || "ll".equals(normalized) || "int64_t".equals(normalized)) {
            return 8L;
        }
        if ("short".equals(normalized)) {
            return 2L;
        }
        if ("char".equals(normalized) || "bool".equals(normalized)) {
            return 1L;
        }
        return 4L;
    }

    private static long safeMul(long a, long b) {
        if (a <= 0 || b <= 0) {
            return 0L;
        }
        if (a > Long.MAX_VALUE / b) {
            return Long.MAX_VALUE;
        }
        return a * b;
    }

    private static long safeAdd(long a, long b) {
        if (a > Long.MAX_VALUE - b) {
            return Long.MAX_VALUE;
        }
        return a + b;
    }

    private static final class ArrayScan {
        long maxLocalStackBytes = 0L;
        String largestLocalName = "";
        long maxGlobalOrStaticBytes = 0L;
        final Map<String, Long> sizeByName = new HashMap<>();
    }

    public static final class HabitMeta {
        public final String key;
        public final String title;
        public final String ragQuery;

        HabitMeta(String key, String title, String ragQuery) {
            this.key = key;
            this.title = title;
            this.ragQuery = ragQuery;
        }
    }

    public static final class Hit {
        public final String habitKey;
        public final String detail;

        public Hit(String habitKey, String detail) {
            this.habitKey = habitKey;
            this.detail = detail;
        }
    }

    public static final class StyleObservation {
        public final boolean usesVector;
        public final boolean usesStaticArray;
        public final boolean usesFastIo;
        public final boolean usesLongLong;

        public StyleObservation(boolean usesVector, boolean usesStaticArray, boolean usesFastIo, boolean usesLongLong) {
            this.usesVector = usesVector;
            this.usesStaticArray = usesStaticArray;
            this.usesFastIo = usesFastIo;
            this.usesLongLong = usesLongLong;
        }
    }

    public static final class Inspection {
        public final boolean analyzed;
        public final StyleObservation style;
        public final List<Hit> violations;
        public final List<String> positiveHabitKeys;

        private Inspection(boolean analyzed, StyleObservation style, List<Hit> violations, List<String> positiveHabitKeys) {
            this.analyzed = analyzed;
            this.style = style;
            this.violations = violations;
            this.positiveHabitKeys = positiveHabitKeys;
        }

        static Inspection empty() {
            return new Inspection(false, null, Collections.emptyList(), Collections.emptyList());
        }
    }
}
