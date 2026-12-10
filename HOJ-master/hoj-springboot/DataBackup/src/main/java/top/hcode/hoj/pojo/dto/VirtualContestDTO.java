package top.hcode.hoj.pojo.dto;

import lombok.Data;

@Data
public class VirtualContestDTO {
    private String requestId;
    private Integer minutes;
    private Long accountId;
}
