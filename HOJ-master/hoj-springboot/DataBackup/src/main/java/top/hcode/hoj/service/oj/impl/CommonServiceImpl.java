package top.hcode.hoj.service.oj.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.result.CommonResult;
import top.hcode.hoj.common.result.ResultStatus;
import top.hcode.hoj.dao.problem.ProblemEntityService;
import top.hcode.hoj.manager.oj.CommonManager;
import top.hcode.hoj.pojo.entity.problem.CodeTemplate;
import top.hcode.hoj.pojo.entity.problem.Language;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.problem.Tag;
import top.hcode.hoj.pojo.entity.training.TrainingCategory;
import top.hcode.hoj.pojo.vo.CaptchaVO;
import top.hcode.hoj.pojo.vo.ProblemTagVO;
import top.hcode.hoj.service.oj.CommonService;
import top.hcode.hoj.validator.ProblemValidator;

import javax.annotation.Resource;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/11 16:42
 * @Description:
 */
@Service
public class CommonServiceImpl implements CommonService {

    @Resource
    private CommonManager commonManager;

    @Resource
    private ProblemEntityService problemEntityService;

    @Resource
    private ProblemValidator problemValidator;


    @Override
    public CommonResult<CaptchaVO> getCaptcha() {
        return CommonResult.successResponse(commonManager.getCaptcha());
    }

    @Override
    public CommonResult<List<TrainingCategory>> getTrainingCategory() {
        return CommonResult.successResponse(commonManager.getTrainingCategory());
    }

    @Override
    public CommonResult<List<Tag>> getAllProblemTagsList(String oj) {
        return CommonResult.successResponse(commonManager.getAllProblemTagsList(oj));
    }

    @Override
    public CommonResult<List<ProblemTagVO>> getProblemTagsAndClassification(String oj) {
        return CommonResult.successResponse(commonManager.getProblemTagsAndClassification(oj));
    }

    @Override
    @Transactional(readOnly = true)
    public CommonResult<Collection<Tag>> getProblemTags(Long pid) {
        return readProblemMetadata(pid, () -> commonManager.getProblemTags(pid));
    }

    @Override
    @Transactional(readOnly = true)
    public CommonResult<List<Language>> getLanguages(Long pid, Boolean all) {
        return pid == null ? CommonResult.successResponse(commonManager.getLanguages(null, all))
                : readProblemMetadata(pid, () -> commonManager.getLanguages(pid, all));
    }

    @Override
    @Transactional(readOnly = true)
    public CommonResult<Collection<Language>> getProblemLanguages(Long pid) {
        return readProblemMetadata(pid, () -> commonManager.getProblemLanguages(pid));
    }

    @Override
    @Transactional(readOnly = true)
    public CommonResult<List<CodeTemplate>> getProblemCodeTemplate(Long pid) {
        return readProblemMetadata(pid, () -> commonManager.getProblemCodeTemplate(pid));
    }

    private <T> CommonResult<T> readProblemMetadata(Long pid, Supplier<T> metadata) {
        if (pid != null) {
            QueryWrapper<Problem> query = new QueryWrapper<>();
            query.select("auth", "is_group", "gid", "author").eq("id", pid);
            if (problemValidator.canReadProblemMetadata(problemEntityService.getOne(query, false))) {
                return CommonResult.successResponse(metadata.get());
            }
        }
        return CommonResult.errorResponse("题目不存在或无权查看题目信息", ResultStatus.FORBIDDEN);
    }
}
