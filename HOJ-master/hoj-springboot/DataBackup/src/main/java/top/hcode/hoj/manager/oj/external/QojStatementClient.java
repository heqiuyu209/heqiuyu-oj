package top.hcode.hoj.manager.oj.external;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Whitelist;
import org.jsoup.select.Elements;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO.Content;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** UOJ/QOJ identity parsing and offline HTML statement extraction. */
public final class QojStatementClient {
    private static final Pattern PROBLEM_KEY = Pattern.compile("^qoj:problem:([1-9][0-9]{0,11})$");
    private static final Pattern CONTEST_PROBLEM_KEY = Pattern.compile("^qoj:contest:([1-9][0-9]{0,11}):problem:([1-9][0-9]{0,11})$");
    private static final Pattern TIME_LIMIT = Pattern.compile("(?i)Time\\s*Limit\\s*[:：]?\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(ms|s)");
    private static final Pattern MEMORY_LIMIT = Pattern.compile("(?i)Memory\\s*Limit\\s*[:：]?\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(KiB|KB|MiB|MB|GiB|GB)");
    private static final Pattern INPUT_PROBLEM_ID = Pattern.compile("^(?:QOJ[-_])?([1-9][0-9]{0,11})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern INPUT_CONTEST_PAIR = Pattern.compile("^QOJ[-_]([1-9][0-9]{0,11})[-_]([1-9][0-9]{0,11})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL_PROBLEM = Pattern.compile("^/problem/([1-9][0-9]{0,11})/?$");
    private static final Pattern URL_CONTEST_PROBLEM = Pattern.compile("^/contest/([1-9][0-9]{0,11})/problem/([1-9][0-9]{0,11})/?$");
    private static final Whitelist STATEMENT_HTML = Whitelist.relaxed()
            .addTags("span", "div", "section", "pre", "code", "sup", "sub", "hr")
            .addAttributes(":all", "class")
            .preserveRelativeLinks(false);

    private QojStatementClient() {
    }

    public static class ParsedRef {
        public final String problemKey;
        public final long problemId;
        public final Long contestId;
        public final String displayId;
        public final String sourceUrl;

        public ParsedRef(String problemKey, long problemId, Long contestId) {
            this.problemKey = problemKey;
            this.problemId = problemId;
            this.contestId = contestId;
            this.displayId = contestId == null ? "QOJ-" + problemId : "QOJ-" + contestId + "-" + problemId;
            this.sourceUrl = contestId == null
                    ? "https://qoj.ac/problem/" + problemId
                    : "https://qoj.ac/contest/" + contestId + "/problem/" + problemId;
        }
    }

    public static ParsedRef parseKey(String key) {
        if (key == null) {
            throw new ObjectiveException(400, "QOJ 题源编号无效");
        }
        Matcher m1 = PROBLEM_KEY.matcher(key);
        if (m1.matches()) {
            long pid = Long.parseLong(m1.group(1));
            return new ParsedRef(key, pid, null);
        }
        Matcher m2 = CONTEST_PROBLEM_KEY.matcher(key);
        if (m2.matches()) {
            long cid = Long.parseLong(m2.group(1));
            long pid = Long.parseLong(m2.group(2));
            return new ParsedRef(key, pid, cid);
        }
        throw new ObjectiveException(400, "QOJ 题源编号无效");
    }

    public static ParsedRef parseKeyFromInput(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new ObjectiveException(400, "请输入 QOJ 题号或题目链接");
        }
        String text = raw.trim();
        Matcher pair = INPUT_CONTEST_PAIR.matcher(text);
        if (pair.matches()) {
            long cid = Long.parseLong(pair.group(1));
            long pid = Long.parseLong(pair.group(2));
            return new ParsedRef(ProblemIdentity.qojContest(cid, pid), pid, cid);
        }
        Matcher single = INPUT_PROBLEM_ID.matcher(text);
        if (single.matches()) {
            long pid = Long.parseLong(single.group(1));
            return new ParsedRef(ProblemIdentity.qoj(pid), pid, null);
        }
        try {
            URI uri = URI.create(text);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !"qoj.ac".equalsIgnoreCase(host)) {
                throw new ObjectiveException(400, "仅支持 https://qoj.ac 题目链接或题号");
            }
            String path = uri.getPath() == null ? "" : uri.getPath();
            Matcher up = URL_PROBLEM.matcher(path);
            if (up.matches()) {
                long pid = Long.parseLong(up.group(1));
                return new ParsedRef(ProblemIdentity.qoj(pid), pid, null);
            }
            Matcher ucp = URL_CONTEST_PROBLEM.matcher(path);
            if (ucp.matches()) {
                long cid = Long.parseLong(ucp.group(1));
                long pid = Long.parseLong(ucp.group(2));
                return new ParsedRef(ProblemIdentity.qojContest(cid, pid), pid, cid);
            }
        } catch (IllegalArgumentException e) {
            throw new ObjectiveException(400, "QOJ 链接格式无效");
        }
        throw new ObjectiveException(400, "无法识别的 QOJ 题号或链接: " + text);
    }

    public static String displayId(String key) {
        return parseKey(key).displayId;
    }

    public static String sourceUrl(String key) {
        return parseKey(key).sourceUrl;
    }

    public static String clean(String html) {
        if (html == null) {
            return "";
        }
        return Jsoup.clean(html, "https://qoj.ac", STATEMENT_HTML);
    }

    public static Content preview(String html, String key) {
        parseKey(key);
        if (html == null || html.trim().isEmpty()) {
            throw new ObjectiveException(400, "请粘贴 QOJ 题目页面 HTML");
        }
        if (html.length() > 4 * 1024 * 1024) {
            throw new ObjectiveException(400, "HTML 内容过大（上限 4 MB）");
        }
        Document doc = Jsoup.parse(html, "https://qoj.ac");
        String title = extractTitle(doc, displayId(key));
        int timeLimit = extractTimeLimit(doc.text());
        int memoryLimit = extractMemoryLimit(doc.text());

        Element root = null;
        for (String selector : new String[]{"article.top-buffer-md", "article.uoj-article", ".uoj-content article", "article", ".uoj-content"}) {
            root = doc.selectFirst(selector);
            if (root != null) {
                break;
            }
        }
        if (root == null) {
            root = doc.body();
        }
        StringBuilder desc = new StringBuilder();
        StringBuilder input = new StringBuilder();
        StringBuilder output = new StringBuilder();
        StringBuilder hint = new StringBuilder();
        List<String> sampleInputs = new ArrayList<>();
        List<String> sampleOutputs = new ArrayList<>();

        Elements children = root == null ? new Elements() : root.children();
        String section = "desc";
        boolean sawHeading = false;
        for (Element el : children) {
            String tag = el.tagName().toLowerCase(Locale.ROOT);
            if (tag.matches("h[1-4]")) {
                String heading = el.text().trim().toLowerCase(Locale.ROOT);
                sawHeading = true;
                if (heading.contains("input") || heading.contains("输入")) {
                    if (heading.contains("sample") || heading.contains("样例") || heading.contains("example")) {
                        section = "sample_in";
                    } else {
                        section = "input";
                    }
                    continue;
                }
                if (heading.contains("output") || heading.contains("输出")) {
                    if (heading.contains("sample") || heading.contains("样例") || heading.contains("example")) {
                        section = "sample_out";
                    } else {
                        section = "output";
                    }
                    continue;
                }
                if (heading.contains("explanation") || heading.contains("note") || heading.contains("hint")
                        || heading.contains("subtask") || heading.contains("约束") || heading.contains("提示")
                        || heading.contains("说明") || heading.contains("数据范围")) {
                    section = "hint";
                    continue;
                }
                if (heading.contains("problem") || heading.contains("statement") || heading.contains("description")
                        || heading.contains("题意") || heading.contains("题目描述")) {
                    section = "desc";
                    continue;
                }
                continue;
            }
            if ("sample_in".equals(section)) {
                Element pre = "pre".equals(tag) ? el : el.selectFirst("pre");
                if (pre != null) {
                    sampleInputs.add(pre.text());
                }
                continue;
            }
            if ("sample_out".equals(section)) {
                Element pre = "pre".equals(tag) ? el : el.selectFirst("pre");
                if (pre != null) {
                    sampleOutputs.add(pre.text());
                }
                continue;
            }
            String chunk = clean(el.outerHtml());
            if ("input".equals(section)) {
                input.append(chunk).append('\n');
            } else if ("output".equals(section)) {
                output.append(chunk).append('\n');
            } else if ("hint".equals(section)) {
                hint.append(chunk).append('\n');
            } else {
                desc.append(chunk).append('\n');
            }
        }

        if (!sawHeading && root != null) {
            desc.setLength(0);
            desc.append(clean(root.html()));
        }
        if (sampleInputs.isEmpty() && sampleOutputs.isEmpty() && doc != null) {
            Elements pres = doc.select(".sample pre, .uoj-sample pre");
            for (int i = 0; i + 1 < pres.size(); i += 2) {
                sampleInputs.add(pres.get(i).text());
                sampleOutputs.add(pres.get(i + 1).text());
            }
        }

        StringBuilder examples = new StringBuilder();
        int pairs = Math.min(sampleInputs.size(), sampleOutputs.size());
        for (int i = 0; i < pairs; i++) {
            examples.append("<input>").append(sampleInputs.get(i)).append("</input>")
                    .append("<output>").append(sampleOutputs.get(i)).append("</output>");
        }

        Content content = new Content();
        content.setTitle(title);
        content.setTimeLimit(timeLimit);
        content.setMemoryLimit(memoryLimit);
        content.setDescription(desc.toString().trim());
        content.setInput(input.toString().trim());
        content.setOutput(output.toString().trim());
        content.setHint(hint.toString().trim());
        content.setExamples(examples.toString());
        return content;
    }

    private static String extractTitle(Document doc, String fallback) {
        Element h1 = doc.selectFirst("h1.page-header, .page-header h1, h1");
        if (h1 != null && !h1.text().trim().isEmpty()) {
            String raw = h1.text().trim().replaceFirst("^#\\d+\\.\\s*", "");
            if (!raw.isEmpty()) {
                return raw.length() > 255 ? raw.substring(0, 255) : raw;
            }
        }
        String pageTitle = doc.title();
        if (pageTitle != null && !pageTitle.trim().isEmpty()) {
            String cleaned = pageTitle.replaceAll("\\s*-\\s*Problem\\s*-\\s*QOJ.*$", "").trim();
            if (!cleaned.isEmpty()) {
                return cleaned.length() > 255 ? cleaned.substring(0, 255) : cleaned;
            }
        }
        return fallback;
    }

    private static int extractTimeLimit(String text) {
        Matcher m = TIME_LIMIT.matcher(text == null ? "" : text);
        if (m.find()) {
            double val = Double.parseDouble(m.group(1));
            String unit = m.group(2).toLowerCase(Locale.ROOT);
            int ms = "s".equals(unit) ? (int) Math.round(val * 1000.0) : (int) Math.round(val);
            if (ms >= 100 && ms <= 60000) {
                return ms;
            }
        }
        return 1000;
    }

    private static int extractMemoryLimit(String text) {
        Matcher m = MEMORY_LIMIT.matcher(text == null ? "" : text);
        if (m.find()) {
            double val = Double.parseDouble(m.group(1));
            String unit = m.group(2).toLowerCase(Locale.ROOT);
            double mb;
            if (unit.startsWith("k")) {
                mb = val / 1024.0;
            } else if (unit.startsWith("g")) {
                mb = val * 1024.0;
            } else {
                mb = val;
            }
            int rounded = (int) Math.round(mb);
            if (rounded >= 16 && rounded <= 4096) {
                return rounded;
            }
        }
        return 256;
    }
}
