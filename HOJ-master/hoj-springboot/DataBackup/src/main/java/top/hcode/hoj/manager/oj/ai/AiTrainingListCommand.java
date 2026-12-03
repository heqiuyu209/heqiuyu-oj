package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.LearningRecommendationManager;
import top.hcode.hoj.manager.oj.LearningCandidateVisibility;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AiTrainingListCommand {
    static final String PURPOSE = "TRAINING_LIST";
    static final String TOOL_NAME = "create_training_list";
    private static final Pattern COUNT = Pattern.compile("([0-9]+|[一二两三四五六七八九十百]+)\\s*道");
    final String name;
    final List<String> ids;

    private AiTrainingListCommand(String name,List<String> ids) { this.name=name; this.ids=ids; }

    static boolean requested(String text) {
        String command=AiTodoCommand.explicit(text);
        return command.matches("^(?:(?:按|根据|结合|用).{1,60}?)?(?:创建|生成|保存|做|建|选|挑|出|给|来|列|组|[一两](?:份|个)).*(?:题单|训练清单|练习清单).*")
                && !command.matches(".*(?:怎么|如何|不要|先别|不用).*(?:题单|清单).*")
                && !command.matches(".*(?:依据是什么|依据有哪些|为什么|有什么要求|是否可以).*")
                && !command.matches(".*(?:不要|不必|不用|别|暂不|先不)\\s*(?:保存|生成|创建|建立).*");
    }

    static Map<String,Object> offer(String uid,String latest,boolean external,AlgorithmCatalog catalog,
                                    LearningRecommendationManager recommender) {
        String command=AiTodoCommand.explicit(latest);
        Matcher count=COUNT.matcher(command);
        int wanted=3;
        if (count.find()) {
            String value=count.group(1);
            wanted=value.matches("[0-9]{1,3}") ? Integer.parseInt(value) : "一二三四五六七八九十".indexOf(value)+1;
            if ("两".equals(value)) wanted=2;
        }
        if (wanted<1 || wanted>6) throw new ObjectiveException(400,"一份训练清单可以保存 1–6 道题，请调整题数。");
        String group=catalog.groups().entrySet().stream().filter(g->command.contains(g.getValue()))
                .max(Comparator.comparingInt(g->g.getValue().length())).map(Map.Entry::getKey)
                .orElseGet(()->catalog.topics().stream().filter(t->command.contains(t.getName()))
                        .max(Comparator.comparingInt(t->t.getName().length())).map(AlgorithmCatalog.Topic::getGroupCode).orElse(""));
        Map<String,Object> offer=recommender.agentPool(uid,group,external);
        List<Map<String,Object>> choices=new ArrayList<>();
        for (Map<String,Object> item : PlanningData.rows(offer,"items")) {
            String title=LearningCandidateVisibility.title((String)item.get("title"));
            choices.add(PlanningData.fields("id",item.get("id"),"title",title,
                    "kind",item.get("kind"),"rating",item.get("rating"),"groups",item.get("groups")));
        }
        if (choices.isEmpty()) throw new ObjectiveException(422,"当前方向暂无可加入训练清单的公开题目。");
        return PlanningData.fields("group",group,"external",external,"fingerprint",offer.get("fingerprint"),
                "count",Math.min(wanted,choices.size()),"wanted",wanted,"choices",choices);
    }

    static AiTrainingListCommand parse(JsonNode result,Map<String,Object> offer) {
        if (result==null || !result.isObject() || result.size()!=2 || !result.path("name").isTextual()
                || !result.path("candidateIds").isArray() || result.path("candidateIds").size()!=PlanningData.number(offer.get("count")))
            throw invalid();
        String name=result.path("name").asText().trim();
        if (name.isEmpty() || name.codePointCount(0,name.length())>80 || name.indexOf('\0')>=0) throw invalid();
        List<Map<String,Object>> candidates=PlanningData.rows(offer,"choices");
        Set<String> valid=new HashSet<>();
        candidates.forEach(candidate->valid.add((String)candidate.get("id")));
        List<String> chosen=new ArrayList<>();
        for (JsonNode candidate : result.path("candidateIds")) {
            if (!candidate.isTextual() || !valid.remove(candidate.asText())) throw invalid();
            chosen.add(candidate.asText());
        }
        return new AiTrainingListCommand(name,chosen);
    }

    private static ObjectiveException invalid() { return new ObjectiveException(422,"模型返回的题名或候选题标识无效，请重试。"); }

    static ObjectNode tool(ObjectMapper json,Map<String,Object> offer) {
        int count=PlanningData.number(offer.get("count"));
        ObjectNode tool=json.createObjectNode().put("type","function");
        ObjectNode function=tool.putObject("function").put("name",TOOL_NAME)
                .put("description","从提供的候选中按练习顺序选择题目并创建个人训练清单");
        ObjectNode schema=function.putObject("parameters").put("type","object").put("additionalProperties",false);
        schema.putArray("required").add("name").add("candidateIds");
        ObjectNode props=schema.putObject("properties");
        props.putObject("name").put("type","string").put("maxLength",80);
        ObjectNode ids=props.putObject("candidateIds").put("type","array").put("uniqueItems",true).put("minItems",count).put("maxItems",count);
        com.fasterxml.jackson.databind.node.ArrayNode allowed=ids.putObject("items").put("type","string").putArray("enum");
        PlanningData.rows(offer,"choices").forEach(item->allowed.add((String)item.get("id")));
        return tool;
    }
}
