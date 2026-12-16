package top.hcode.hoj.pojo.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Map;

public final class ContestProctorDTO {
    private ContestProctorDTO() {}

    @Getter
    @Setter
    public static class SessionReq {
        private Long cid;
    }

    @Getter
    @Setter
    public static class EventItem {
        private String displayId;
        private String eventType;
        private Integer durationSec;
        private Integer charCount;
        private Map<String, Object> detail;
    }

    @Getter
    @Setter
    public static class EventsReq {
        private Long cid;
        private List<EventItem> events;
    }

    @Getter
    @Setter
    public static class SnapshotReq {
        private Long cid;
        private String displayId;
        private String language;
        private String triggerType;
        private Integer deltaChars;
        private String codeText;
    }

    @Getter
    @Setter
    public static class BindReq {
        private String extVersion;
    }

    @Getter
    @Setter
    public static class HitDomain {
        private String domain;
        private String title;
        private String category;
        private Integer staySec;
    }

    @Getter
    @Setter
    public static class HeartbeatReq {
        private String extVersion;
        private Integer tabCount;
        private String activeDomain;
        private List<HitDomain> hits;
    }

    @Getter
    @Setter
    public static class ReviewReq {
        private Long cid;
        private String uid;
        private String reviewStatus;
        private String reviewNote;
    }
}
