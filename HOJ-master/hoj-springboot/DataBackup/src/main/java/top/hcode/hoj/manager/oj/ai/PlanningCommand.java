package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

/** The provider can propose constraints only. Owner, candidate IDs and revision come from HOJ. */
public final class PlanningCommand {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Set<String> FIELDS = new HashSet<>(Arrays.asList(
            "operation", "topic", "dates", "minutes", "fromDate", "toDate", "reading"));
    public String operation, topic, fromDate, toDate, reading;
    public List<String> dates;
    public int minutes;

    public static PlanningCommand parse(JsonNode input, LocalDate today) {
        if (input == null || !input.isObject()) throw bad();
        Iterator<String> names = input.fieldNames();
        while (names.hasNext()) if (!FIELDS.contains(names.next())) throw bad();
        PlanningCommand command = new PlanningCommand();
        command.operation = string(input, "operation", 12);
        if ("MOVE".equals(command.operation)) {
            if (input.has("dates") || input.has("minutes") || input.has("reading") || input.has("topic")) throw bad();
            command.fromDate = date(string(input, "fromDate", 10)).toString();
            command.toDate = future(string(input, "toDate", 10), today).toString();
            return command;
        }
        if (!"CREATE".equals(command.operation) || input.has("fromDate") || input.has("toDate")) throw bad();
        command.topic = string(input, "topic", 80);
        command.reading = string(input, "reading", 160);
        JsonNode minutes = input.path("minutes"), days = input.path("dates");
        if (!minutes.isIntegralNumber() || !minutes.canConvertToInt() || minutes.asInt() < 1 || minutes.asInt() > 480
                || !days.isArray() || days.size() == 0 || days.size() > 14) throw bad();
        command.minutes = minutes.asInt();
        SortedSet<String> sorted = new TreeSet<>();
        for (JsonNode day : days) {
            if (!day.isTextual() || !sorted.add(future(day.textValue(), today).toString())) throw bad();
        }
        command.dates = new ArrayList<>(sorted);
        return command;
    }

    Map<String,Object> normalized() {
        if ("MOVE".equals(operation)) return PlanningData.fields("operation",operation,"fromDate",fromDate,"toDate",toDate);
        return PlanningData.fields("operation",operation,"topic",topic,"reading",reading,"dates",dates,"minutes",minutes);
    }

    private static String string(JsonNode input, String field, int limit) {
        JsonNode value = input.get(field);
        if (value == null || value.isNull()) return "";
        if (!value.isTextual() || value.textValue().length() > limit) throw bad();
        return value.textValue().trim();
    }
    public static LocalDate date(String value) {
        try { return LocalDate.parse(value); }
        catch (DateTimeParseException | NullPointerException ex) { throw bad(); }
    }
    public static LocalDate future(String value, LocalDate today) {
        LocalDate day = date(value);
        if (day.isBefore(today) || day.isAfter(today.plusDays(366))) throw bad();
        return day;
    }
    private static ObjectiveException bad() {
        return new ObjectiveException(400, "请在表单补齐训练日期、1–480 分钟预算，或选择要调整的两个日期");
    }

    public static ObjectNode tool(ObjectMapper json) {
        ObjectNode tool = json.createObjectNode();
        tool.put("type", "function");
        ObjectNode fn = tool.putObject("function");
        fn.put("name", "draft_training_plan");
        fn.put("description", "提取学生明确给出的训练约束。日期用 YYYY-MM-DD，缺少必要约束时请求补充。");
        ObjectNode schema = fn.putObject("parameters");
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        ObjectNode props = schema.putObject("properties");
        props.putObject("operation").put("type", "string").putArray("enum").add("CREATE").add("MOVE");
        for (String field : Arrays.asList("topic", "fromDate", "toDate", "reading"))
            props.putObject(field).put("type", "string");
        props.putObject("dates").put("type", "array").putObject("items").put("type", "string");
        props.putObject("minutes").put("type", "integer");
        schema.putArray("required").add("operation");
        return tool;
    }
}
