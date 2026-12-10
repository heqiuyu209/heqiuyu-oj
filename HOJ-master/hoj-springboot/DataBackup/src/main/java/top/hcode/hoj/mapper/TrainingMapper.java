package top.hcode.hoj.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;
import top.hcode.hoj.pojo.dto.TrainingListQuery;
import top.hcode.hoj.pojo.entity.problem.Tag;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.vo.TrainingVO;

import java.util.List;
import java.util.Map;

/**
 * @Author: Himit_ZH
 * @Date: 2021/11/19 22:03
 * @Description:
 */
@Mapper
@Repository
public interface TrainingMapper extends BaseMapper<Training> {

    List<TrainingVO> getTrainingList(IPage<TrainingVO> page, @Param("query") TrainingListQuery query);

    List<Map<String, Object>> getTrainingCategoryOptions();

    List<Tag> getTrainingFilterTags();

    List<Map<String, Object>> getTrainingAlgorithmTags(@Param("ids") List<Long> trainingIds,
                                                       @Param("preferredTagId") Long preferredTagId);
}
