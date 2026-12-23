package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgeTextCleanerTest {

    @Test
    void preservesFencedCodeBlocksAndLatexMathWhileCleaningProse() {
        String raw = "\uFEFF# 前缀和\u200B讲义   \r\n\r\n\r\n\r\n"
                + "已知区间和公式   $S_r - S_{l-1}$  和块公式：\n\n"
                + "$$\n\\sum_{i=1}^{n}   a_i = S_n\n$$\n\n"
                + "行内代码 `int   x = 1;` 也应该原样保留。\n\n"
                + "```cpp\n"
                + "int   a[100];\n\n"
                + "int main() {\n"
                + "    return  0; // keep spaces\n"
                + "}\n"
                + "```\n\n\n"
                + "结束段落。\uFFFD";

        String cleaned = KnowledgeTextCleaner.cleanMarkdown(raw);
        assertFalse(cleaned.contains("\uFEFF"));
        assertFalse(cleaned.contains("\u200B"));
        assertFalse(cleaned.contains("\uFFFD"));
        assertFalse(cleaned.contains("\r"));
        assertTrue(cleaned.contains("已知区间和公式 $S_r - S_{l-1}$ 和块公式："));
        assertTrue(cleaned.contains("$$\n\\sum_{i=1}^{n}   a_i = S_n\n$$"));
        assertTrue(cleaned.contains("`int   x = 1;`"));
        assertTrue(cleaned.contains("```cpp\nint   a[100];\n\nint main() {\n    return  0; // keep spaces\n}\n```"));
        assertFalse(cleaned.contains("\n\n\n"));
        assertTrue(cleaned.endsWith("结束段落。"));
    }

    @Test
    void cleanPdfContentStripsPageNoiseMergesCjkWrapsAndPreservesPageCount() {
        String pdf = "第 1 页\n"
                + "前缀和可以快速\n"
                + "计算区间和结果。\n"
                + "- 1 -\n"
                + "\n\f\n"
                + "Page 2 of 3\n"
                + "\n\f\n"
                + "# 二分答案\n"
                + "- 第一个条件\n"
                + "第二个条件不合并。";

        KnowledgeTextCleaner.PdfCleanResult result = KnowledgeTextCleaner.cleanPdfContent(pdf);
        String[] pages = result.content.split("\n\f\n", -1);
        assertEquals(3, pages.length);
        assertEquals("前缀和可以快速计算区间和结果。", pages[0]);
        assertEquals("", pages[1]);
        assertEquals(Arrays.asList(2), result.emptyPages);
        assertTrue(pages[2].contains("# 二分答案\n- 第一个条件\n第二个条件不合并。"));
    }

    @Test
    void cleanPdfContentFallsBackSafelyIfCleaningEmptiesAllPages() {
        String onlyPageMarkers = "第 1 页\n\f\n- 2 -";
        KnowledgeTextCleaner.PdfCleanResult result = KnowledgeTextCleaner.cleanPdfContent(onlyPageMarkers);
        assertEquals(onlyPageMarkers, result.content);
        assertTrue(result.emptyPages.isEmpty());
    }

    @Test
    void cleanSubtitleTextAndTranscriptJsonRemovesCjkSpaces() {
        assertEquals("前缀和与差分复杂度 O(n)",
                KnowledgeTextCleaner.cleanSubtitleText("前 缀 和\u3000与 差\u200B分   复杂度 O(n) \n"));

        String json = "{\"schema\":1,\"durationMs\":10000,\"segments\":[{\"startMs\":0,\"endMs\":4000,\"text\":\"前 缀 和   算法\"},{\"startMs\":4000,\"endMs\":8000,\"text\":\"\u200B  \"}]}";
        String cleaned = KnowledgeTextCleaner.cleanVideoTranscriptJson(json, new ObjectMapper());
        VideoTranscript transcript = VideoTranscript.parse(cleaned);
        assertEquals(1, transcript.segments.size());
        assertEquals("前缀和算法", transcript.segments.get(0).text);
    }

    @Test
    void cleanSubtitleTextCollapsesHallucinationLoopsAndPreservesNumbers() {
        assertEquals("", KnowledgeTextCleaner.cleanSubtitleText("远远远远远远远远远远"));
        assertEquals("这是暴力的地界",
                KnowledgeTextCleaner.cleanSubtitleText("远远远远远远远远远远 这是暴力的地界"));
        String loop = "Dijkstra, Bellman-Ford, Fenwick, Dijkstra, Bellman-Ford, Fenwick, "
                + "Dijkstra, Bellman-Ford, Fenwick, Dijkstra, Bellman-Ford, Fenwick";
        assertEquals("", KnowledgeTextCleaner.cleanSubtitleText(loop));
        assertEquals("模数取 1000000007 和 998244353",
                KnowledgeTextCleaner.cleanSubtitleText("模数取 1000000007 和 998244353"));

        String json = "{\"schema\":1,\"durationMs\":15000,\"segments\":["
                + "{\"startMs\":0,\"endMs\":5000,\"text\":\"" + loop + "\"},"
                + "{\"startMs\":5000,\"endMs\":10000,\"text\":\"远远远远远远远远 优先队列复杂度 O(m log m)\"}"
                + "]}";
        VideoTranscript cleaned = VideoTranscript.parse(
                KnowledgeTextCleaner.cleanVideoTranscriptJson(json, new ObjectMapper()));
        assertEquals(1, cleaned.segments.size());
        assertEquals("优先队列复杂度 O(m log m)", cleaned.segments.get(0).text);
    }
}
