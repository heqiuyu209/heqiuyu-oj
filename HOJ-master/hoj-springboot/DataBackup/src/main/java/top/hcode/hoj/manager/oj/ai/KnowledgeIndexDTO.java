package top.hcode.hoj.manager.oj.ai;

import lombok.Getter;
import lombok.Setter;
import java.util.List;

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
        private String visibility;
        private Boolean isActiveVersion;
        private String docState;
        private String difficultyTier;
        private List<String> topicTags;
        private String canonicalTopicId;
    }

    @Getter @Setter public static class DocumentStatus {
        private String visibility;
        private String docState;
        private Integer activeVersion;
        private String difficultyTier;
        private List<String> topicTags;
        private String canonicalTopicId;
        private boolean updateMetadata;
    }

    @Getter @Setter public static class RetrieveFilter {
        private String visibilityScope;
        private List<String> documentIds;
        private List<String> excludeChunkTypes;
        private List<String> difficultyTiers;
        private List<String> topicTags;
        private List<String> canonicalTopicIds;

        boolean hasMetadataFilter() {
            return (excludeChunkTypes != null && !excludeChunkTypes.isEmpty())
                    || (difficultyTiers != null && !difficultyTiers.isEmpty())
                    || (topicTags != null && !topicTags.isEmpty())
                    || (canonicalTopicIds != null && !canonicalTopicIds.isEmpty());
        }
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
