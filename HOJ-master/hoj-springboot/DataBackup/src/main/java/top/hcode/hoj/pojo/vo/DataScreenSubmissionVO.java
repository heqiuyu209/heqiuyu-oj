package top.hcode.hoj.pojo.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.util.Date;

/**
 * @Description: 数据大屏 - 成员做题数据
 */
@Data
@ApiModel(value = "数据大屏所需数据")
public class DataScreenSubmissionVO {

    @ApiModelProperty(value = "提交id")
    private Long submitId;

    @ApiModelProperty(value = "用户名")
    private String username;

    @ApiModelProperty(value = "昵称")
    private String nickname;

    @ApiModelProperty(value = "学校")
    private String school;

    @ApiModelProperty(value = "头像图片地址")
    private String avatar;

    @ApiModelProperty(value = "题目展示id")
    private String displayPid;

    @ApiModelProperty(value = "提交结果状态")
    private Integer status;

    @ApiModelProperty(value = "耗时(ms)")
    private Integer time;

    @ApiModelProperty(value = "内存(kb)")
    private Integer memory;

    @ApiModelProperty(value = "语言")
    private String language;

    @ApiModelProperty(value = "提交时间")
    @JsonFormat(pattern = "yyyy/MM/dd HH:mm:ss", timezone = "GMT+8")
    private Date submitTime;
}
