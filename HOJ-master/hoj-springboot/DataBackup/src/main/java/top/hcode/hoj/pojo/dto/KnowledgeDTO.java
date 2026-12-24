package top.hcode.hoj.pojo.dto;

import lombok.Getter;
import lombok.Setter;
import java.util.List;

public final class KnowledgeDTO {
    private KnowledgeDTO() {}
    @Getter @Setter public static class LessonProgress {
        private String lessonId;
        private Boolean read;
    }
    @Getter @Setter public static class Upload {
        private String requestId;
        private Long expectedRevision;
        private String title;
        private String format;
        private String content;
        private String visibility = "ADMIN";
        private Integer sourceVersion;
        private boolean ocr;
        private boolean reviewedOcr;
        private boolean reviewedPdf;
        private boolean reviewedVideo;
        private boolean reviewFirst;
        private boolean autoClean;
        private boolean async;
        private String difficultyTier;
        private List<String> topicTags;
        private String canonicalTopicId;
    }
    @Getter @Setter public static class CleanText {
        private String format;
        private String content;
    }
    @Getter @Setter public static class Change {
        private Long expectedRevision;
        private Integer version;
        private String visibility;
        private boolean reviewedLecture;
        private String difficultyTier;
        private List<String> topicTags;
        private String canonicalTopicId;
    }
    @Getter @Setter public static class LectureDraft {
        private String requestId;
        private String title;
        private List<Integer> sections;
        private boolean wholeVideo;
        private List<String> codeLanguages;
        private boolean allowModelExcerpts;
        private String modelFingerprint;
    }
    @Getter @Setter public static class CodeTemplates {
        private String requestId;
        private List<String> languages;
        private boolean allowModelExcerpts;
        private String modelFingerprint;
    }
    @Getter @Setter public static class Search {
        private String query;
        private List<String> documentIds;
        private Integer topK = 5;
        private List<String> excludeChunkTypes;
        private List<String> difficultyTiers;
        private List<String> topicTags;
        private List<String> canonicalTopicIds;
    }
    @Getter @Setter public static class Question {
        private Search search;
        private boolean allowModelExcerpts;
        private String modelFingerprint;
        private String evidenceFingerprint;
    }
    @Getter @Setter public static class PdfText {
        private String sourceHash;
        private Integer pages;
        private String content;
        private List<Integer> emptyPages;
        private String parser;
        private com.fasterxml.jackson.databind.JsonNode layout;
    }
}
