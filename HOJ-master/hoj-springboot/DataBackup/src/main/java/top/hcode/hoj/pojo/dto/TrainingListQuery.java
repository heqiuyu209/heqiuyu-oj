package top.hcode.hoj.pojo.dto;

import lombok.Data;

@Data
public class TrainingListQuery {
    private Integer limit;
    private Integer currentPage;
    private String keyword;
    private Long categoryId;
    private String auth;
    private String sourcePlatform;
    private String course;
    private Long tagId;
}
