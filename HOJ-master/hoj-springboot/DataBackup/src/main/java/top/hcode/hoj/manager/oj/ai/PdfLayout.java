package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;

/** Navigation metadata comes from the original file, never the upload form. */
final class PdfLayout {
    private static final int JSON_LIMIT = 160000;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private PdfLayout() { }

    static void validate(JsonNode layout, int pages, List<Integer> empty) {
        if (layout == null) return;
        if (!layout.isObject() || layout.size() != 3 || layout.toString().length() > JSON_LIMIT)
            throw new IllegalArgumentException("Invalid PDF layout");
        JsonNode outline = layout.path("outline");
        if (!outline.isArray() || outline.size() > 300) throw new IllegalArgumentException("Invalid PDF outline");
        int previous = 1;
        for (JsonNode topic : outline) {
            int page = integer(topic.path("page"), previous, pages);
            integer(topic.path("level"), 1, 8);
            String title = topic.path("title").asText("");
            if (!topic.isObject() || topic.size() != 3 || !topic.path("title").isTextual()
                    || title.trim().isEmpty() || title.codePointCount(0, title.length()) > 160
                    || title.chars().anyMatch(ch -> ch < 32))
                throw new IllegalArgumentException("Invalid PDF topic");
            previous = page;
        }
        validatePages(layout.path("tocPages"), pages, empty);
        validatePages(layout.path("visualPages"), pages, null);
    }

    private static void validatePages(JsonNode array, int max, List<Integer> allowed) {
        if (!array.isArray() || array.size() > max) throw new IllegalArgumentException("Invalid PDF pages");
        int previous = 0;
        for (JsonNode entry : array) {
            int page = integer(entry, previous + 1, max);
            if (allowed != null && !allowed.contains(page)) throw new IllegalArgumentException("Invalid contents page");
            previous = page;
        }
    }

    static int integer(JsonNode value, int min, int max) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < min || value.asInt() > max)
            throw new IllegalArgumentException("Invalid number");
        return value.asInt();
    }

    static JsonNode read(String value, int pages) {
        if (value == null) return null;
        if (value.length() > JSON_LIMIT) throw new IllegalArgumentException("Invalid PDF layout");
        try {
            JsonNode result = JSON.readTree(value);
            validate(result, pages, null);
            return result;
        } catch (IOException error) {
            throw new IllegalArgumentException("Invalid PDF layout", error);
        }
    }

    static String sectionTitleForPage(JsonNode layout, int page) {
        if (layout == null || page < 1) return null;
        JsonNode outline = layout.path("outline");
        if (!outline.isArray()) return null;
        String matched = null;
        for (JsonNode topic : outline) {
            if (!topic.isObject()) continue;
            JsonNode p = topic.path("page");
            if (!p.isIntegralNumber() || !p.canConvertToInt()) continue;
            int topicPage = p.asInt();
            if (topicPage > page) break;
            String title = topic.path("title").asText("").trim();
            if (!title.isEmpty()) matched = title;
        }
        return matched;
    }
}
