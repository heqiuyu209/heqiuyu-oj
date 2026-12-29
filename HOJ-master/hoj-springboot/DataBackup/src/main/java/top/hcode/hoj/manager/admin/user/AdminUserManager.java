package top.hcode.hoj.manager.admin.user;

import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.SecureUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.user.UserInfoEntityService;
import top.hcode.hoj.dao.user.UserRecordEntityService;
import top.hcode.hoj.dao.user.UserRoleEntityService;
import top.hcode.hoj.manager.msg.AdminNoticeManager;
import top.hcode.hoj.pojo.dto.AdminEditUserDTO;
import top.hcode.hoj.pojo.entity.user.UserInfo;
import top.hcode.hoj.pojo.entity.user.UserRecord;
import top.hcode.hoj.pojo.entity.user.UserRole;
import top.hcode.hoj.pojo.vo.UserRolesVO;
import top.hcode.hoj.shiro.AccountProfile;
import top.hcode.hoj.utils.Constants;
import top.hcode.hoj.utils.RedisUtils;
import top.hcode.hoj.utils.UserGradeUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/9 21:05
 * @Description:
 */
@Component
@Slf4j(topic = "hoj")
public class AdminUserManager {

    @Autowired
    private UserRoleEntityService userRoleEntityService;

    @Autowired
    private UserInfoEntityService userInfoEntityService;

    @Autowired
    private AdminNoticeManager adminNoticeManager;

    @Autowired
    private UserRecordEntityService userRecordEntityService;

    @Autowired
    private RedisUtils redisUtils;

    @Autowired
    private PlatformTransactionManager transactionManager;

    public IPage<UserRolesVO> getUserList(Integer limit, Integer currentPage, Boolean onlyAdmin, String keyword) {
        if (currentPage == null || currentPage < 1) currentPage = 1;
        if (limit == null || limit < 1) limit = 10;
        if (keyword != null) {
            keyword = keyword.trim();
        }
        return userRoleEntityService.getUserList(limit, currentPage, keyword, onlyAdmin);
    }

    public void editUser(AdminEditUserDTO adminEditUserDto) throws StatusFailException {

        String username = adminEditUserDto.getUsername();
        String uid = adminEditUserDto.getUid();
        String realname = adminEditUserDto.getRealname();
        String email = adminEditUserDto.getEmail();
        String password = adminEditUserDto.getPassword();
        int type = adminEditUserDto.getType();
        int status = adminEditUserDto.getStatus();
        boolean setNewPwd = adminEditUserDto.getSetNewPwd();

        String titleName = adminEditUserDto.getTitleName();
        String titleColor = adminEditUserDto.getTitleColor();
        String number = adminEditUserDto.getNumber();
        Integer grade = UserGradeUtils.resolveAndValidateGrade(adminEditUserDto.getGrade(), number);

        if (!StringUtils.isEmpty(realname) && realname.length() > 50) {
            throw new StatusFailException("真实姓名的长度不能超过50位");
        }

        if (!StringUtils.isEmpty(titleName) && titleName.length() > 20) {
            throw new StatusFailException("头衔的长度建议不要超过20位");
        }

        if (!StringUtils.isEmpty(password) && (password.length() < 6 || password.length() > 20)) {
            throw new StatusFailException("密码长度建议为6~20位！");
        }

        if (username.length() > 20) {
            throw new StatusFailException("用户名长度建议不能超过20位!");
        }

        if (StrUtil.isBlank(email)) {
            email = null;
        } else {
            QueryWrapper<UserInfo> emailUserInfoQueryWrapper = new QueryWrapper<>();
            emailUserInfoQueryWrapper.select("uuid", "email")
                    .eq("email", email);
            UserInfo userInfo = userInfoEntityService.getOne(emailUserInfoQueryWrapper, false);
            if (userInfo != null && !Objects.equals(userInfo.getUuid(), adminEditUserDto.getUid())) {
                throw new StatusFailException("修改失败，邮箱已被使用，请重新设置其他邮箱！");
            }
        }

        UpdateWrapper<UserInfo> userInfoUpdateWrapper = new UpdateWrapper<>();
        userInfoUpdateWrapper.eq("uuid", uid)
                .set("username", username)
                .set("realname", realname)
                .set("email", email)
                .set(setNewPwd, "password", SecureUtil.md5(password))
                .set("title_name", titleName)
                .set("title_color", titleColor)
                .set("status", status);
        if (number != null) {
            userInfoUpdateWrapper.set("number", StrUtil.isBlank(number) ? null : number.trim());
        }
        if (adminEditUserDto.getGrade() != null || number != null) {
            userInfoUpdateWrapper.set("grade", grade);
        }
        if (setNewPwd) {
            userInfoUpdateWrapper.setSql("credential_version = credential_version + 1");
        }
        boolean updateUserInfo = userInfoEntityService.update(userInfoUpdateWrapper);

        QueryWrapper<UserRole> userRoleQueryWrapper = new QueryWrapper<>();
        userRoleQueryWrapper.eq("uid", uid);
        UserRole userRole = userRoleEntityService.getOne(userRoleQueryWrapper, false);
        boolean changeUserRole = false;
        int oldType = userRole.getRoleId().intValue();
        if (userRole.getRoleId().intValue() != type) {
            userRole.setRoleId((long) type);
            changeUserRole = userRoleEntityService.updateById(userRole);
            if (type == 1000 || oldType == 1000) {
                // 新增或者去除超级管理员需要删除缓存
                String cacheKey = Constants.Account.SUPER_ADMIN_UID_LIST_CACHE.getCode();
                redisUtils.del(cacheKey);
            }
        }
        if (updateUserInfo && setNewPwd) {
            // 需要重新登录
            userRoleEntityService.deleteCache(uid, true);
        } else if (changeUserRole) {
            // 需要重新授权
            userRoleEntityService.deleteCache(uid, false);
        }

        if (changeUserRole) {
            // 获取当前登录的用户
            AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
            String title = "权限变更通知(Authority Change Notice)";
            String content = userRoleEntityService.getAuthChangeContent(oldType, type);
            adminNoticeManager.addSingleNoticeToUser(userRolesVo.getUid(), uid, title, content, "Sys");
        }

    }

    public void deleteUser(List<String> deleteUserIdList) throws StatusFailException {
        boolean isOk = userInfoEntityService.removeByIds(deleteUserIdList);
        if (!isOk) {
            throw new StatusFailException("删除失败！");
        }
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        log.info("[{}],[{}],uidList:[{}],operatorUid:[{}],operatorUsername:[{}]",
                "Admin_User", "Delete", deleteUserIdList, userRolesVo.getUid(), userRolesVo.getUsername());
    }

    public void insertBatchUser(List<List<String>> users) throws StatusFailException {
        if (users == null) {
            throw new StatusFailException("插入的用户数据不能为空！");
        }
        TransactionTemplate rowTransaction = new TransactionTemplate(transactionManager);
        rowTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<String> successUidList = new ArrayList<>();
        List<String> failedUsers = new ArrayList<>();
        int rowNumber = 0;
        for (List<String> user : users) {
            rowNumber++;
            String uuid;
            try {
                uuid = rowTransaction.execute(status -> {
                    try {
                        return addNewUser(user);
                    } catch (StatusFailException e) {
                        status.setRollbackOnly();
                        return null;
                    }
                });
            } catch (RuntimeException e) {
                uuid = null;
            }
            if (uuid != null) {
                successUidList.add(uuid);
            } else {
                String name = user == null || user.isEmpty() ? null : user.get(0);
                failedUsers.add(StringUtils.hasText(name) ? name : "第 " + rowNumber + " 行");
            }
        }
        if (!successUidList.isEmpty()) {
            adminNoticeManager.syncNoticeToNewRegisterBatchUser(successUidList);
        }
        if (!failedUsers.isEmpty()) {
            throw new StatusFailException("[导入结果] 成功数：" + successUidList.size()
                    + ",  失败数：" + failedUsers.size() + ",  失败的用户名：" + failedUsers);
        }
    }

    private String addNewUser(List<String> user) throws StatusFailException {
        String uuid = IdUtil.simpleUUID();
        UserInfo userInfo = new UserInfo()
                .setUuid(uuid)
                .setUsername(user.get(0))
                .setPassword(SecureUtil.md5(user.get(1)))
                .setEmail(user.size() <= 2 || StringUtils.isEmpty(user.get(2)) ? null : user.get(2));

        if (user.size() >= 4) {
            String realname = user.get(3);
            if (!StringUtils.isEmpty(realname)) {
                userInfo.setRealname(user.get(3));
            }
        }

        if (user.size() >= 5) {
            String gender = user.get(4);
            if ("male".equals(gender.toLowerCase()) || "0".equals(gender)) {
                userInfo.setGender("male");
            } else if ("female".equals(gender.toLowerCase()) || "1".equals(gender)) {
                userInfo.setGender("female");
            }
        }

        if (user.size() >= 6) {
            String nickname = user.get(5);
            if (!StringUtils.isEmpty(nickname)) {
                userInfo.setNickname(nickname);
            }
        }

        if (user.size() >= 7) {
            String school = user.get(6);
            if (!StringUtils.isEmpty(school)) {
                userInfo.setSchool(school);
            }
        }

        Integer explicitGrade = null;
        if (user.size() >= 8 && StringUtils.hasText(user.get(7))) {
            String col8 = user.get(7).trim();
            if (user.size() == 8 && col8.matches("^(?:20)?[0-9]{2}级?$")) {
                explicitGrade = UserGradeUtils.parseGradeText(col8);
            } else {
                userInfo.setNumber(col8);
            }
        }
        if (user.size() >= 9 && StringUtils.hasText(user.get(8))) {
            explicitGrade = UserGradeUtils.parseGradeText(user.get(8));
        }
        String numberForGrade = StringUtils.hasText(userInfo.getNumber())
                ? userInfo.getNumber()
                : (UserGradeUtils.parseGradeFromNumber(userInfo.getUsername()) != null ? userInfo.getUsername() : null);
        userInfo.setGrade(UserGradeUtils.resolveAndValidateGrade(explicitGrade, numberForGrade));


        UserRole userRole = new UserRole()
                .setRoleId(1002L)
                .setUid(uuid);
        UserRecord userRecord = new UserRecord().setUid(uuid);
        if (!userInfoEntityService.save(userInfo) || !userRoleEntityService.save(userRole)
                || !userRecordEntityService.save(userRecord)) {
            throw new StatusFailException("生成用户失败");
        }
        return uuid;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<Object, Object> generateUser(Map<String, Object> params) throws StatusFailException {

        String prefix = params.get("prefix") == null ? "" : String.valueOf(params.get("prefix")).trim();
        String suffix = params.get("suffix") == null ? "" : String.valueOf(params.get("suffix")).trim();
        int numberFrom = toIntParam(params.get("number_from"), 1);
        int numberTo = toIntParam(params.get("number_to"), 10);
        int passwordLength = toIntParam(params.get("password_length"), 6);
        int padWidth = toIntParam(params.get("pad_width"), 0);
        String school = params.get("school") == null ? "" : String.valueOf(params.get("school")).trim();
        String passwordMode = params.get("password_mode") == null ? "random" : String.valueOf(params.get("password_mode")).trim();
        String fixedPassword = params.get("fixed_password") == null ? "" : String.valueOf(params.get("fixed_password"));
        String passwordPrefix = params.get("password_prefix") == null ? "" : String.valueOf(params.get("password_prefix")).trim();
        long roleId = toLongParam(params.get("role_id"), 1002L);

        if (numberFrom > numberTo) {
            throw new StatusFailException("开始数字不能大于结束数字");
        }
        int count = numberTo - numberFrom + 1;
        if (count > 500) {
            throw new StatusFailException("单次最多生成 500 个用户");
        }
        if (padWidth < 0 || padWidth > 10) {
            throw new StatusFailException("编号补零位数需在 0~10 之间");
        }
        if (school.length() > 100) {
            throw new StatusFailException("学校或班级长度不能超过 100 个字符");
        }
        if (roleId != 1002L && roleId != 1008L) {
            throw new StatusFailException("批量生成仅支持普通用户(1002)或教师/出题人(1008)");
        }
        if (!"random".equals(passwordMode) && !"fixed".equals(passwordMode) && !"prefix_suffix6".equals(passwordMode)) {
            throw new StatusFailException("不支持的密码生成模式");
        }
        if ("random".equals(passwordMode) && (passwordLength < 6 || passwordLength > 20)) {
            throw new StatusFailException("随机密码长度需在 6~20 位之间");
        }
        if ("fixed".equals(passwordMode) && (fixedPassword.trim().isEmpty() || fixedPassword.length() < 6 || fixedPassword.length() > 20)) {
            throw new StatusFailException("统一初始密码长度需在 6~20 位之间");
        }

        List<UserInfo> userInfoList = new LinkedList<>();
        List<UserRole> userRoleList = new LinkedList<>();
        List<UserRecord> userRecordList = new LinkedList<>();

        Map<String, String> userInfo = new LinkedHashMap<>();
        for (int num = numberFrom; num <= numberTo; num++) {
            String uuid = IdUtil.simpleUUID();
            String seq = padWidth > 0 ? String.format("%0" + padWidth + "d", num) : String.valueOf(num);
            String username = prefix + seq + suffix;
            if (username.length() > 20) {
                throw new StatusFailException("生成的用户名长度不能超过 20 位: " + username);
            }
            String password = resolveGeneratedPassword(passwordMode, passwordLength, fixedPassword, passwordPrefix, username);
            UserInfo entity = new UserInfo()
                    .setUuid(uuid)
                    .setUsername(username)
                    .setPassword(SecureUtil.md5(password));
            if (!school.isEmpty()) {
                entity.setSchool(school);
            }
            userInfoList.add(entity);
            userInfo.put(username, password);
            userRoleList.add(new UserRole()
                    .setRoleId(roleId)
                    .setUid(uuid));
            userRecordList.add(new UserRecord().setUid(uuid));
        }
        boolean result1 = userInfoEntityService.saveBatch(userInfoList);
        boolean result2 = userRoleEntityService.saveBatch(userRoleList);
        boolean result3 = userRecordEntityService.saveBatch(userRecordList);
        if (result1 && result2 && result3) {
            String key = IdUtil.simpleUUID();
            if (!redisUtils.set(Constants.Account.GENERATED_USERS.getCode() + key, userInfo, 1800)) {
                throw new StatusFailException("保存账号导出数据失败，请稍后重试");
            }
            List<String> uidList = userInfoList.stream().map(UserInfo::getUuid).collect(Collectors.toList());
            adminNoticeManager.syncNoticeToNewRegisterBatchUser(uidList);
            return MapUtil.builder().put("key", key).map();
        } else {
            throw new StatusFailException("生成指定用户失败！注意查看组合生成的用户名是否已有存在的！");
        }
    }

    private int toIntParam(Object value, int defaultValue) throws StatusFailException {
        if (value == null || String.valueOf(value).trim().isEmpty()) {
            return defaultValue;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new StatusFailException("数字参数格式无效");
        }
    }

    private long toLongParam(Object value, long defaultValue) throws StatusFailException {
        if (value == null || String.valueOf(value).trim().isEmpty()) {
            return defaultValue;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            throw new StatusFailException("角色参数格式无效");
        }
    }

    private String resolveGeneratedPassword(String mode, int passwordLength, String fixedPassword,
                                            String passwordPrefix, String username) throws StatusFailException {
        if ("fixed".equals(mode)) {
            return fixedPassword;
        }
        if ("prefix_suffix6".equals(mode)) {
            String tail = username.length() > 6 ? username.substring(username.length() - 6) : username;
            String candidate = passwordPrefix + tail;
            if (candidate.length() < 6 || candidate.length() > 20) {
                throw new StatusFailException("按规则生成的密码长度需在 6~20 位之间: " + username);
            }
            return candidate;
        }
        return RandomUtil.randomString(passwordLength);
    }
}
