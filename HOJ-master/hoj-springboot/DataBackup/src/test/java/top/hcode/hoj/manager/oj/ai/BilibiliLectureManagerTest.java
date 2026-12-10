package top.hcode.hoj.manager.oj.ai;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import top.hcode.hoj.common.exception.ObjectiveException;
import static org.junit.jupiter.api.Assertions.*;

class BilibiliLectureManagerTest {
    static final String ID = "BV1UG4y1B7ur";
    static final String URL = "https://www.bilibili.com/video/" + ID;
    static class Fixture extends BilibiliLectureManager {
        final List<String> paths = new ArrayList<>();
        long playerCid = 22;
        protected byte[] read(URI uri, boolean redirectOnly) {
            paths.add(uri.toString());
            String value;
            if (uri.getPath().endsWith("/view")) value = "{\"code\":0,\"data\":{\"bvid\":\"" + ID + "\",\"title\":\"课程\",\"pages\":[{\"page\":1,\"cid\":11},{\"page\":2,\"cid\":22,\"part\":\"第二节\"}]}}";
            else if (uri.getPath().endsWith("/v2")) value = "{\"code\":0,\"data\":{\"bvid\":\"" + ID + "\",\"cid\":" + playerCid + ",\"subtitle\":{\"subtitles\":[{\"lan\":\"zh-CN\",\"subtitle_url\":\"https://aisubtitle.hdslb.com/subtitle/test\"}]}}}";
            else value = "{\"body\":[{\"from\":7.5,\"to\":12,\"content\":\"区间和\"}]}";
            return value.getBytes(StandardCharsets.UTF_8);
        }
    }
    @Test void selectedPartKeepsItsOwnCaptionTimelineAndCanonicalSource() {
        Fixture source = new Fixture();
        Map<String,Object> draft = source.preview(URL + "?t=7.6&p=2");
        assertEquals(URL + "/?p=2", draft.get("url"));
        assertTrue(draft.get("title").toString().contains("第二节"));
        assertEquals("区间和", ((Map<?,?>)((List<?>)draft.get("segments")).get(0)).get("text"));
        assertTrue(source.paths.get(1).contains("cid=22"));
    }
    @Test void mismatchedPartOrUnrecognizedUrlIsRejected() {
        Fixture source = new Fixture();
        assertThrows(ObjectiveException.class, () -> source.preview("https://example.test/video/" + ID));
        assertTrue(source.paths.isEmpty());
        source.playerCid = 11;
        assertThrows(ObjectiveException.class, () -> source.preview(URL + "?p=2"));
        assertEquals(2, source.paths.size());
    }
}
