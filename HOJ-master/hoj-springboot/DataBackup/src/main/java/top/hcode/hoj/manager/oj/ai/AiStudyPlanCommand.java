package top.hcode.hoj.manager.oj.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import top.hcode.hoj.common.exception.ObjectiveException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

final class AiStudyPlanCommand {
    static final String PURPOSE="CHAT_PLAN";
    static final String TOOL="prepare_study_plan";
    static final int MAX_SLOTS=14;
    private static final Pattern MINUTES=Pattern.compile("([0-9]+)\\s*分钟|半(?:个)?小时");
    private static final Pattern DAYS=Pattern.compile("(?:未来|接下来(?:的)?|从今天起)\\s*([0-9]+)\\s*天");
    private static final Pattern DATE=Pattern.compile("(?<![0-9])[0-9]{4}-[0-9]{2}-[0-9]{2}(?![0-9])");
    private static final String DAY="[0-9]{4}-[0-9]{2}-[0-9]{2}|今天|明天|(?:下|本|这)?(?:周|星期)[一二三四五六日天]";
    private static final Pattern SOURCE=Pattern.compile("^(?:把|将)?\\s*(?:(?:这份|当前)?(?:学习)?(?:方案|计划|安排)(?:里|内|中)(?:的)?)?("+
            DAY+"|第(?:[0-9]{1,2}|[一二三四五六七八九]|十[一二三四]?)\\s*[天项条])(?:的)?\\s*(?=待办|内容|改|换|挪|移|调|删|取消|去掉|减|缩短|延长|提前|顺延|推迟)");
    private static final Pattern DESTINATION=Pattern.compile("(?:挪到|移到|改到|改期到|换到|调到|顺延到|提前到|推迟到)\\s*("+DAY+")");

    static Map<String,Object> constraints(String text,LocalDate today,boolean editing) {
        String normalized=AiTodoCommand.normalize(text);
        Set<Integer> budgets=new LinkedHashSet<>();
        Matcher minutes=MINUTES.matcher(normalized);
        while (minutes.find()) budgets.add(minutes.group(1)==null?30:positive(minutes.group(1),480));
        Integer budget=budgets.size()==1 ? budgets.iterator().next() : null;
        List<String> dates=new ArrayList<>();
        LocalDate start=null, end=null;
        boolean daily=normalized.matches(".*(?:每天|每日|每一天).*");
        if (!editing) {
            if (normalized.matches(".*(?:下周|下星期).*")) {
                start=today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
                end=start.plusDays(6);
            } else if (normalized.matches(".*(?:本周|这周|本星期).*")) {
                start=today;
                end=today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            }
            Matcher duration=DAYS.matcher(normalized);
            if (duration.find()) {
                start=today;
                end=start.plusDays(positive(duration.group(1),MAX_SLOTS)-1L);
            }
            Matcher explicit=DATE.matcher(normalized);
            SortedSet<LocalDate> mentioned=new TreeSet<>();
            while (explicit.find()) mentioned.add(PlanningCommand.future(explicit.group(),today));
            if (daily && mentioned.size()==2) {
                start=mentioned.first();
                end=mentioned.last();
            }
            if (daily && start!=null) {
                for (LocalDate day=start;!day.isAfter(end);day=day.plusDays(1)) {
                    if (dates.size()==MAX_SLOTS) throw invalid("每份方案最多安排 14 个训练时段，请缩小日期范围。");
                    dates.add(day.toString());
                }
            } else if (!mentioned.isEmpty()) {
                mentioned.forEach(date->dates.add(date.toString()));
            } else if (start==null && normalized.contains("明天")) {
                dates.add(today.plusDays(1).toString());
            } else if (start==null && normalized.contains("今天")) {
                dates.add(today.toString());
            } else if (daily && start==null) {
                throw invalid("请告诉我学习计划要从哪天排到哪天。");
            }
        }
        return fields("today",today.toString(),"start",start==null?null:start.toString(),
                "end",end==null?null:end.toString(),"dates",dates,"minutes",budget,
                "allMinutes",editing && budget!=null && normalized.matches(".*(?:每天|每日|每项|全部).*"));
    }

    private static int positive(String text,int max) {
        try {
            int value=Integer.parseInt(text);
            if (value>=1 && value<=max) return value;
        } catch (NumberFormatException ignored) { }
        throw invalid("学习计划的天数或时长超出了支持范围。");
    }

    static List<Map<String,Object>> parse(JsonNode result,String operation,Map<String,Object> limits,
                                          List<Map<String,Object>> previous,String latest) {
        boolean editing="EDIT".equals(operation);
        String key=editing?"edits":"slots";
        if (result==null || !result.isObject() || result.size()!=1 || !result.path(key).isArray()
                || result.path(key).size()<1 || result.path(key).size()>MAX_SLOTS)
            throw invalid("学习方案应包含完整的日期、活动和分钟数。");
        LocalDate today=LocalDate.parse((String)limits.get("today"));
        Map<Integer,Map<String,Object>> slots=new LinkedHashMap<>();
        previous.forEach(slot->slots.put(number(slot.get("slotId")),new LinkedHashMap<>(slot)));
        int next=slots.keySet().stream().mapToInt(Integer::intValue).max().orElse(0)+1;
        Set<Integer> changed=new HashSet<>();
        Integer budget=(Integer)limits.get("minutes");
        String request=AiTodoCommand.normalize(latest);
        Map<Integer,LocalDate> named=editing?namedEdits(request,previous,today):Collections.emptyMap();
        boolean add=request.matches(".*(?:增加|添加|加一|补一|再加).*");
        boolean remove=request.matches(".*(?:删除|删掉|取消|去掉|移除).*");
        boolean dateChange=request.matches(".*(?:挪|移|改期|改到|换到|调到|顺延|提前|推迟|对调|互换).*");
        boolean titleChange=request.matches(".*(?:内容|改学|改练|换成练|换成学|主题|科目).*")
                || !dateChange && budget==null && !add && !remove;
        for (JsonNode item : result.path(key)) {
            if (!item.isObject()) throw invalid("学习安排格式无效。");
            Set<String> allowed=new HashSet<>(Arrays.asList("date","title","minutes"));
            if (editing) allowed.addAll(Arrays.asList("slotId","remove"));
            item.fieldNames().forEachRemaining(field->{ if (!allowed.contains(field)) throw invalid("学习安排包含未知字段。"); });
            if (!editing) {
                slots.put(next,slot(next,item,today));
                next++;
                continue;
            }
            JsonNode identity=item.path("slotId");
            if (!identity.isIntegralNumber() || !identity.canConvertToInt() || identity.asInt()<0)
                throw invalid("请选择方案中要调整的时段。");
            int slotId=identity.asInt();
            if (slotId==0) {
                if (!add || item.has("remove")) throw invalid("请明确要求增加学习时段。");
                slots.put(next,slot(next,item,today));
                next++;
                continue;
            }
            Map<String,Object> target=slots.get(slotId);
            if (target==null || !changed.add(slotId)) throw invalid("学习时段已变化或被重复调整。");
            if (item.has("remove")) {
                if (!remove || !item.path("remove").isBoolean() || !item.path("remove").asBoolean() || item.size()!=2)
                    throw invalid("请明确要求删除指定时段。");
                slots.remove(slotId);
                continue;
            }
            if (item.size()==1) throw invalid("请说明要修改这项安排的内容、日期或时长。");
            if (item.has("title")) {
                if (!titleChange) throw invalid("模型返回的内容变更超出了本次调整范围。");
                target.put("title",title(item));
            }
            if (item.has("date")) {
                if (!dateChange) throw invalid("模型返回的改期超出了本次调整范围。");
                target.put("date",date(item,today));
            }
            if (item.has("minutes")) {
                int requested=duration(item);
                if (budget==null || budget!=requested) throw invalid("时长变更与本次指定的分钟数不一致。");
                target.put("minutes",requested);
            }
        }
        if (!named.isEmpty() && !changed.equals(named.keySet()))
            throw invalid("调整的时段和你指定的安排不一致，请重试。");
        for (Map.Entry<Integer,LocalDate> edit : named.entrySet()) {
            Map<String,Object> slot=slots.get(edit.getKey());
            if (edit.getValue()!=null && (slot==null || !edit.getValue().toString().equals(slot.get("date"))))
                throw invalid("模型返回的改期和你指定的日期不一致，请重试。");
        }
        List<Map<String,Object>> resultSlots=new ArrayList<>(slots.values());
        resultSlots.sort(Comparator.comparing(slot->(String)slot.get("date")));
        if (resultSlots.isEmpty() || resultSlots.size()>MAX_SLOTS) throw invalid("学习方案应包含 1–14 个时段。");
        Set<String> dates=new TreeSet<>();
        for (Map<String,Object> slot : resultSlots) {
            String date=(String)slot.get("date");
            if (!dates.add(date)) throw invalid("同一天已有学习安排，请选择另一天，或明确要求互换时段。");
            if (!editing) {
                String start=(String)limits.get("start"), end=(String)limits.get("end");
                if (start!=null && date.compareTo(start)<0 || end!=null && date.compareTo(end)>0)
                    throw invalid("学习安排超出了指定日期范围。");
            }
            if (budget!=null && (!editing || Boolean.TRUE.equals(limits.get("allMinutes"))) && budget!=number(slot.get("minutes")))
                throw invalid("方案中的时长与指定的分钟数不一致。");
        }
        List<?> expected=(List<?>)limits.get("dates");
        if (!editing && !expected.isEmpty() && !expected.equals(new ArrayList<>(dates)))
            throw invalid("学习方案缺少指定日期或多排了日期，请重新生成。");
        return resultSlots;
    }

    private static Map<Integer,LocalDate> namedEdits(String request,List<Map<String,Object>> slots,LocalDate today) {
        Map<Integer,LocalDate> result=new HashMap<>();
        for (String clause : AiLearningIntent.clauses(request)) {
            String text=AiTodoCommand.explicit(clause);
            if (text.isEmpty()) continue;
            Matcher source=SOURCE.matcher(text);
            if (!source.find()) return Collections.emptyMap();
            Map<String,Object> slot=findSlot(source.group(1),slots,today);
            Matcher destination=DESTINATION.matcher(text);
            LocalDate original=LocalDate.parse((String)slot.get("date"));
            result.put(number(slot.get("slotId")),destination.find()?namedDay(destination.group(1),today,original):null);
        }
        return result;
    }

    private static Map<String,Object> findSlot(String reference,List<Map<String,Object>> slots,LocalDate today) {
        if (reference.startsWith("第")) {
            String number=reference.substring(1,reference.length()-1).trim();
            int index;
            if (number.matches("[0-9]+")) index=Integer.parseInt(number);
            else if ("十".equals(number)) index=10;
            else if (number.startsWith("十")) index=11+"一二三四".indexOf(number.charAt(1));
            else index=1+"一二三四五六七八九".indexOf(number);
            if (index>0 && index<=slots.size()) return slots.get(index-1);
        } else {
            Map<String,Object> found=null;
            for (Map<String,Object> slot : slots) {
                LocalDate date=LocalDate.parse((String)slot.get("date"));
                if (!date.equals(namedDay(reference,today,date))) continue;
                if (found!=null) throw invalid("方案里有多个符合的日期，请写明具体日期。");
                found=slot;
            }
            if (found!=null) return found;
        }
        throw invalid("方案里没有指定的学习时段，请查看当前方案后重试。");
    }

    private static LocalDate namedDay(String reference,LocalDate today,LocalDate week) {
        if (DATE.matcher(reference).matches()) return PlanningCommand.date(reference);
        if ("今天".equals(reference)) return today;
        if ("明天".equals(reference)) return today.plusDays(1);
        LocalDate monday;
        if (reference.startsWith("下")) monday=today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        else if (reference.startsWith("本") || reference.startsWith("这")) monday=today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        else monday=week.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        int day="一二三四五六日天".indexOf(reference.charAt(reference.length()-1));
        return monday.plusDays(Math.min(day,6));
    }

    private static Map<String,Object> slot(int id,JsonNode item,LocalDate today) {
        return fields("slotId",id,"title",title(item),"date",date(item,today),"minutes",duration(item));
    }

    private static String title(JsonNode item) {
        if (!item.path("title").isTextual()) throw invalid("每项安排需要学习内容。");
        return LearningAccountTasks.todoTitle(item.path("title").asText());
    }

    private static String date(JsonNode item,LocalDate today) {
        if (!item.path("date").isTextual()) throw invalid("每项安排需要日期。");
        return PlanningCommand.future(item.path("date").asText(),today).toString();
    }

    private static int duration(JsonNode item) {
        JsonNode value=item.path("minutes");
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt()<1 || value.asInt()>480)
            throw invalid("每项安排需要 1–480 分钟的时长。");
        return value.asInt();
    }

    private static ObjectiveException invalid(String message) { return new ObjectiveException(422,message); }

    static ObjectNode tool(ObjectMapper json,String operation) {
        boolean editing="EDIT".equals(operation);
        String key=editing?"edits":"slots";
        ObjectNode tool=json.createObjectNode().put("type","function");
        ObjectNode function=tool.putObject("function").put("name",TOOL)
                .put("description",editing?"调整现有学习方案中的指定时段":"生成供学生查看的学习方案");
        ObjectNode params=function.putObject("parameters").put("type","object").put("additionalProperties",false);
        params.putArray("required").add(key);
        ObjectNode slot=params.putObject("properties").putObject(key).put("type","array").put("maxItems",MAX_SLOTS)
                .putObject("items").put("type","object").put("additionalProperties",false);
        ObjectNode properties=slot.putObject("properties");
        properties.putObject("title").put("type","string");
        properties.putObject("date").put("type","string");
        properties.putObject("minutes").put("type","integer");
        if (editing) {
            properties.putObject("slotId").put("type","integer");
            properties.putObject("remove").put("type","boolean");
            slot.putArray("required").add("slotId");
        } else slot.putArray("required").add("title").add("date").add("minutes");
        return tool;
    }
}
