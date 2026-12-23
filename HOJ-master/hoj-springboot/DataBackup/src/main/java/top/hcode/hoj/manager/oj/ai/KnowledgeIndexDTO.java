package top.hcode.hoj.manager.oj.ai;

import lombok.Getter;
import lombok.Setter;

final class KnowledgeIndexDTO {
    private KnowledgeIndexDTO() {}

    @Getter @Setter public static class VersionRef {
        private String documentId;
        private Integer version;
        private String contentHash;
    }

    @Getter @Setter public static class Ingest extends VersionRef {
        private String title;
        private String format;
        private String content;
    }

    @Getter @Setter public static class Hit extends VersionRef {
        private String chunkId;
        private String chunkHash;
        private Integer chunkIndex;
        private String title;
        private String excerpt;
        private String headingPath;
        private Double score;
        private Integer page;
        private Integer sourceStart;
        private Integer sourceEnd;
        private Long startMs;
        private Long endMs;
    }
}
