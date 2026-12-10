package top.hcode.hoj.dao.training.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.hcode.hoj.dao.training.TrainingEntityService;
import top.hcode.hoj.dao.training.TrainingProblemEntityService;
import top.hcode.hoj.mapper.TrainingMapper;
import top.hcode.hoj.pojo.dto.TrainingListQuery;
import top.hcode.hoj.pojo.entity.problem.Tag;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingProblem;
import top.hcode.hoj.pojo.vo.TrainingVO;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * @Author: Himit_ZH
 * @Date: 2021/11/19 22:01
 * @Description:
 */
@Service
public class TrainingEntityServiceImpl extends ServiceImpl<TrainingMapper, Training> implements TrainingEntityService {

    private static final int VISIBLE_TAGS_PER_TRAINING = 4;

    @Resource
    private TrainingMapper trainingMapper;

    @Resource
    private TrainingProblemEntityService trainingProblemEntityService;


    @Override
    public Page<TrainingVO> getTrainingList(TrainingListQuery query, String currentUid) {
        int currentPage = query.getCurrentPage() == null || query.getCurrentPage() < 1 ? 1 : query.getCurrentPage();
        int limit = query.getLimit() == null || query.getLimit() < 1 ? 20 : query.getLimit();
        Page<TrainingVO> page = new Page<>(currentPage, limit);

        List<TrainingVO> trainingList = trainingMapper.getTrainingList(page, query);
        populateAlgorithmTags(trainingList, query.getTagId());

        // 当前用户有登录，且训练列表不为空，则查询用户对于每个训练的做题进度
        if (!StringUtils.isEmpty(currentUid) && trainingList.size() > 0) {
            List<Long> tidList = trainingList.stream().map(TrainingVO::getId).collect(Collectors.toList());
            List<TrainingProblem> trainingProblemList = trainingProblemEntityService.getTrainingListAcceptedCountByUid(tidList, currentUid);

            HashMap<Long, Integer> tidMapCount = new HashMap<>(trainingList.size());
            for (TrainingProblem trainingProblem : trainingProblemList) {
                int count = tidMapCount.getOrDefault(trainingProblem.getTid(), 0);
                count++;
                tidMapCount.put(trainingProblem.getTid(), count);
            }

            for (TrainingVO trainingVo : trainingList) {
                Integer count = tidMapCount.getOrDefault(trainingVo.getId(), 0);
                trainingVo.setAcCount(count);
            }
        }

        page.setRecords(trainingList);
        return page;
    }

    private void populateAlgorithmTags(List<TrainingVO> trainingList, Long preferredTagId) {
        List<Long> publicIds = trainingList.stream()
                .filter(training -> "Public".equals(training.getAuth()))
                .map(TrainingVO::getId)
                .collect(Collectors.toList());
        Map<Long, List<Tag>> tagsByTraining = new HashMap<>();
        if (!publicIds.isEmpty()) {
            for (Map<String, Object> row : trainingMapper.getTrainingAlgorithmTags(publicIds, preferredTagId)) {
                Long trainingId = ((Number) row.get("training_id")).longValue();
                List<Tag> tags = tagsByTraining.computeIfAbsent(trainingId, ignored -> new ArrayList<>());
                if (tags.size() < VISIBLE_TAGS_PER_TRAINING) {
                    tags.add(new Tag().setId(((Number) row.get("id")).longValue())
                            .setName((String) row.get("name")).setOj((String) row.get("oj")));
                }
            }
        }
        for (TrainingVO training : trainingList) {
            training.setAlgorithmTags(tagsByTraining.getOrDefault(training.getId(), Collections.emptyList()));
        }
    }
}
