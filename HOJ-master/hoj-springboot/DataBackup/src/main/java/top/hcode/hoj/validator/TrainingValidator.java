package top.hcode.hoj.validator;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.StatusAccessDeniedException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.training.TrainingRegisterEntityService;
import top.hcode.hoj.pojo.entity.training.Training;
import top.hcode.hoj.pojo.entity.training.TrainingRegister;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.TrainingPlatform;

import javax.annotation.Resource;
import java.util.Objects;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/21 20:55
 * @Description:
 */
@Component
public class TrainingValidator {

    @Resource
    private TrainingRegisterEntityService trainingRegisterEntityService;

    @Autowired
    private GroupValidator groupValidator;

    @Resource
    private CommonValidator commonValidator;

    public void validateTraining(Training training) throws StatusFailException {
        commonValidator.validateContent(training.getTitle(), "训练标题", 500);
        commonValidator.validateContentLength(training.getDescription(), "训练描述", 65535);
        if (training.getSourcePlatform() != null && !TrainingPlatform.supports(training.getSourcePlatform())) {
            throw new StatusFailException("请选择有效的训练来源");
        }
        if (!Objects.equals(training.getAuth(), "Public")
                && !Objects.equals(training.getAuth(), "Private")) {
            throw new StatusFailException("训练的权限类型必须为公开训练(Public)、私有训练(Private)！");
        }
    }

    public void validateTrainingAuth(Training training) throws StatusAccessDeniedException, StatusForbiddenException {
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        validateTrainingAuth(training, userRolesVo);
    }


    public void validateTrainingAuth(Training training, AccountProfile userRolesVo) throws StatusAccessDeniedException, StatusForbiddenException {
        switch (getTrainingAccess(training, userRolesVo)) {
            case GROUP_MEMBERSHIP_REQUIRED:
                throw new StatusForbiddenException("对不起，您并非该团队内的成员，无权操作！");
            case LOGIN_REQUIRED:
                throw new StatusAccessDeniedException("该训练属于私有题单，请先登录以校验权限！");
            case PASSWORD_REQUIRED:
                throw new StatusAccessDeniedException("该训练属于私有，请先使用专属密码注册！");
            case REGISTRATION_DISABLED:
                throw new StatusForbiddenException("错误：你已被禁止参加该训练！");
            case ALLOWED:
                return;
        }
    }

    public Access getTrainingAccess(Training training, AccountProfile user) {
        boolean isRoot = SecurityUtils.getSubject().hasRole("root");
        if (Boolean.TRUE.equals(training.getIsGroup()) && !isRoot
                && (user == null || !groupValidator.isGroupMember(user.getUid(), training.getGid()))) {
            return Access.GROUP_MEMBERSHIP_REQUIRED;
        }
        return registrationAccess(training, user, isRoot);
    }

    private Access registrationAccess(Training training, AccountProfile user, boolean isRoot) {
        if (!Constants.Training.AUTH_PRIVATE.getValue().equals(training.getAuth())) {
            return Access.ALLOWED;
        }
        if (user == null) {
            return Access.LOGIN_REQUIRED;
        }
        if (isRoot || Objects.equals(training.getAuthor(), user.getUsername())
                || (Boolean.TRUE.equals(training.getIsGroup()) && groupValidator.isGroupRoot(user.getUid(), training.getGid()))) {
            return Access.ALLOWED;
        }
        QueryWrapper<TrainingRegister> query = new QueryWrapper<>();
        query.eq("tid", training.getId()).eq("uid", user.getUid());
        TrainingRegister registration = trainingRegisterEntityService.getOne(query, false);
        if (registration == null) {
            return Access.PASSWORD_REQUIRED;
        }
        return Boolean.TRUE.equals(registration.getStatus()) ? Access.ALLOWED : Access.REGISTRATION_DISABLED;
    }

    public boolean isInTrainingOrAdmin(Training training, AccountProfile user) throws StatusAccessDeniedException {
        Access access = registrationAccess(training, user, SecurityUtils.getSubject().hasRole("root"));
        if (access == Access.LOGIN_REQUIRED) {
            throw new StatusAccessDeniedException("该训练属于私有题单，请先登录以校验权限！");
        }
        return access == Access.ALLOWED;
    }

    public enum Access {
        ALLOWED,
        GROUP_MEMBERSHIP_REQUIRED,
        LOGIN_REQUIRED,
        PASSWORD_REQUIRED,
        REGISTRATION_DISABLED
    }
}
