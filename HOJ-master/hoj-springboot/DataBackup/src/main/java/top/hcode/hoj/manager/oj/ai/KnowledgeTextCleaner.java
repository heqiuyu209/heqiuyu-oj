package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic cleaner for ingested Markdown, PDF pages, and ASR transcripts.
 * Preserves fenced code blocks, inline code, and LaTeX math spans verbatim.
 */
public final class KnowledgeTextCleaner {
    private static final Pattern INVISIBLE_AND_CONTROL = Pattern.compile("[\\u200B-\\u200D\\uFEFF\\u00AD\\uFFFD\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");
    private static final Pattern FENCE_OPEN = Pattern.compile("^[ \\t]*(`{3,}|~{3,}).*$");
    private static final Pattern PROTECTED_SPAN = Pattern.compile(
            "\\$\\$[\\s\\S]+?\\$\\$|(?<!\\\\)\\$(?!\\s)([^\\n$]*?\\S)(?<!\\\\)\\$|`[^`\\n]+`"
    );
    private static final Pattern LEADING_WS = Pattern.compile("^([ \\t]*)(.*)$");
    private static final Pattern PAGE_NOISE = Pattern.compile(
            "(?i)^\\s*(?:[-—–]\\s*\\d{1,4}\\s*[-—–]|第\\s*\\d{1,4}\\s*页(?:\\s*/\\s*共\\s*\\d{1,4}\\s*页)?|Page\\s+\\d{1,4}(?:\\s+of\\s+\\d{1,4})?)\\s*$"
    );
    private static final Pattern MARKDOWN_STRUCTURAL_START = Pattern.compile(
            "^(?:[#>|\\-*+]|```|~~~|\\d+[.)]\\s)"
    );
    private static final Pattern MULTI_BLANK_LINES = Pattern.compile("\\n{3,}");
    private static final Pattern CJK_INTER_SPACE = Pattern.compile("([\\u4E00-\\u9FFF]) (?=[\\u4E00-\\u9FFF])");

    private KnowledgeTextCleaner() {
    }

    public static final class PdfCleanResult {
        public final String content;
        public final List<Integer> emptyPages;

        PdfCleanResult(String content, List<Integer> emptyPages) {
            this.content = content;
            this.emptyPages = Collections.unmodifiableList(emptyPages);
        }

        public String emptyPagesValue() {
            StringBuilder value = new StringBuilder();
            for (Integer page : emptyPages) {
                if (value.length() > 0) value.append(',');
                value.append(page);
            }
            return value.toString();
        }
    }

    public static String cleanMarkdown(String input) {
        return cleanMarkdown(input, false);
    }

    public static String cleanMarkdown(String input, boolean mergePdfWraps) {
        if (input == null) {
            return "";
        }
        String normalized = INVISIBLE_AND_CONTROL.matcher(
                input.replace("\r\n", "\n").replace('\r', '\n')
        ).replaceAll("");
        if (normalized.isEmpty()) {
            return "";
        }

        StringBuilder out = new StringBuilder(normalized.length());
        StringBuilder proseBuffer = new StringBuilder();
        String[] lines = normalized.split("\n", -1);
        String fenceDelimiter = null;
        boolean hasOutput = false;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (fenceDelimiter == null) {
                Matcher open = FENCE_OPEN.matcher(line);
                if (open.matches()) {
                    if (proseBuffer.length() > 0) {
                        String cleanedProse = cleanProseSegment(proseBuffer.toString(), mergePdfWraps);
                        if (!cleanedProse.trim().isEmpty()) {
                            cleanedProse = cleanedProse.replaceAll("\\n{2,}$", "\n");
                            if (hasOutput) out.append('\n');
                            out.append(cleanedProse);
                            hasOutput = true;
                        }
                        proseBuffer.setLength(0);
                    }
                    String marker = open.group(1);
                    fenceDelimiter = marker.substring(0, 1);
                    if (hasOutput) out.append('\n');
                    out.append(trimTrailingHorizontal(line));
                    hasOutput = true;
                } else {
                    if (proseBuffer.length() > 0) {
                        proseBuffer.append('\n');
                    }
                    proseBuffer.append(line);
                }
            } else {
                if (hasOutput) out.append('\n');
                out.append(line);
                hasOutput = true;
                String trimmed = line.trim();
                if (trimmed.startsWith(fenceDelimiter) && trimmed.length() >= 3 && onlyChar(trimmed, fenceDelimiter.charAt(0))) {
                    fenceDelimiter = null;
                }
            }
        }
        if (proseBuffer.length() > 0) {
            String cleanedProse = cleanProseSegment(proseBuffer.toString(), mergePdfWraps);
            if (!cleanedProse.trim().isEmpty()) {
                if (hasOutput) out.append('\n');
                out.append(cleanedProse);
            }
        }
        return out.toString().replaceAll("^[ \\t]*\\n+", "").replaceAll("\\n+[ \\t]*$", "");
    }

    public static PdfCleanResult cleanPdfContent(String content) {
        if (content == null || content.isEmpty()) {
            return new PdfCleanResult("", Collections.singletonList(1));
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        String[] rawPages = normalized.split("\n\f\n", -1);
        String[] cleanedPages = new String[rawPages.length];
        List<Integer> empty = new ArrayList<>();
        for (int i = 0; i < rawPages.length; i++) {
            String cleaned = cleanMarkdown(rawPages[i], true).replace("\f", "");
            cleanedPages[i] = cleaned;
            if (cleaned.trim().isEmpty()) {
                empty.add(i + 1);
            }
        }
        if (empty.size() == cleanedPages.length && !normalized.trim().isEmpty()) {
            List<Integer> origEmpty = new ArrayList<>();
            for (int i = 0; i < rawPages.length; i++) {
                if (rawPages[i].trim().isEmpty()) {
                    origEmpty.add(i + 1);
                }
            }
            return new PdfCleanResult(normalized, origEmpty);
        }
        return new PdfCleanResult(String.join("\n\f\n", cleanedPages), empty);
    }

    public static String cleanSubtitleText(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = INVISIBLE_AND_CONTROL.matcher(
                text.replace("\r\n", "\n").replace('\r', '\n')
        ).replaceAll("");
        cleaned = cleaned.replace('\u00A0', ' ')
                .replace('\u3000', ' ')
                .replace('\t', ' ')
                .replace('\n', ' ');
        cleaned = cleaned.replaceAll(" {2,}", " ").trim();
        cleaned = CJK_INTER_SPACE.matcher(cleaned).replaceAll("$1");
        return cleaned.trim();
    }

    public static String cleanVideoTranscriptJson(String jsonContent, ObjectMapper mapper) {
        VideoTranscript parsed = VideoTranscript.parse(jsonContent);
        List<Map<String, Object>> cleanedSegments = new ArrayList<>();
        for (VideoTranscript.Speech speech : parsed.segments) {
            String text = cleanSubtitleText(speech.text);
            if (!text.isEmpty()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("startMs", speech.startMs);
                item.put("endMs", speech.endMs);
                item.put("text", text);
                cleanedSegments.add(item);
            }
        }
        if (cleanedSegments.isEmpty()) {
            return parsed.canonical();
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", 1);
        root.put("durationMs", parsed.durationMs);
        root.put("segments", cleanedSegments);
        try {
            return VideoTranscript.parse(mapper.writeValueAsString(root)).canonical();
        } catch (Exception error) {
            return parsed.canonical();
        }
    }

    private static String cleanProseSegment(String segment, boolean mergePdfWraps) {
        List<String> preserved = new ArrayList<>();
        Matcher matcher = PROTECTED_SPAN.matcher(segment);
        StringBuffer replaced = new StringBuffer(segment.length());
        while (matcher.find()) {
            String token = "\u0007H" + preserved.size() + "\u0007";
            preserved.add(matcher.group());
            matcher.appendReplacement(replaced, Matcher.quoteReplacement(token));
        }
        matcher.appendTail(replaced);

        String prose = replaced.toString().replace('\u00A0', ' ');
        String[] rawLines = prose.split("\n", -1);
        List<String> lines = new ArrayList<>(rawLines.length);

        for (String rawLine : rawLines) {
            String line = trimTrailingHorizontal(rawLine);
            if (PAGE_NOISE.matcher(line).matches()) {
                continue;
            }
            Matcher lead = LEADING_WS.matcher(line);
            if (lead.matches()) {
                line = lead.group(1) + lead.group(2).replaceAll(" {2,}", " ");
            }
            if (mergePdfWraps && !lines.isEmpty() && shouldMergePdfLine(lines.get(lines.size() - 1), line)) {
                String prev = lines.get(lines.size() - 1);
                lines.set(lines.size() - 1, prev + line.trim());
            } else {
                lines.add(line);
            }
        }

        String joined = String.join("\n", lines);
        joined = MULTI_BLANK_LINES.matcher(joined).replaceAll("\n\n");

        if (!preserved.isEmpty()) {
            for (int i = preserved.size() - 1; i >= 0; i--) {
                String token = "\u0007H" + i + "\u0007";
                joined = joined.replace(token, preserved.get(i));
            }
        }
        return joined;
    }

    private static boolean shouldMergePdfLine(String prev, String current) {
        if (prev == null || current == null) {
            return false;
        }
        String prevTrim = trimTrailingHorizontal(prev);
        String currTrim = current.trim();
        if (prevTrim.isEmpty() || currTrim.isEmpty()) {
            return false;
        }
        if (MARKDOWN_STRUCTURAL_START.matcher(prevTrim).find() || MARKDOWN_STRUCTURAL_START.matcher(currTrim).find()) {
            return false;
        }
        char last = prevTrim.charAt(prevTrim.length() - 1);
        char first = currTrim.charAt(0);
        boolean prevEndsCjkOrComma = isCjkIdeograph(last) || last == '，' || last == '、' || last == '；';
        boolean currStartsCjk = isCjkIdeograph(first);
        return prevEndsCjkOrComma && currStartsCjk;
    }

    private static boolean isCjkIdeograph(char c) {
        return c >= '\u4E00' && c <= '\u9FFF';
    }

    private static String trimTrailingHorizontal(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '\t')) {
            end--;
        }
        return end == s.length() ? s : s.substring(0, end);
    }

    private static boolean onlyChar(String s, char expected) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) != expected) {
                return false;
            }
        }
        return true;
    }
}
