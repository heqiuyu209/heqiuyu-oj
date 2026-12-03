package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.*;

final class AiPomodoroCommand {
    static final String PURPOSE = "POMODORO";
    static final String TOOL_NAME = "adjust_pomodoro";

    static String requested(String text) {
        String command = AiTodoCommand.explicit(text);
        if (!command.contains("番茄钟") || command.matches(".*(?:不要|别|先不|不用)\\s*(?:开始|启动|暂停|继续|重置|调整|设置|改).*")
                || command.matches(".*(?:怎么|如何|要不要|有没有|多少分钟|几分钟|比较好|合适|是否).*")) return null;
        if (command.matches("^(?:暂停|停一下).*")) return "PAUSE";
        if (command.matches("^(?:继续|恢复).*")) return "RESUME";
        if (command.matches("^(?:重置|清零).*")) return "RESET";
        if (command.matches("^(?:启动|打开|开始|开[个启一]).*")) return "START";
        if (command.matches("^(?:设置|调整|修改|调|改|把|将).*(?:分钟|休息|专注|开始|启动|暂停|继续|重置).*")
                || command.matches("^番茄钟\\s*(?:开始|启动|暂停|继续|重置|设置|调整|改成|设为|调到).*")) {
            if (command.matches(".*(?:启动|开始).*")) return "START";
            if (command.matches(".*暂停.*")) return "PAUSE";
            if (command.matches(".*继续.*")) return "RESUME";
            if (command.matches(".*重置.*")) return "RESET";
            return "SET";
        }
        return null;
    }

    private static final java.util.regex.Pattern DURATION=java.util.regex.Pattern.compile(
            "(?:(专注|休息)(?:时长)?\\s*(?:改为|改成|设为|设置为|调到|为|到)?\\s*)?([0-9]+)\\s*分钟");

    static Map<String,Object> limits(String text) {
        Map<String,Object> limits=new LinkedHashMap<>();
        java.util.regex.Matcher matcher=DURATION.matcher(AiTodoCommand.normalize(text));
        while (matcher.find()) {
            int value;
            try { value=Integer.parseInt(matcher.group(2)); }
            catch (NumberFormatException e) { throw invalid(); }
            if (value<1 || value>1440) throw invalid();
            String field="休息".equals(matcher.group(1))?"restMinutes":"focusMinutes";
            Object previous=limits.put(field,value);
            if (previous!=null && !previous.equals(value)) throw invalid();
        }
        return limits;
    }

    static Map<String,Object> parse(JsonNode arguments, String expected) {
        if (arguments==null || !arguments.isObject() || !expected.equals(arguments.path("action").asText())) throw invalid();
        Set<String> fields=new HashSet<>(Arrays.asList("action","focusMinutes","restMinutes","mode"));
        arguments.fieldNames().forEachRemaining(field->{ if (!fields.contains(field)) throw invalid(); });
        Integer focus=minutes(arguments.get("focusMinutes")), rest=minutes(arguments.get("restMinutes"));
        JsonNode mode=arguments.get("mode");
        if (mode!=null && !mode.isNull() && (!mode.isTextual() || !Arrays.asList("focus","rest").contains(mode.asText()))) throw invalid();
        String selected=mode==null || mode.isNull()?null:mode.asText();
        if ("SET".equals(expected) && (selected!=null || focus==null && rest==null)
                || !Arrays.asList("SET","START").contains(expected) && (focus!=null || rest!=null || selected!=null)) throw invalid();
        return PlanningData.fields("action",expected,"focusMinutes",focus,"restMinutes",rest,"mode",selected);
    }

    static Map<String,Object> parse(JsonNode arguments,String expected,Map<String,Object> limits) {
        Map<String,Object> result=parse(arguments,expected);
        for (String field : Arrays.asList("focusMinutes","restMinutes")) {
            Object value=result.get(field);
            if (limits.containsKey(field) ? !Objects.equals(limits.get(field),value) : value!=null)
                throw new ObjectiveException(422,"模型返回的时长和这次指令不一致，请重试。");
        }
        return result;
    }

    private static Integer minutes(JsonNode value) {
        if (value==null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt()<1 || value.asInt()>1440) throw invalid();
        return value.asInt();
    }

    private static ObjectiveException invalid() { return new ObjectiveException(422,"请明确番茄钟操作，时长须为 1–1440 分钟的整数。"); }

    static ObjectNode tool(ObjectMapper json,String action) {
        ObjectNode tool=json.createObjectNode().put("type","function");
        ObjectNode function=tool.putObject("function").put("name",TOOL_NAME).put("description","调整当前浏览器的番茄钟");
        ObjectNode schema=function.putObject("parameters").put("type","object").put("additionalProperties",false);
        schema.putArray("required").add("action");
        ObjectNode props=schema.putObject("properties");
        props.putObject("action").put("type","string").putArray("enum").add(action);
        if ("START".equals(action) || "SET".equals(action)) {
            props.putObject("focusMinutes").put("type","integer").put("minimum",1).put("maximum",1440);
            props.putObject("restMinutes").put("type","integer").put("minimum",1).put("maximum",1440);
        }
        if ("START".equals(action)) props.putObject("mode").put("type","string").putArray("enum").add("focus").add("rest");
        return tool;
    }
}
