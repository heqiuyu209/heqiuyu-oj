package top.hcode.hoj.manager.oj.ai;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.JudgeManager;
import top.hcode.hoj.manager.oj.LearningProfileManager;
import top.hcode.hoj.pojo.dto.AiDTO;
import top.hcode.hoj.pojo.dto.KnowledgeDTO;
import top.hcode.hoj.pojo.entity.judge.Judge;
import top.hcode.hoj.utils.Constants;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class AiTutoringManager {
    private static final int MAX_CODE_BYTES = 12 * 1024;
    private static final Pattern SUBMIT_ID = Pattern.compile("提交\\s*(?:编号|ID|[#＃])\\s*[:：#＃]?\\s*([0-9]+)", Pattern.CASE_INSENSITIVE);
    private static final Set<Integer> PENDING = new HashSet<>(Arrays.asList(
            Constants.Judge.STATUS_PENDING.getStatus(), Constants.Judge.STATUS_COMPILING.getStatus(),
            Constants.Judge.STATUS_JUDGING.getStatus(), Constants.Judge.STATUS_SUBMITTING.getStatus()));
    private static final Set<String> FOUNDATIONS = new HashSet<>(Arrays.asList("input-output", "addition", "loops", "arrays"));

    @Autowired private AiProblemContextManager contexts;
    @Autowired private AiProblemHelpStore help;
    @Autowired private AiTutoringTopics topics;
    @Autowired private JudgeManager judge;
    @Autowired private LearningProfileManager profiles;
    @Autowired private KnowledgeManager knowledge;
    @Autowired private AiAccessGuard access;
    @Autowired(required = false) private CanonicalTopicRegistry canonicalTopics;
    @Autowired(required = false) private KnowledgeLearningManager learningPath;

    static final class Turn {
        AiTutoringIntent intent;
        final AiProblemContextManager.Context context;
        final AiProblemHelpStore.Published published;
        final Map<String, Object> material = new LinkedHashMap<>();
        String localReply;
        Integer hintLevel;
        boolean needsEditor;
        boolean profileUsed;
        Judge submission;
        KnowledgeManager.Context sources;
        List<Map<String, Object>> sourceItems = Collections.emptyList();
        KnowledgeQuestionPlan groundedQuestions;
        String sourcesMessage;

        Turn(AiTutoringIntent intent, AiProblemContextManager.Context context, AiProblemHelpStore.Published published) {
            this.intent = intent;
            this.context = context;
            this.published = published;
        }

        boolean local() { return localReply != null || needsEditor; }
    }

    AiProblemContextManager.Context resolveProblem(String uid, AiDTO.Chat request) {
        AiProblemContextManager.Context context = contexts.teaching(uid, request.getCurrentProblem());
        if (request.getProblemContext() != null) {
            AiProblemContextManager.Context preview = contexts.confirmed(uid, request.getProblemContext());
            if (!context.fingerprint.equals(preview.fingerprint))
                throw new ObjectiveException(409, "当前题目与所选题面已不一致，请重新提问");
        }
        return context;
    }

    Turn prepare(String uid, AiDTO.Chat request, AiProblemContextManager.Context context, AiIntentRouter.Decision decision) {
        AiTutoringIntent intent = decision.intent;
        if (request.getEditorSnapshot() != null && intent != AiTutoringIntent.EDITOR)
            throw new ObjectiveException(400, "本轮未请求读取编辑器代码");
        Turn turn = new Turn(intent, context, help.load(context));
        AiDTO.ProblemHelp prepared = turn.published == null ? null : turn.published.material;
        if (intent == AiTutoringIntent.CLARIFY_CODE) {
            turn.localReply = "你想先理解题意、看看需要哪些知识，还是分析编辑器或最近一次提交的代码？";
            return turn;
        }
        if (prepared != null && intent == AiTutoringIntent.STATEMENT) {
            turn.localReply = prepared.getSummary();
            return turn;
        }
        if (prepared != null && intent == AiTutoringIntent.HINT) {
            int requested = request.getHintLevel() == null ? 1 : request.getHintLevel();
            turn.hintLevel = Math.max(1, Math.min(requested, prepared.getHints().size()));
            turn.localReply = prepared.getHints().get(turn.hintLevel - 1);
            return turn;
        }
        if (intent == AiTutoringIntent.EDITOR) addEditor(turn, request.getEditorSnapshot());
        if (intent == AiTutoringIntent.SUBMISSION) addSubmission(uid, turn, question(request));
        if (turn.local()) return turn;

        addProblem(turn, prepared);
        addLearning(uid, turn, prepared, request);
        addKnowledge(uid, turn, request, decision.lookupTopic);
        return turn;
    }

    private void addEditor(Turn turn, AiDTO.EditorSnapshot editor) {
        if (editor == null) {
            turn.needsEditor = true;
            return;
        }
        if (!turn.context.fingerprint.equals(editor.getProblemFingerprint()))
            throw new ObjectiveException(409, "题面已变化，请重新发送代码分析请求");
        addCode(turn, "EDITOR", editor.getLanguage(), editor.getCode());
    }

    private void addSubmission(String uid, Turn turn, String question) {
        Matcher matcher = SUBMIT_ID.matcher(question);
        Long submitId = null;
        if (matcher.find()) {
            try { submitId = Long.valueOf(matcher.group(1)); }
            catch (NumberFormatException e) { throw new ObjectiveException(400, "提交编号无效"); }
        }
        Long groupId = turn.context.reference.getGroupId();
        Judge result = groupId == null
                ? judge.ownPracticeSubmissionForAi(uid, turn.context.problemId, submitId)
                : judge.ownPracticeSubmissionForAi(uid, turn.context.problemId, submitId, groupId);
        if (result == null) {
            if (submitId != null) throw new ObjectiveException(404, "找不到该题下你本人的这次提交");
            turn.localReply = "我还没找到你在这道题的练习提交。你可以让我看看当前编辑器里的代码。";
            return;
        }
        Integer status = result.getStatus();
        if (status == null || PENDING.contains(status)) {
            turn.localReply = "这次提交还在判题。等结果出来后可以再问，也可以先请我分析当前编辑器代码。";
            return;
        }
        addCode(turn, "SUBMISSION", result.getLanguage(), result.getCode());
        if (turn.local()) return;
        turn.submission = result;
        turn.material.put("verdict", verdict(status));
        if (Constants.Judge.STATUS_COMPILE_ERROR.getStatus().equals(status) && result.getErrorMessage() != null)
            turn.material.put("compilerDiagnostic", limited(result.getErrorMessage(), 1200));
    }

    private void addCode(Turn turn, String source, String language, String code) {
        if (code == null || code.trim().isEmpty()) {
            turn.localReply = "这次选中的代码是空的。可以先写几行，或把遇到问题的片段发给我。";
            return;
        }
        if (code.length() > MAX_CODE_BYTES || code.getBytes(StandardCharsets.UTF_8).length > MAX_CODE_BYTES) {
            turn.localReply = "这份代码较长。可以把相关函数和它用到的变量定义贴到对话中，一起看这个问题。";
            return;
        }
        if (code.indexOf('\0') >= 0 || language == null || language.trim().isEmpty() || language.length() > 120)
            throw new ObjectiveException(400, "源码或编程语言无效");
        turn.material.put("codeSource", source);
        turn.material.put("language", language);
        turn.material.put("code", code);
    }

    private String verdict(Integer status) {
        for (Constants.Judge value : Constants.Judge.values()) {
            if (value.getStatus().equals(status)) return value.getName();
        }
        return "Unknown";
    }

    private void addProblem(Turn turn, AiDTO.ProblemHelp prepared) {
        Map<String, Object> problem = new LinkedHashMap<>();
        Map<String, Object> source = turn.context.material;
        problem.put("number", source.get("displayId"));
        problem.put("title", limited((String) source.get("title"), 160));
        problem.put("tags", turn.context.tags.stream().limit(8).map(tag -> limited(tag, 80)).collect(Collectors.toList()));
        if (prepared != null) problem.put("summary", prepared.getSummary());
        else {
            problem.put("statement", limited((String) source.get("stem"), 4000));
            problem.put("input", limited((String) source.get("input"), 1000));
            problem.put("output", limited((String) source.get("output"), 1000));
        }
        problem.put("publicExamples", limited((String) source.get("examples"), 1400));
        problem.put("timeLimitMs", source.get("timeLimitMs"));
        problem.put("memoryLimitMiB", source.get("memoryLimitMiB"));
        turn.material.put("problem", problem);
    }

    private void addLearning(String uid, Turn turn, AiDTO.ProblemHelp prepared, AiDTO.Chat request) {
        Map<String, String> self = topics.selfReported(request.getMessages());
        Map<String, String> evidence = new LinkedHashMap<>();
        if (request.isIncludeProfile()) {
            for (String tag : profiles.solvedPracticeTags(uid)) {
                String code = topics.forTag(tag);
                if (code != null) evidence.put(code, "有相关练习通过记录");
            }
        }
        evidence.putAll(self);
        Set<String> covered = topics.ordered(self.entrySet().stream().filter(entry -> "自述学过".equals(entry.getValue()))
                        .map(Map.Entry::getKey).collect(Collectors.toList()))
                .stream().map(topic -> topic.code).collect(Collectors.toSet());
        List<String> tagTopics = turn.context.tags.stream().map(topics::forTag).filter(Objects::nonNull)
                .distinct().limit(4).collect(Collectors.toList());
        AiDTO.Approach approach = chooseApproach(prepared, evidence, covered, question(request));
        List<String> targets = approach == null ? tagTopics : approach.getTopics();
        List<AiTutoringTopics.Topic> ordered = topics.ordered(targets);
        if (turn.intent == AiTutoringIntent.START) {
            boolean introductory = ordered.stream().filter(topic -> !FOUNDATIONS.contains(topic.code)).count() >= 2
                    && ordered.stream().anyMatch(topic -> FOUNDATIONS.contains(topic.code)
                            && !reviewNeeded(topic.code, evidence, covered))
                    && ordered.stream().noneMatch(topic -> !FOUNDATIONS.contains(topic.code)
                            && !reviewNeeded(topic.code, evidence, covered));
            turn.intent = introductory ? AiTutoringIntent.LEARNING : AiTutoringIntent.EXPLANATION;
        }

        Set<String> relevant = ordered.stream().map(topic -> topic.code).collect(Collectors.toSet());
        Map<String, String> learningEvidence = new LinkedHashMap<>();
        for (AiTutoringTopics.Topic topic : ordered) {
            if (evidence.containsKey(topic.code)) learningEvidence.put(topic.name, evidence.get(topic.code));
        }
        self.forEach((code, state) -> {
            if (!relevant.contains(code)) learningEvidence.put(topics.get(code).name, state);
        });
        turn.profileUsed = request.isIncludeProfile() && ordered.stream().anyMatch(topic ->
                "有相关练习通过记录".equals(evidence.get(topic.code)));
        if (!learningEvidence.isEmpty()) turn.material.put("learningEvidence", learningEvidence);
        if (!targets.isEmpty())
            turn.material.put("targetTopics", targets.stream().map(code -> topics.get(code).name).collect(Collectors.toList()));
        if (approach != null && turn.intent != AiTutoringIntent.EDITOR && turn.intent != AiTutoringIntent.SUBMISSION) {
            turn.material.put("approvedApproach", approach.getName());
            turn.material.put("approachExcerpt", approach.getExplanation());
            if (turn.intent == AiTutoringIntent.COMPARE && prepared.getApproaches().size() > 1)
                turn.material.put("alternativeApproaches", prepared.getApproaches().stream().filter(other -> other != approach)
                        .map(other -> {
                            Map<String, String> alternative = new LinkedHashMap<>();
                            alternative.put("name", other.getName());
                            alternative.put("explanation", limited(other.getExplanation(), 350));
                            return alternative;
                        }).collect(Collectors.toList()));
        }
        if (turn.intent != AiTutoringIntent.LEARNING) return;

        List<AiTutoringTopics.Topic> next = ordered.stream()
                .filter(topic -> reviewNeeded(topic.code, evidence, covered)).limit(6).collect(Collectors.toList());
        if (next.isEmpty()) {
            next = targets.stream().map(topics::get).limit(1).collect(Collectors.toList());
        }
        if (!next.isEmpty()) {
            turn.material.put("learningOrder", next.stream().map(topic -> topic.name).collect(Collectors.toList()));
            turn.material.put("firstExercise", next.get(0).exercise);
            if (canonicalTopics != null) {
                String canonicalId = canonicalTopics.resolve(next.get(0).code);
                if (canonicalId != null) {
                    turn.material.put("canonicalTopicId", canonicalId);
                    if (learningPath != null) {
                        List<Map<String, Object>> lessons = learningPath.lessonsForCanonicalTopic(canonicalId);
                        if (!lessons.isEmpty()) {
                            turn.material.put("learningPathLessons", lessons);
                        }
                    }
                    try {
                        List<Map<String, Object>> docs = knowledge.publishedDocumentsForCanonicalTopic(canonicalId, false);
                        if (docs != null && !docs.isEmpty()) {
                            turn.material.put("canonicalTopicLectures", docs);
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void addKnowledge(String uid, Turn turn, AiDTO.Chat request, String requestedTopic) {
        boolean fromKnowledge = turn.intent == AiTutoringIntent.KNOWLEDGE;
        if (!fromKnowledge && turn.intent != AiTutoringIntent.LEARNING) return;
        String topic = requestedTopic;
        if (topic.isEmpty() && turn.intent == AiTutoringIntent.LEARNING) {
            Object order = turn.material.get("learningOrder");
            if (order instanceof List && !((List<?>) order).isEmpty()) topic = String.valueOf(((List<?>) order).get(0));
        }
        if (topic.isEmpty() && fromKnowledge) {
            topic = turn.context.tags.isEmpty() ? String.valueOf(turn.context.material.get("title")) : turn.context.tags.get(0);
        }
        if (topic.trim().isEmpty()) {
            if (fromKnowledge) turn.localReply = "可以告诉我你想找哪个知识点的讲义吗？";
            return;
        }
        String question = request.getMessages().get(request.getMessages().size() - 1).getContent();
        KnowledgeQuestionPlan plan = KnowledgeQuestionPlan.from(question);
        String query = fromKnowledge && plan.structured() && question.length() <= 2000 ? question : limited(topic, 120);
        retrieveSources(uid, turn, query);
        if (turn.sources != null)
            turn.sourceItems = (List<Map<String, Object>>) knowledge.view(turn.sources).get("items");
        if (turn.sourceItems.isEmpty()) {
            if (fromKnowledge) turn.localReply = turn.sourcesMessage == null ? KnowledgeAnswer.INSUFFICIENT : turn.sourcesMessage;
            return;
        }
        if (!request.isAllowModelExcerpts()) {
            if (fromKnowledge) turn.localReply = "找到了以下站内资料，可以展开原文。";
            return;
        }
        turn.material.put("excerpts", KnowledgeAnswer.formatExcerptsForPrompt(turn.sourceItems));
        if (fromKnowledge) {
            turn.groundedQuestions = plan;
            if (turn.groundedQuestions.structured()) turn.material.put("questions", turn.groundedQuestions.material());
        }
    }

    private AiDTO.Approach chooseApproach(AiDTO.ProblemHelp prepared, Map<String, String> evidence,
                                          Set<String> covered, String question) {
        if (prepared == null) return null;
        Set<String> asked = topics.mentioned(question);
        return prepared.getApproaches().stream().min(Comparator
                .comparingLong((AiDTO.Approach candidate) -> -topics.ordered(candidate.getTopics()).stream()
                        .filter(topic -> asked.contains(topic.code)).count())
                .thenComparingLong(candidate -> topics.ordered(candidate.getTopics()).stream()
                        .filter(topic -> reviewNeeded(topic.code, evidence, covered)).count())).orElse(null);
    }

    private boolean reviewNeeded(String code, Map<String, String> evidence, Set<String> covered) {
        String state = evidence.get(code);
        return "自述需要学习".equals(state) || state == null && !covered.contains(code);
    }

    private void retrieveSources(String uid, Turn turn, String topic) {
        KnowledgeDTO.Search search = new KnowledgeDTO.Search();
        search.setQuery(turn.intent == AiTutoringIntent.LEARNING ? topic + " 入门" : topic);
        search.setTopK(turn.intent == AiTutoringIntent.KNOWLEDGE ? 5 : 2);
        search.setExcludeChunkTypes(Collections.singletonList("code_template"));
        Object canonicalId = turn.material.get("canonicalTopicId");
        if (turn.intent == AiTutoringIntent.LEARNING && canonicalId instanceof String) {
            search.setCanonicalTopicIds(Collections.singletonList((String) canonicalId));
        }
        try {
            access.allowKnowledgeRead(uid);
            turn.sources = knowledge.retrieve(uid, search);
            if (turn.sources != null && turn.sources.hits.isEmpty() && search.getCanonicalTopicIds() != null) {
                KnowledgeDTO.Search fallback = new KnowledgeDTO.Search();
                fallback.setQuery(search.getQuery());
                fallback.setTopK(search.getTopK());
                fallback.setExcludeChunkTypes(search.getExcludeChunkTypes());
                turn.sources = knowledge.retrieve(uid, fallback);
            }
        } catch (ObjectiveException e) {
            if (e.getStatus() == 401 || e.getStatus() == 403) throw e;
            turn.sourcesMessage = "站内讲义检索暂时不可用。";
        }
    }

    void verify(String uid, Turn turn) {
        contexts.verify(uid, turn.context);
        help.verify(turn.context, turn.published);
        if (turn.submission != null) {
            Judge current = judge.ownPracticeSubmissionForAi(uid, turn.context.problemId, turn.submission.getSubmitId());
            if (!turn.submission.equals(current))
                throw new ObjectiveException(409, "这次提交的代码或判题结果已变化，请重新提问");
        }
        if (turn.sources != null) knowledge.verify(turn.sources);
    }

    Map<String, Object> response(Turn turn) {
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("intent", turn.intent.name());
        reply.put("problemFingerprint", turn.context.fingerprint);
        reply.put("problemContextIncluded", !turn.local());
        reply.put("modelUsed", !turn.local());
        reply.put("profileIncluded", turn.profileUsed);
        reply.put("externalProfileIncluded", false);
        if (turn.localReply != null) reply.put("content", turn.localReply);
        if (turn.hintLevel != null) reply.put("hintLevel", turn.hintLevel);
        if (turn.needsEditor) reply.put("needsEditorSnapshot", true);
        if (turn.material.containsKey("codeSource")) {
            reply.put("codeSource", turn.material.get("codeSource"));
            reply.put("codeLines", ((String) turn.material.get("code")).split("\\r\\n|\\r|\\n", -1).length);
        }
        reply.put("excerptsSent", !turn.local() && turn.material.containsKey("excerpts"));
        if (!turn.sourceItems.isEmpty()) reply.put("sourceItems", turn.sourceItems);
        if (turn.sourcesMessage != null && !turn.sourcesMessage.equals(turn.localReply)) reply.put("sourcesMessage", turn.sourcesMessage);
        return reply;
    }

    private String limited(String content, int cap) {
        if (content.length() <= cap) return content;
        int end = Character.isHighSurrogate(content.charAt(cap - 1)) ? cap - 1 : cap;
        return content.substring(0, end) + "\n[其余内容省略]";
    }

    private String question(AiDTO.Chat request) {
        return AiTutoringIntent.prose(request.getMessages().get(request.getMessages().size() - 1).getContent());
    }
}
