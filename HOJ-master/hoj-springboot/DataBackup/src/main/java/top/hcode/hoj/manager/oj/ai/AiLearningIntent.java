package top.hcode.hoj.manager.oj.ai;

import top.hcode.hoj.common.exception.ObjectiveException;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Selects an explicitly requested action before allowing a model to propose parameters. */
final class AiLearningIntent {
    private static final Pattern SEPARATOR=Pattern.compile("[,，;；。]|并且|然后|(?=顺便)|(?:并|和|再)(?=\\s*(?:请|帮我|启动|开启|开始|暂停|继续|恢复|重置|设置|调整|把|将|创建|保存|生成|安排|执行|加个|添加|画图|绘制|续画|扩展))");
    private static final String PLAN_REFERENCE="(?:这份|这个|这些|当前|刚才的|刚刚的|上面的|上述|最新的)";
    private static final String PLAN_NAME="(?:学习|复习|训练)?(?:计划|方案|安排)";
    private static final Pattern CONFIRM=Pattern.compile("^(?:(?:可以|好(?:的)?|同意|行)[,，\\s]*)?"
            +"(?:确认)?(?:执行(?:一下|"+PLAN_REFERENCE+"?"+PLAN_NAME+")?"
            +"|(?:就)?(?:照|按)"+PLAN_REFERENCE+"?"+PLAN_NAME+"?(?:来|执行)"
            +"|(?:把|将|(?:就)?按)"+PLAN_REFERENCE+"?"+PLAN_NAME+"(?:全部|都)?(?:保存|加入|加|写入|放|列入)(?:到|进)?(?:我的|账户)?待办)(?:吧)?$");
    enum Kind { TODO, POMODORO, TRAINING_LIST, PROPOSE, EDIT, CONFIRM, DIAGRAM }
    final Kind kind;
    final String operation;

    private AiLearningIntent(Kind kind,String operation) { this.kind=kind; this.operation=operation; }

    static AiLearningIntent of(Kind kind, String operation) { return new AiLearningIntent(kind, operation); }

    static AiLearningIntent requested(String text,boolean hasPlan,boolean justShown,boolean hasRecent) {
        return requested(text,hasPlan,justShown,hasRecent,false,false);
    }

    static AiLearningIntent requested(String text,boolean hasPlan,boolean justShown,boolean hasRecent,
                                      boolean hasDiagram,boolean extendDiagram) {
        if (confirmed(text,hasPlan && justShown)) {
            if (extendDiagram) throw new ObjectiveException(400,"请描述要补充的知识点，或用图下方的按钮保存。");
            return new AiLearningIntent(Kind.CONFIRM,null);
        }
        String whole=AiTodoCommand.explicit(text);
        if (whole.isEmpty()) return null;
        AiLearningIntent intent=single(whole,hasPlan,justShown,hasRecent,hasDiagram);
        List<AiLearningIntent> clauses=new ArrayList<>();
        for (String clause : clauses(whole)) {
            AiLearningIntent action=single(clause,hasPlan,false,hasRecent,hasDiagram);
            if (action!=null) clauses.add(action);
        }
        if (clauses.size()>1 && !(clauses.stream().allMatch(a->a.kind==Kind.EDIT)
                || clauses.stream().allMatch(a->a.kind==Kind.DIAGRAM && AiDiagramCommand.EXTEND.equals(a.operation))
                || clauses.stream().allMatch(a->a.kind==Kind.POMODORO && "SET".equals(a.operation))))
            throw new ObjectiveException(400,"这句话包含多项学习操作，请分别发送。");
        if (extendDiagram) {
            if (!hasDiagram || clauses.stream().anyMatch(action->action.kind!=Kind.DIAGRAM))
                throw new ObjectiveException(400,"请选择一张图，并单独描述这次续画。");
            return new AiLearningIntent(Kind.DIAGRAM,AiDiagramCommand.EXTEND);
        }
        return intent;
    }

    static String[] clauses(String text) { return SEPARATOR.split(text,16); }

    private static boolean confirmed(String text,boolean justShown) {
        String command=AiTodoCommand.normalize(text).replaceFirst("^(?:(?:请|帮我|麻烦你|麻烦|那就|直接|先)\\s*)+","")
                .replaceFirst("[\\s,，。.!！]+$","");
        return CONFIRM.matcher(command).matches()
                || justShown && command.matches("^(?:可以|好的|好|行|确认|同意|就这样|就这个)$");
    }

    private static AiLearningIntent single(String input,boolean hasPlan,boolean justShown,boolean hasRecent,boolean hasDiagram) {
        if (confirmed(input,false)) return new AiLearningIntent(Kind.CONFIRM,null);
        String text=AiTodoCommand.explicit(input);
        String diagram=AiDiagramCommand.requested(text,hasDiagram);
        if (diagram!=null) return new AiLearningIntent(Kind.DIAGRAM,diagram);
        if (AiTrainingListCommand.requested(text)) return new AiLearningIntent(Kind.TRAINING_LIST,null);
        String timer=AiPomodoroCommand.requested(text);
        if (timer!=null) return new AiLearningIntent(Kind.POMODORO,timer);
        if (hasPlan && studyEdit(text,justShown) && (!text.contains("待办")
                || text.matches(".*"+PLAN_NAME+"(?:里|内|中).*")))
            return new AiLearningIntent(Kind.EDIT,"EDIT");
        String todo=AiTodoCommand.requested(text,hasRecent);
        if (todo!=null) return new AiLearningIntent(Kind.TODO,todo);
        if (text.matches("^(?:先)?(?:(?:根据|按|结合).{1,50}?)?(?:规划|安排|制定|制订|生成|设计|做|列|给一|一份|一个).*(?:学习计划|复习计划|训练计划|学习安排|学习方案|复习方案|训练方案).*")
                && !text.matches(".*(?:计划|方案|安排)\\s*(?:怎么|如何|是什么|有什么).*")
                && !text.matches(".*(?:先不|不要|不用|不必|别)\\s*(?:规划|安排|制定|生成).*"))
            return new AiLearningIntent(Kind.PROPOSE,"PROPOSE");
        return null;
    }

    private static boolean studyEdit(String text,boolean justShown) {
        if (justShown && text.matches("^(?:再)?(?:简单|轻松|紧凑|详细|具体|容易|充实)(?:一?点|一些)[。！!]*$")) return true;
        return text.matches("^(?:把|将|调整|修改|更新|改|换|挪|移|删除|删掉|取消|去掉|增加|添加|补|今天|明天|(?:下|本|这)?(?:周|星期)[一二三四五六日天]|第|每天|每日|每项|全部|[0-9]{4}-[0-9]{2}-[0-9]{2}).*")
                && text.matches(".*(?:把|将|调整|修改|更新|改|换|挪|移|删除|删掉|取消|去掉|增加|添加|补).*")
                && text.matches(".*(?:计划|方案|安排|今天|明天|周[一二三四五六日天]|星期[一二三四五六日天]|每天|每日|每项|全部|\\d{4}-\\d{2}-\\d{2}|第.{1,6}[天项条]|分钟|小时).*")
                && !text.matches(".*(?:怎么|如何|多少|合适|可以吗|要不要).*");
    }
}
