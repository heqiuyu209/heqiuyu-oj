package top.hcode.hoj.manager.oj;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.*;

/** A bounded check of the exact metadata the Worker is about to send. */
@Component
public class LearningCandidateVisibility {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private AlgorithmCatalog catalog;
    @Autowired private ProblemTagCatalog tags;

    public void verify(String uid,List<Map<String,Object>> offered,boolean externalEvidence) {
        if (offered==null || offered.isEmpty() || offered.size()>12) throw changed();
        Map<Long,Map<String,Object>> programming=new HashMap<>(), objectives=new HashMap<>();
        for (Map<String,Object> candidate : offered) {
            String[] id=String.valueOf(candidate.get("id")).split(":",-1);
            if (id.length!=2 || !id[1].matches("[1-9][0-9]{0,17}")) throw changed();
            Long key=Long.valueOf(id[1]);
            if ("PROGRAMMING".equals(id[0])) {
                if (programming.put(key,candidate)!=null) throw changed();
            } else if (externalEvidence && "OBJECTIVE".equals(id[0])) {
                if (objectives.put(key,candidate)!=null) throw changed();
            } else throw changed();
        }
        if (!programming.isEmpty()) verifyPrograms(uid,programming,externalEvidence);
        if (!objectives.isEmpty()) verifyObjectives(uid,objectives);
    }

    private void verifyPrograms(String uid,Map<Long,Map<String,Object>> offered,boolean externalEvidence) {
        String ids=in(offered.size());
        List<Map<String,Object>> current=jdbc.queryForList(LearningCandidateStore.PUBLIC_PROGRAMS
                +" AND p.id IN "+ids+(externalEvidence?"":LearningCandidateStore.UNRESERVED),params(uid,offered.keySet()));
        if (current.size()!=offered.size()) throw changed();
        Map<Long,Set<String>> groups=new HashMap<>();
        for (Map<String,Object> tag : jdbc.queryForList(LearningCandidateStore.PROGRAM_TAGS+ids,offered.keySet().toArray())) {
            addGroup(groups.computeIfAbsent(id(tag,"pid"),ignored->new HashSet<>()),(String)tag.get("name"));
        }
        for (Map<String,Object> row : current) {
            Long id=id(row,"id");
            compare(offered.get(id),(String)row.get("title"),LearningCandidateStore.rating(row.get("rating")),
                    groups.getOrDefault(id,Collections.emptySet()));
        }
    }

    private void verifyObjectives(String uid,Map<Long,Map<String,Object>> offered) {
        List<Map<String,Object>> current=jdbc.queryForList(LearningCandidateStore.PUBLIC_OBJECTIVES+" AND id IN "+in(offered.size()),
                params(uid,offered.keySet()));
        if (current.size()!=offered.size()) throw changed();
        Map<Long,List<Long>> byQuestion=new HashMap<>();
        Set<Long> tagIds=new HashSet<>();
        for (Map<String,Object> row : current) {
            try {
                JsonNode values=row.get("tag_ids")==null ? json.createArrayNode() : json.readTree(LearningCandidateStore.text(row.get("tag_ids")));
                List<Long> ids=new ArrayList<>();
                if (values.isArray()) values.forEach(value->ids.add(value.asLong()));
                tagIds.addAll(ids);
                byQuestion.put(id(row,"id"),ids);
            } catch (java.io.IOException e) { throw changed(); }
        }
        Map<Long,String> names=tags.publicTagNamesById(tagIds);
        for (Map<String,Object> row : current) {
            Long id=id(row,"id");
            Set<String> groups=new HashSet<>();
            byQuestion.get(id).forEach(tag->addGroup(groups,names.get(tag)));
            compare(offered.get(id),(String)row.get("title"),LearningCandidateStore.objectiveRating(row.get("task_rating"),json),groups);
        }
    }

    private void addGroup(Set<String> groups,String name) {
        AlgorithmCatalog.Topic topic=catalog.topicForTag(name);
        if (topic!=null) groups.add(topic.getGroupCode());
    }

    private void compare(Map<String,Object> offered,String name,Integer rating,Set<String> groups) {
        JsonNode brief=json.valueToTree(offered);
        Set<String> expected=new HashSet<>();
        brief.path("groups").forEach(group->expected.add(group.path("code").asText()));
        if (!Objects.equals(title(name),brief.path("title").asText()) || !Objects.equals(rating,offered.get("rating"))
                || !groups.equals(expected)) throw changed();
    }

    public static String title(String name) {
        return name==null ? "" : name.length()>180 ? name.substring(0,180) : name;
    }
    private static Long id(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private static String in(int size) { return "("+String.join(",",Collections.nCopies(size,"?"))+")"; }
    private static Object[] params(String uid,Collection<Long> ids) {
        List<Object> params=new ArrayList<>();
        params.add(uid);
        params.addAll(ids);
        return params.toArray();
    }
    private static ObjectiveException changed() { return new ObjectiveException(409,"候选题已更新，请重新生成训练清单。"); }
}
