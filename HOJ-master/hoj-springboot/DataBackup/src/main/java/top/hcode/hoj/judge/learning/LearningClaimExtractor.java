package top.hcode.hoj.judge.learning;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static top.hcode.hoj.utils.Constants.Judge.STATUS_COMPILE_ERROR;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_PRESENTATION_ERROR;
import static top.hcode.hoj.utils.Constants.Judge.STATUS_RUNTIME_ERROR;

final class LearningClaimExtractor {
    static final int COMPILE = 1;
    static final int FORMAT = 2;
    static final int SIGNAL = 3;
    static final int WA_EVIDENCE = 4;
    static final int VERIFIED = 1;
    static final int UNVERIFIED = 2;

    private static final Pattern COMPILE_LINE = Pattern.compile(
            "^(.+?):([0-9]+)(?::([0-9]+))?:[ \t]*(?:fatal[ \t]+)?error:[ \t]*(.+)$");
    private static final Pattern EMBEDDED_DIAGNOSTIC = Pattern.compile(":(?:[ \t]|[0-9]+(?::[0-9]+)?:)");
    private static final Pattern EXIT_LINE = Pattern.compile(
            "^The program return exit status code: ([0-9]+)(?: \\(([^)\\r\\n]+)\\))?"
                    + "(?: \\[([^\\]\\r\\n]+)\\])?(?:\\r?\\n)?\\z");
    private static final String OUTPUT_LIMIT = "Output Limit Exceeded";
    private static final String OUTPUT_LIMIT_LINE =
            "The output character length of the program exceeds the limit [Output Limit Exceeded]";

    private LearningClaimExtractor() {
    }

    static Result extract(Integer status, String message, List<Integer> peCases) {
        if (STATUS_COMPILE_ERROR.getStatus().equals(status)) {
            return new Result(compileError(message), null, null);
        }
        if (STATUS_PRESENTATION_ERROR.getStatus().equals(status)) {
            List<Claim> claims = peCases.stream().filter(Objects::nonNull).distinct()
                    .map(seq -> new Claim(FORMAT, null, null, null, null, null, null, seq))
                    .collect(Collectors.toList());
            return new Result(claims, null, null);
        }
        if (STATUS_RUNTIME_ERROR.getStatus().equals(status)) {
            return runtimeError(message);
        }
        return new Result(Collections.emptyList(), null, null);
    }

    private static List<Claim> compileError(String message) {
        if (message != null) {
            for (String line : message.split("\\r?\\n")) {
                Matcher matcher = COMPILE_LINE.matcher(line);
                if (!matcher.matches()) {
                    continue;
                }
                String file = matcher.group(1);
                // A note or an echoed source line can contain another location as text.
                if (Character.isWhitespace(file.charAt(0)) || EMBEDDED_DIAGNOSTIC.matcher(file).find()) {
                    continue;
                }
                Integer row = parseNumber(matcher.group(2));
                Integer column = matcher.group(3) == null ? null : parseNumber(matcher.group(3));
                String kind = matcher.group(4).trim();
                if (row == null || row == 0 || (matcher.group(3) != null && column == null) || kind.isEmpty()) {
                    continue;
                }
                return Collections.singletonList(new Claim(COMPILE, null, null, limit(file, 255),
                        row, column, limit(kind, 128), null));
            }
        }
        return Collections.emptyList();
    }

    private static Result runtimeError(String message) {
        if (message == null) {
            return new Result(Collections.emptyList(), null, null);
        }
        if (OUTPUT_LIMIT_LINE.equals(message)) {
            return outputLimit();
        }
        Matcher matcher = EXIT_LINE.matcher(message);
        if (!matcher.matches()) {
            return new Result(Collections.emptyList(), null, null);
        }
        Integer exitCode = parseNumber(matcher.group(1));
        String originalStatus = matcher.group(3);
        if (OUTPUT_LIMIT.equals(originalStatus)) {
            return outputLimit();
        }
        if (exitCode != null && "Signalled".equals(originalStatus)) {
            Claim signal = new Claim(SIGNAL, exitCode, limit(matcher.group(2), 64), null, null, null, null, null);
            return new Result(Collections.singletonList(signal), null, null);
        }
        return new Result(Collections.emptyList(), originalStatus == null ? exitCode : null,
                "Nonzero Exit Status".equals(originalStatus) ? exitCode : null);
    }

    private static Result outputLimit() {
        Claim format = new Claim(FORMAT, null, null, null, null, null, "output_limit_exceeded", null);
        return new Result(Collections.singletonList(format), null, null);
    }

    private static Integer parseNumber(String digits) {
        try {
            return Integer.valueOf(digits);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static String limit(String text, int length) {
        if (text == null || text.length() <= length) {
            return text;
        }
        int points = Math.min(length, text.codePointCount(0, text.length()));
        return text.substring(0, text.offsetByCodePoints(0, points));
    }

    static final class Result {
        final List<Claim> claims;
        final Integer legacyExitCode;
        final Integer nonzeroExitCode;

        Result(List<Claim> claims, Integer legacyExitCode, Integer nonzeroExitCode) {
            this.claims = claims;
            this.legacyExitCode = legacyExitCode;
            this.nonzeroExitCode = nonzeroExitCode;
        }
    }

    static final class Claim {
        final int type;
        final Integer signalNo;
        final String signalName;
        final String errFile;
        final Integer errLine;
        final Integer errCol;
        final String errKind;
        final Integer caseSeq;

        Claim(int type, Integer signalNo, String signalName, String errFile,
              Integer errLine, Integer errCol, String errKind, Integer caseSeq) {
            this.type = type;
            this.signalNo = signalNo;
            this.signalName = signalName;
            this.errFile = errFile;
            this.errLine = errLine;
            this.errCol = errCol;
            this.errKind = errKind;
            this.caseSeq = caseSeq;
        }
    }
}
