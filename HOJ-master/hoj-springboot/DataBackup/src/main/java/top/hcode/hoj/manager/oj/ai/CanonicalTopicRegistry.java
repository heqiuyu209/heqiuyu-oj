package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Pattern;

/** Shared canonical topic dictionary linking learning paths, tutoring topics, and knowledge documents. */
@Component
public class CanonicalTopicRegistry {
    private static final Pattern CANONICAL_ID_PATTERN = Pattern.compile("^[a-z][a-z0-9._-]{0,79}$");

    public static final class Entry {
        public String canonicalId;
        public String name;
        public String difficultyTier;
        public List<String> tutoringCodes = new ArrayList<>();
        public List<String> learningPathLessonIds = new ArrayList<>();
        public List<String> aliases = new ArrayList<>();
    }

    private final Map<String, Entry> entriesById = new LinkedHashMap<>();
    private final Map<String, String> lookup = new HashMap<>();

    public CanonicalTopicRegistry() {
        try (InputStream input = new ClassPathResource("canonical-topics.json").getInputStream()) {
            List<Entry> loaded = new ObjectMapper().readValue(input, new TypeReference<List<Entry>>() {});
            for (Entry entry : loaded) {
                if (entry == null || !isValidCanonicalId(entry.canonicalId)) {
                    throw new IllegalStateException("规范知识点 ID 无效");
                }
                if (entriesById.putIfAbsent(entry.canonicalId, entry) != null) {
                    throw new IllegalStateException("规范知识点 ID 重复：" + entry.canonicalId);
                }
                registerLookup(entry.canonicalId, entry.canonicalId);
                registerLookup(entry.name, entry.canonicalId);
                if (entry.tutoringCodes != null) {
                    for (String code : entry.tutoringCodes) {
                        registerLookup(code, entry.canonicalId);
                    }
                }
                if (entry.learningPathLessonIds != null) {
                    for (String lessonId : entry.learningPathLessonIds) {
                        lookup.putIfAbsent(normalize(lessonId), entry.canonicalId);
                    }
                }
                if (entry.aliases != null) {
                    for (String alias : entry.aliases) {
                        lookup.putIfAbsent(normalize(alias), entry.canonicalId);
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("无法载入规范知识点字典 canonical-topics.json", e);
        }
    }

    private void registerLookup(String key, String canonicalId) {
        if (key == null || key.trim().isEmpty()) {
            return;
        }
        String normalized = normalize(key);
        lookup.putIfAbsent(normalized, canonicalId);
    }

    private static String normalize(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isValidCanonicalId(String id) {
        return id != null && CANONICAL_ID_PATTERN.matcher(id).matches();
    }

    public Entry get(String canonicalId) {
        if (canonicalId == null) {
            return null;
        }
        return entriesById.get(canonicalId.trim());
    }

    public String resolve(String codeOrTagOrLessonId) {
        if (codeOrTagOrLessonId == null || codeOrTagOrLessonId.trim().isEmpty()) {
            return null;
        }
        return lookup.get(normalize(codeOrTagOrLessonId));
    }

    public List<String> lessonIdsFor(String canonicalId) {
        Entry entry = get(canonicalId);
        if (entry == null || entry.learningPathLessonIds == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(entry.learningPathLessonIds);
    }

    public List<String> tutoringCodesFor(String canonicalId) {
        Entry entry = get(canonicalId);
        if (entry == null || entry.tutoringCodes == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(entry.tutoringCodes);
    }

    public Collection<Entry> all() {
        return Collections.unmodifiableCollection(entriesById.values());
    }
}
