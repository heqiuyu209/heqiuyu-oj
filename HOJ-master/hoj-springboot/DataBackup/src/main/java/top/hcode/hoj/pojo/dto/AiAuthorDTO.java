package top.hcode.hoj.pojo.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

public final class AiAuthorDTO {
    private AiAuthorDTO() {}

    @Getter
    @Setter
    public static class SimilarReq {
        private String idea;
        private String keyword;
        private List<String> tags;
    }

    @Getter
    @Setter
    public static class DraftReq {
        private String idea;
        private List<String> tags;
        private Integer targetRating;
        private Integer type;
        private String language;
        private List<String> avoidProblemIds;
        private String mode;
        private AuthorDraft existingDraft;
        private String feedback;
    }

    @Getter
    @Setter
    public static class ExamplePair {
        private String input;
        private String output;
    }

    @Getter
    @Setter
    public static class CaseSpec {
        private String name;
        private String kind;
        private String args;
        private Boolean isSample;
        private Integer score;
        private Integer groupNum;
    }

    @Getter
    @Setter
    public static class AuthorDraft {
        private String title;
        private String description;
        private String input;
        private String output;
        private String hint;
        private Integer timeLimit;
        private Integer memoryLimit;
        private Integer stackLimit;
        private Integer rating;
        private Integer type;
        private List<String> tags;
        private List<ExamplePair> examples;
        private String stdLanguage;
        private String stdCode;
        private String bruteCode;
        private String genCode;
        private List<CaseSpec> casePlan;
    }

    @Getter
    @Setter
    public static class StressReq {
        private String language;
        private String stdCode;
        private String bruteCode;
        private String genCode;
        private Integer rounds;
        private Integer timeLimitMs;
        private Integer memoryLimitMb;
        private Integer startSeed;
    }

    @Getter
    @Setter
    public static class RepairReq {
        private AuthorDraft draft;
        private String compileErrors;
        private String mismatchSeed;
        private String mismatchInput;
        private String bruteOutput;
        private String stdOutput;
        private String feedback;
    }

    @Getter
    @Setter
    public static class GenerateCasesReq {
        private String language;
        private String stdCode;
        private String genCode;
        private List<CaseSpec> caseSpecs;
        private Integer timeLimitMs;
        private Integer memoryLimitMb;
        private Integer problemType;
    }
}
