package top.hcode.hoj.pojo.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * @Description: 数据大屏 - 成员做题排行
 */
@Data
@ApiModel(value = "数据大屏成员排行信息")
public class DataScreenUserRankVO {

    @ApiModelProperty(value = "用户id")
    private String uid;

    @ApiModelProperty(value = "用户名")
    private String username;

    @ApiModelProperty(value = "昵称")
    private String nickname;

    @ApiModelProperty(value = "学校")
    private String school;

    @ApiModelProperty(value = "头像图片地址")
    private String avatar;

    @ApiModelProperty(value = "AC题目数")
    private Long acCount;

    @ApiModelProperty(value = "提交总数")
    private Long submitCount;

    @ApiModelProperty(value = "通过率(%)")
    private Double acRate;
}
