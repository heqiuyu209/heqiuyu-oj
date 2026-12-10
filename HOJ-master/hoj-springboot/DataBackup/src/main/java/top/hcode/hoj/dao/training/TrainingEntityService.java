package top.hcode.hoj.dao.training;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import top.hcode.hoj.pojo.dto.TrainingListQuery;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.vo.TrainingVO;

public interface TrainingEntityService extends IService<Training> {

    Page<TrainingVO> getTrainingList(TrainingListQuery query, String currentUid);

}
