package top.hcode.hoj.manager.oj.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class KnowledgeQueryNormalizer {
    private static final class CueRule {
        private final Pattern requiredA;
        private final Pattern requiredB;
        private final Pattern alreadyPresent;
        private final String hint;

        private CueRule(String requiredA, String requiredB, String alreadyPresent, String hint) {
            this.requiredA = Pattern.compile(requiredA, Pattern.CASE_INSENSITIVE);
            this.requiredB = Pattern.compile(requiredB, Pattern.CASE_INSENSITIVE);
            this.alreadyPresent = Pattern.compile(alreadyPresent, Pattern.CASE_INSENSITIVE);
            this.hint = hint;
        }
    }

    private static final List<CueRule> RULES = Collections.unmodifiableList(Arrays.asList(
            new CueRule("有序|单调", "砍掉一半|折半|减半|一半区间|临界值", "二分", "二分查找 二分答案"),
            new CueRule("前置依赖|依赖关系|入度", "任务|有向图|回路|判环|成环", "拓扑排序|kahn", "拓扑排序 Kahn 有向图判环"),
            new CueRule("共同祖先|公共祖先", "树|二的幂次|2的幂|对数时间|倍增|祖先数组", "最近公共祖先|lca", "倍增 最近公共祖先 LCA"),
            new CueRule("取模|模数", "除法|转.?成?乘法|逆元", "逆元|费马小定理|扩展欧几里得", "乘法逆元 费马小定理"),
            new CueRule("累加数组|预处理.*和", "连续.*(一段|区间).*总和|常数时间.*区间|区间和", "前缀和", "前缀和 区间"),
            new CueRule("打标记|往下层|子节点.*传|先改儿子|先清空", "区间|标记|父亲", "线段树|pushdown|懒标记", "线段树 懒标记 Pushdown"),
            new CueRule("负.*(权|边)|负数.*边", "贪心.*距离最近|最短路.*算错", "dijkstra|spfa", "Dijkstra 负权边 最短路"),
            new CueRule("物品.*(只能拿一次|无限拿)|拿一次.*无限", "一维.*容量|循环.*方向|倒序|正序", "0-1|完全背包|背包", "0-1 背包 完全背包 滚动数组"),
            new CueRule("大整数.*相减|unsigned long long", "借位|前导零|多余的零", "高精度", "高精度 减法 借位"),
            new CueRule("递增.*栈|递减.*栈|单调.*栈", "最近更小|第一个比它小|嵌套.*while.*线性", "单调栈", "单调栈 线性复杂度"),
            new CueRule("i\\s*&\\s*-\\s*i|x\\s*&\\s*-\\s*x|lowbit", "数组|前缀|更新|add\\(", "树状数组|fenwick", "树状数组 Fenwick Tree"),
            new CueRule("失配.*回跳|nxt\\[|next\\[", "字符串|匹配|s\\[i\\]", "kmp", "KMP 前缀函数 next"),
            new CueRule("a\\s*\\*\\s*a\\s*%\\s*mod|mod.*1e18", "溢出|快速幂|幂次", "快速幂", "快速幂 防溢出"),
            new CueRule("sync_with_stdio|cin\\.tie", "scanf|printf|混用", "快读", "快读 输入输出"),
            new CueRule("按边权排序|最小生成", "并查集|判环|连通", "kruskal", "最小生成树 Kruskal"),
            new CueRule("入队次数|队列松弛", "负权环|负环", "spfa", "SPFA 负权环")
    ));

    private KnowledgeQueryNormalizer() {
    }

    static String expandForRetrieval(String query) {
        if (query == null) {
            return null;
        }
        String trimmed = query.trim();
        if (trimmed.isEmpty()) {
            return query;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        List<String> hints = new ArrayList<>();
        for (CueRule rule : RULES) {
            if (!rule.alreadyPresent.matcher(lower).find()
                    && rule.requiredA.matcher(lower).find()
                    && rule.requiredB.matcher(lower).find()) {
                hints.add(rule.hint);
            }
        }
        if (hints.isEmpty()) {
            return query;
        }
        String expanded = trimmed + " " + String.join(" ", hints);
        return expanded.codePointCount(0, expanded.length()) <= 2000 ? expanded : query;
    }
}
