package top.hcode.hoj.manager.oj.ai;

import java.util.regex.Pattern;

enum AiTutoringIntent {
    GENERAL("普通交流"), STATEMENT("理解题意"), HINT("需要提示"), EXPLANATION("解释算法"), START("开始解题"),
    COMPARE("比较解法"), LEARNING("补学知识"), KNOWLEDGE("查找讲义"), SUBMISSION("诊断本人提交"),
    EDITOR("诊断当前代码"), CLARIFY_CODE("需要澄清");

    final String label;

    AiTutoringIntent(String label) { this.label = label; }

    static final Pattern STUDY_PROGRESS = Pattern.compile(
            "我(?:是|现在|目前)?(?:只会|只学(?:过|到)|(?:才|刚刚?)学(?:会|到|完|了)?|已经学(?:过|会|到)|已经会|学过|会)"
                    + "|(?:我|只是|但(?:是)?)(?:还没学(?:过)?|没学(?:过)?|不太会|不会|不懂)");

    static String prose(String content) {
        return content.replaceAll("(?s)```.*?(?:```|\\z)", " ")
                .replaceAll("(?m)^\\s*(?://|#include|>).*$", " ")
                .replaceAll("\\s+", " ").trim();
    }
}
