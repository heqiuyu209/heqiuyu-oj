package top.hcode.hoj.utils;

import top.hcode.hoj.common.exception.StatusFailException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UserGradeUtils {
    private static final Pattern STUDENT_NUMBER_PATTERN = Pattern.compile("^[12]([0-9]{2})[0-9]{7,8}$");
    private static final Pattern GRADE_TEXT_PATTERN = Pattern.compile("^(?:20)?([0-9]{2})级?$");
    public static final int MIN_GRADE = 2000;
    public static final int MAX_GRADE = 2099;

    private UserGradeUtils() {
    }

    public static Integer parseGradeFromNumber(String number) {
        if (number == null) {
            return null;
        }
        Matcher matcher = STUDENT_NUMBER_PATTERN.matcher(number.trim());
        if (!matcher.matches()) {
            return null;
        }
        return 2000 + Integer.parseInt(matcher.group(1));
    }

    public static Integer parseGradeText(String raw) throws StatusFailException {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String text = raw.trim();
        Matcher matcher = GRADE_TEXT_PATTERN.matcher(text);
        if (!matcher.matches()) {
            throw new StatusFailException("入学年级格式无效：" + text + "，请填写如 2024 或 24");
        }
        return 2000 + Integer.parseInt(matcher.group(1));
    }

    public static Integer resolveAndValidateGrade(Integer explicitGrade, String number) throws StatusFailException {
        if (explicitGrade != null && (explicitGrade < MIN_GRADE || explicitGrade > MAX_GRADE)) {
            throw new StatusFailException("入学年级必须在 " + MIN_GRADE + " 至 " + MAX_GRADE + " 之间");
        }
        Integer inferred = parseGradeFromNumber(number);
        if (explicitGrade != null && inferred != null && !explicitGrade.equals(inferred)) {
            throw new StatusFailException("入学年级（" + explicitGrade + "）与学号（" + number.trim() + "）解析出的年级（" + inferred + "）不一致");
        }
        return explicitGrade != null ? explicitGrade : inferred;
    }
}
