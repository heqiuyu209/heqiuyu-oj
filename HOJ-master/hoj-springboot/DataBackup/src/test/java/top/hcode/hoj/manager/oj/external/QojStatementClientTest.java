package top.hcode.hoj.manager.oj.external;

import org.junit.jupiter.api.Test;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.pojo.dto.RemoteStatementDTO.Content;
import top.hcode.hoj.utils.Constants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class QojStatementClientTest {

    @Test
    public void parsesProblemAndContestIdentifiersAndUrls() {
        QojStatementClient.ParsedRef p1 = QojStatementClient.parseKeyFromInput("1234");
        assertEquals("qoj:problem:1234", p1.problemKey);
        assertEquals("QOJ-1234", p1.displayId);
        assertEquals("https://qoj.ac/problem/1234", p1.sourceUrl);

        QojStatementClient.ParsedRef p2 = QojStatementClient.parseKeyFromInput("https://qoj.ac/contest/1800/problem/9401");
        assertEquals("qoj:contest:1800:problem:9401", p2.problemKey);
        assertEquals("QOJ-1800-9401", p2.displayId);
        assertEquals("https://qoj.ac/contest/1800/problem/9401", p2.sourceUrl);

        QojStatementClient.ParsedRef p3 = QojStatementClient.parseKeyFromInput("QOJ-1800-9401");
        assertEquals("qoj:contest:1800:problem:9401", p3.problemKey);

        assertEquals("qoj:problem:1234", ProblemIdentity.local(1L, "QOJ-1234", true));
        assertEquals("qoj:contest:1800:problem:9401", ProblemIdentity.local(2L, "QOJ-1800-9401", true));
        assertTrue(Constants.RemoteOJ.isRemoteOJ("QOJ"));
        assertEquals(Constants.RemoteOJ.QOJ, Constants.RemoteOJ.getRemoteOJ("QOJ"));
    }

    @Test
    public void rejectsNonQojHostsAndInvalidKeys() {
        assertThrows(ObjectiveException.class, () -> QojStatementClient.parseKeyFromInput("https://evil.example/problem/1"));
        assertThrows(ObjectiveException.class, () -> QojStatementClient.parseKeyFromInput("http://qoj.ac/problem/1"));
        assertThrows(ObjectiveException.class, () -> QojStatementClient.parseKey("cf:contest:1:A"));
    }

    @Test
    public void parsesUojStyleHtmlStatementAndSamples() {
        String html = "<html><head><title>Sample QOJ Task - Problem - QOJ</title></head><body>"
                + "<div class='uoj-content'>"
                + "<h1 class='page-header'>#9401. Sum of Two</h1>"
                + "<p>Time Limit: 2 s Memory Limit: 512 MiB</p>"
                + "<article>"
                + "<h2>Description</h2><p>Compute a + b.</p>"
                + "<h2>Input</h2><p>Two integers.</p>"
                + "<h2>Output</h2><p>One integer.</p>"
                + "<h2>Sample Input</h2><pre>1 2</pre>"
                + "<h2>Sample Output</h2><pre>3</pre>"
                + "<h2>Hint</h2><p>Use 64-bit integer.</p>"
                + "</article></div></body></html>";

        Content content = QojStatementClient.preview(html, "qoj:contest:1800:problem:9401");
        assertEquals("Sum of Two", content.getTitle());
        assertEquals(Integer.valueOf(2000), content.getTimeLimit());
        assertEquals(Integer.valueOf(512), content.getMemoryLimit());
        assertTrue(content.getDescription().contains("Compute a + b."));
        assertTrue(content.getInput().contains("Two integers."));
        assertTrue(content.getOutput().contains("One integer."));
        assertEquals("<input>1 2</input><output>3</output>", content.getExamples());
        assertTrue(content.getHint().contains("64-bit integer."));
    }
}
