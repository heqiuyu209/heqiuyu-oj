package top.hcode.hoj.pojo.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

@Data
public class AuthorBatchReq implements Serializable {
    private static final long serialVersionUID = 1L;

    private String token;
    /** STRESS or GENERATE */
    private String mode;
    private String language;
    private String genCode;
    private String stdCode;
    private String bruteCode;
    private List<CaseInput> cases;
    private Long timeLimitMs;
    private Long memoryLimitMb;
    private Integer stackLimitMb;
    private Long maxCaseOutputBytes;
    private Long maxTotalBytes;

    @Data
    public static class CaseInput implements Serializable {
        private static final long serialVersionUID = 1L;
        private String name;
        private String genStdin;
        private Boolean isSample;
    }
}
