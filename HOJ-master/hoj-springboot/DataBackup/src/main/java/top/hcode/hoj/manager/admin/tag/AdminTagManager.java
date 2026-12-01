package top.hcode.hoj.manager.admin.tag;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.dao.problem.TagClassificationEntityService;
import top.hcode.hoj.dao.problem.TagEntityService;
import top.hcode.hoj.manager.oj.AlgorithmCatalog;
import top.hcode.hoj.manager.oj.ProblemTagCatalog;
import top.hcode.hoj.pojo.entity.problem.Tag;
import top.hcode.hoj.pojo.entity.problem.TagClassification;
import top.hcode.hoj.shiro.AccountProfile;

import java.util.List;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/9 17:47
 * @Description:
 */
@Component
@Slf4j(topic = "hoj")
public class AdminTagManager {

    @Autowired
    private TagEntityService tagEntityService;

    @Autowired
    private TagClassificationEntityService tagClassificationEntityService;
    @Autowired private AlgorithmCatalog algorithmCatalog;
    @Autowired private ProblemTagCatalog problemTagCatalog;

    public Tag addTag(Tag tag) throws StatusFailException {
        normalizePublicTag(tag);
        try {
            if (!tagEntityService.save(tag)) {
                throw new StatusFailException("添加失败");
            }
        } catch (DuplicateKeyException e) {
            throw new StatusFailException("该标签名称已存在！请勿重复添加！");
        }
        return tag;
    }

    public void updateTag(Tag tag) throws StatusFailException {
        algorithmCatalog.requireCustomTag(tag.getId());
        if (tag.getName() != null) {
            normalizePublicTag(tag);
        }
        try {
            if (!tagEntityService.updateById(tag)) {
                throw new StatusFailException("更新失败");
            }
        } catch (DuplicateKeyException e) {
            throw new StatusFailException("该标签名称已存在！请勿重复添加！");
        }
    }

    private void normalizePublicTag(Tag tag) throws StatusFailException {
        if (tag.getGid() == null) {
            try {
                problemTagCatalog.normalizePublicTag(tag);
            } catch (IllegalArgumentException e) {
                throw new StatusFailException(e.getMessage());
            }
        }
    }

    public void deleteTag(Long tid) throws StatusFailException {
        algorithmCatalog.requireCustomTag(tid);
        boolean isOk = tagEntityService.removeById(tid);
        if (!isOk) {
            throw new StatusFailException("删除失败");
        }
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        log.info("[{}],[{}],tid:[{}],operatorUid:[{}],operatorUsername:[{}]",
                "Admin_Tag", "Delete", tid, userRolesVo.getUid(), userRolesVo.getUsername());
    }

    public List<TagClassification> getTagClassification(String oj) {
        oj = oj.toUpperCase();
        if (oj.equals("ALL")) {
            return tagClassificationEntityService.list();
        } else {
            QueryWrapper<TagClassification> tagClassificationQueryWrapper = new QueryWrapper<>();
            tagClassificationQueryWrapper.eq("oj", oj).orderByAsc("`rank`");
            return tagClassificationEntityService.list(tagClassificationQueryWrapper);
        }
    }

    public TagClassification addTagClassification(TagClassification tagClassification) throws StatusFailException {
        QueryWrapper<TagClassification> tagClassificationQueryWrapper = new QueryWrapper<>();
        tagClassificationQueryWrapper.eq("name", tagClassification.getName())
                .eq("oj", tagClassification.getOj());
        TagClassification existTagClassification = tagClassificationEntityService.getOne(tagClassificationQueryWrapper, false);

        if (existTagClassification != null) {
            throw new StatusFailException("该标签分类名称已存在！请勿重复！");
        }
        boolean isOk = tagClassificationEntityService.save(tagClassification);
        if (!isOk) {
            throw new StatusFailException("添加失败");
        }
        return tagClassification;
    }

    public void updateTagClassification(TagClassification tagClassification) throws StatusFailException {
        algorithmCatalog.requireCustomClassification(tagClassification.getId());
        boolean isOk = tagClassificationEntityService.updateById(tagClassification);
        if (!isOk) {
            throw new StatusFailException("更新失败");
        }
    }

    public void deleteTagClassification(Long tcid) throws StatusFailException {
        algorithmCatalog.requireCustomClassification(tcid);
        boolean isOk = tagClassificationEntityService.removeById(tcid);
        if (!isOk) {
            throw new StatusFailException("删除失败");
        }
        AccountProfile userRolesVo = (AccountProfile) SecurityUtils.getSubject().getPrincipal();
        log.info("[{}],[{}],tcid:[{}],operatorUid:[{}],operatorUsername:[{}]",
                "Admin_Tag_Classification", "Delete", tcid, userRolesVo.getUid(), userRolesVo.getUsername());
    }
}
