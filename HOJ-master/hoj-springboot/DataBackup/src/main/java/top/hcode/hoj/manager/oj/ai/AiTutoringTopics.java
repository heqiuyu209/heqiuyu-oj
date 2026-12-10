package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.pojo.dto.AiDTO;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AiTutoringTopics {
    public static final class Topic {
        public String code;
        public String name;
        public String exercise;
        public List<String> aliases;
        public List<String> requires;
    }

    @Autowired(required = false)
    private AlgorithmCatalog catalog;

    private final Map<String, Topic> topics = new LinkedHashMap<>();
    private final Map<String, String> aliases = new HashMap<>();
    private final Map<String, Pattern> mentions = new LinkedHashMap<>();

    public AiTutoringTopics() {
        try (InputStream input = new ClassPathResource("ai-tutoring-topics.json").getInputStream()) {
            List<Topic> source = new ObjectMapper().readValue(input, new TypeReference<List<Topic>>() {});
            for (Topic topic : source) {
                if (topics.putIfAbsent(topic.code, topic) != null) throw new IllegalStateException("助教知识点编号重复");
                List<String> names = new ArrayList<>(topic.aliases);
                names.add(topic.name);
                names.add(topic.code);
                for (String name : names) {
                    String previous = aliases.putIfAbsent(normalize(name), topic.code);
                    if (previous != null && !previous.equals(topic.code)) throw new IllegalStateException("助教知识点别名重复");
                }
                List<String> parts = new ArrayList<>();
                for (String name : names) {
                    String pattern = Pattern.quote(name);
                    if (name.matches("(?i)[a-z0-9_-]+")) pattern = "(?<![a-z0-9_])" + pattern + "(?![a-z0-9_])";
                    parts.add(pattern);
                }
                mentions.put(topic.code, Pattern.compile(String.join("|", parts), Pattern.CASE_INSENSITIVE));
            }
            for (String code : topics.keySet()) visit(code, new LinkedHashSet<>(), new HashSet<>());
        } catch (IOException e) {
            throw new IllegalStateException("无法载入助教先修知识点", e);
        }
    }

    Topic get(String code) { return topics.get(code); }

    String forTag(String tag) {
        if (tag == null) return null;
        String direct = aliases.get(normalize(tag));
        if (direct != null) return direct;
        if (catalog == null) return null;
        AlgorithmCatalog.Topic mapped = catalog.topicForTag(tag);
        return mapped != null && topics.containsKey(mapped.getCode()) ? mapped.getCode() : null;
    }

    private static String normalize(String text) { return text.trim().toLowerCase(Locale.ROOT); }

    List<Topic> ordered(List<String> targets) {
        Set<String> ordered = new LinkedHashSet<>();
        for (String target : targets) visit(target, ordered, new HashSet<>());
        List<Topic> result = new ArrayList<>();
        for (String code : ordered) result.add(topics.get(code));
        return result;
    }

    private void visit(String code, Set<String> ordered, Set<String> visiting) {
        if (ordered.contains(code)) return;
        Topic topic = topics.get(code);
        if (topic == null || !visiting.add(code)) throw new IllegalStateException("助教先修知识点存在缺项或循环依赖");
        for (String required : topic.requires) visit(required, ordered, visiting);
        visiting.remove(code);
        ordered.add(code);
    }

    Set<String> mentioned(String text) {
        Set<String> result = new LinkedHashSet<>();
        mentions.forEach((code, pattern) -> { if (pattern.matcher(text).find()) result.add(code); });
        return result;
    }

    Map<String, String> selfReported(List<AiDTO.Message> messages) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = Math.max(0, messages.size() - 5); i < messages.size(); i += 2) {
            String text = AiTutoringIntent.prose(messages.get(i).getContent());
            Matcher matcher = AiTutoringIntent.STUDY_PROGRESS.matcher(text);
            while (matcher.find()) {
                String report = matcher.group();
                String object = text.substring(matcher.end()).split("[，。！？；,.!?;]|但是|这题|本题|该题|怎么|如何", 2)[0];
                String state = report.matches(".*(?:不会|不太会|不懂|没学).*") ? "自述需要学习"
                        : report.matches(".*(?:刚|才|只学到).*") ? "自述正在学习" : "自述学过";
                for (String code : mentioned(object)) result.put(code, state);
            }
        }
        return result;
    }
}
