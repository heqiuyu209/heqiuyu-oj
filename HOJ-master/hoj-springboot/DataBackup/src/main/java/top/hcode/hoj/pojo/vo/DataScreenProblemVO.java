package top.hcode.hoj.pojo.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * @Description: 数据大屏 - 题目通过情况
 */
@Data
@ApiModel(value = "数据大屏题目通过信息")
public class DataScreenProblemVO {

    @ApiModelProperty(value = "题目id")
    private Long pid;

    @ApiModelProperty(value = "题目展示id")
    private String displayPid;

    @ApiModelProperty(value = "题目名称")
    private String title;

    @ApiModelProperty(value = "AC数")
    private Long acCount;

    @ApiModelProperty(value = "提交总数")
    private Long submitCount;

    @ApiModelProperty(value = "通过率(%)")
    private Double acRate;
}
