package top.hcode.hoj.utils;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public enum TrainingPlatform {
    HOJ("专题训练"),
    CODEFORCES("Codeforces 比赛"),
    ATCODER("AtCoder 比赛"),
    NOWCODER("牛客比赛"),
    QOJ("QOJ 比赛");

    private final String label;

    TrainingPlatform(String label) {
        this.label = label;
    }

    public static boolean supports(String code) {
        return Arrays.stream(values()).anyMatch(platform -> platform.name().equals(code));
    }

    public static List<Map<String, String>> options() {
        return Arrays.stream(values()).map(platform -> {
            Map<String, String> option = new LinkedHashMap<>();
            option.put("code", platform.name());
            option.put("name", platform.label);
            return option;
        }).collect(Collectors.toList());
    }
}
