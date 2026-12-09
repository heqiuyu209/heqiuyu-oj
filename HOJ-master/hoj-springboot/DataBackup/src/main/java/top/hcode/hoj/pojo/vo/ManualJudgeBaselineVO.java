package top.hcode.hoj.pojo.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 人工改判前置版本：打开改判弹窗时读取，
 * 前端把它随本次操作一起提交，服务端据此拒绝看到旧结果的过期请求。
 */
@Data
@Accessors(chain = true)
@ApiModel(value = "人工改判前置版本", description = "提交级修订号与判题版本")
public class ManualJudgeBaselineVO {

    @ApiModelProperty(value = "提交id")
    private Long submitId;

    @ApiModelProperty(value = "提交级修订号；无修订记录的历史提交为0")
    private Long revision;

    @ApiModelProperty(value = "judge.version，用于识别期间的重新判题")
    private Integer judgeVersion;

    @ApiModelProperty(value = "已登记的判题尝试标识；无登记尝试时为空字符串。取消入口据此绑定 attempt_id")
    private String attemptId;

    @ApiModelProperty(value = "当前判题状态")
    private Integer status;

    @ApiModelProperty(value = "当前分数；无分数为null")
    private Integer score;
}
