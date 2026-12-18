package top.hcode.hoj.pojo.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;
import java.util.List;

public final class AiDTO {
    private AiDTO() {}
    @Getter @Setter public static class Settings {
        private String baseUrl;
        private String model;
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) private String apiKey;
    }
    @Getter @Setter public static class Message {
        private String role;
        private String content;
    }
    @Getter @Setter public static class Chat {
        private List<Message> messages;
        private String modelFingerprint;
        private ProblemContext problemContext;
        private ProblemReference currentProblem;
        private String turnId;
        private String historyToken;
        private String todoRequestId;
        private String lastTodoRunId;
        private String studyPlanId;
        private Integer studyPlanRevision;
        private boolean studyPlanJustShown;
        private com.fasterxml.jackson.databind.JsonNode diagramContext;
        private boolean extendDiagram;
        private boolean editorHasCode;
        private boolean allowSampleRun;
        private EditorSnapshot editorSnapshot;
        private Integer hintLevel;
        private boolean allowModelExcerpts;
        private boolean includeProfile;
        private boolean includeExternalProfile;
    }
    @Getter @Setter public static class EditorSnapshot {
        private String problemFingerprint;
        private String language;
        private String code;
    }
    @Getter @Setter public static class ProblemHelpPublication {
        private String problemId;
        private String problemFingerprint;
        private ProblemHelp material;
    }
    @Getter @Setter public static class ProblemHelp {
        private String summary;
        private List<String> hints;
        private List<Approach> approaches;
    }
    @Getter @Setter public static class Approach {
        private String name;
        private String explanation;
        private List<String> topics;
    }
    @Getter @Setter public static class ProblemReference {
        private String kind;
        private String problemId;
        private Long groupId;
        private Long contestId;
        private Long runId;
        private String questionKey;
    }
    @Getter @Setter public static class ProblemContext {
        private ProblemReference reference;
        private String fingerprint;
    }
    @Getter @Setter public static class RecommendationFilter {
        private String source = "HOJ";
        private String groupCode;
        private Integer minRating;
        private Integer maxRating;
        private boolean includeUnrated = true;
    }
    @Getter @Setter public static class RecommendationExplanation {
        private boolean allowSelectionBasis;
        private boolean allowExternalSelection;
        private String modelFingerprint;
        private RecommendationFilter filters;
        private String fingerprint;
        private List<String> candidateIds;
        private boolean includeProfile;
        private boolean includeExternalProfile;
    }
    @Getter @Setter public static class CompareAnalysis {
        private List<String> uids;
        private String source;
        private String focus;
        private String modelFingerprint;
    }
    @Getter @Setter public static class DataScreenAnalysis {
        private String viewMode;
        private Integer grade;
        private List<Integer> compareGrades;
        private boolean includeSiteAvg;
        private Integer days;
        private String focusGroupCode;
        private List<Message> messages;
        private String modelFingerprint;
    }
    @Getter @Setter public static class CbmCheck {
        private ProblemReference reference;
        private String language;
        private String code;
        private String codeHash;
        private String triggerSource;
        private String verdict;
        private String modelFingerprint;
    }
    @Getter @Setter public static class ProactiveFeedback {
        private Long pid;
        private String problemFingerprint;
        private String constraintId;
        private String category;
        private String eventType;
    }
}
