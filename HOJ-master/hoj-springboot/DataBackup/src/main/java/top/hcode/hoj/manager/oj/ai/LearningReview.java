package top.hcode.hoj.manager.oj.ai;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.dao.contest.ContestEntityService;
import top.hcode.hoj.manager.oj.ContestManager;
import top.hcode.hoj.manager.oj.ContestUpsolveManager;
import top.hcode.hoj.pojo.dto.ContestRankDTO;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.pojo.vo.OIContestRankVO;
import top.hcode.hoj.pojo.vo.ContestUpsolveVO;
import top.hcode.hoj.validator.ContestValidator;

import java.util.*;
import static top.hcode.hoj.manager.oj.ai.PlanningData.*;

@Service
public class LearningReview {
    @Autowired private AiAccessGuard access;
    @Autowired private LearningAccountTasks tasks;
    @Autowired private ContestManager contests;
    @Autowired private ContestEntityService contestStore;
    @Autowired private ContestValidator validator;
    @Autowired private ContestUpsolveManager upsolve;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlanningData data;
    @Autowired private AiAssistantManager assistant;

    public static class Consent {
        public String modelFingerprint, materialFingerprint;
        public boolean allowReview;
    }

    private Map<String,Object> material(String uid,String kind,String id) {
        access.requirePlanning(uid);
        Map<String,Object> material;
        if ("plan".equals(kind) && id.matches("[0-9a-f]{32}")) {
            List<Map<String,Object>> items=rows(tasks.list(uid,id,1,null),"items");
            if(items.isEmpty()) throw new ObjectiveException(404,"没有可复盘的本人训练任务");
            material=training(items);
        } else if ("contest".equals(kind) && id.matches("[1-9][0-9]{0,17}")) {
            material=contest(uid,Long.parseLong(id));
        } else throw new ObjectiveException(400,"复盘对象无效");
        access.requirePlanning(uid);
        return material;
    }

    static Map<String,Object> training(List<Map<String,Object>> items) {
        int programming=0, attempted=0, accepted=0, onTime=0, reading=0, selfDone=0, unavailable=0;
        for (Map<String,Object> item:items) {
            if ("READING".equals(item.get("kind"))) {
                reading++;
                if ("DONE".equals(item.get("status"))) selfDone++;
            } else {
                programming++;
                if ("UNAVAILABLE".equals(item.get("status"))) unavailable++;
                if (item.get("firstSubmitId")!=null) attempted++;
                if ("DONE".equals(item.get("status"))) accepted++;
                if (Boolean.TRUE.equals(item.get("onTime"))) onTime++;
            }
        }
        return fields("kind","TRAINING","编程任务总数",programming,"有有效提交的任务数",attempted,
                "判题通过任务数",accepted,"原截止日期内通过的任务数",onTime,"当前不可见的任务数",unavailable,
                "阅读任务总数",reading,"本人自报完成阅读数",selfDone);
    }

    private Map<String,Object> contest(String uid,long cid) {
        Contest entity=contestStore.getById(cid);
        if (entity==null || !Boolean.TRUE.equals(entity.getVisible()) || entity.getEndTime()==null
                || entity.getEndTime().getTime()>System.currentTimeMillis()) throw new ObjectiveException(404,"暂无可见的赛后成绩");
        if (validator.isSealRank(uid,entity,false,false)) throw new ObjectiveException(403,"成绩解封后可复盘");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM contest_paper WHERE contest_id=?",Integer.class,cid)>0)
            throw new ObjectiveException(400,"混合卷成绩请查看比赛成绩页");
        ContestRankDTO query=new ContestRankDTO();
        query.setCid(cid); query.setCurrentPage(1); query.setLimit(1); query.setContainsEnd(false);
        IPage<?> rank;
        try { rank=contests.getContestRank(query); }
        catch (StatusFailException | StatusForbiddenException e) { throw new ObjectiveException(403,"当前无法查看本场成绩"); }
        // The official rank manager puts the current participant at the front; check ownership even on an empty personal result.
        Map<String,Object> summary=null;
        for (Object row:rank.getRecords()) {
            if (row instanceof ACMContestRankVO && uid.equals(((ACMContestRankVO)row).getUid())) {
                ACMContestRankVO own=(ACMContestRankVO)row;
                summary=fields("kind","ACM","赛内通过题数",own.getAc(),"赛内提交次数",own.getTotal(),"赛内罚时（秒）",own.getTotalTime());
            } else if (row instanceof OIContestRankVO && uid.equals(((OIContestRankVO)row).getUid())) {
                OIContestRankVO own=(OIContestRankVO)row;
                summary=fields("kind","OI","赛内总分",own.getTotalScore(),"赛内有得分记录的题数",own.getSubmissionInfo()==null?0:own.getSubmissionInfo().size());
            }
        }
        if (summary==null) throw new ObjectiveException(404,"暂无本人可见的正式成绩");
        Collection<ContestUpsolveVO> outcomes=upsolve.personalProgress(entity,uid).values();
        summary.put("赛后尝试题数",outcomes.size());
        summary.put("赛后有通过记录的题数",outcomes.stream().filter(ContestUpsolveVO::isAccepted).count());
        return summary;
    }

    public Map<String,Object> view(String uid,String kind,String id) {
        Map<String,Object> body=material(uid,kind,id);
        return fields("material",body,"materialFingerprint",hash(data.encode(body)),"observedAt",System.currentTimeMillis());
    }

    public Map<String,Object> explain(String uid,String kind,String id,Consent consent) {
        if (!consent.allowReview || consent.materialFingerprint==null) throw new ObjectiveException(400,"请确认发送这些指标");
        Map<String,Object> body=material(uid,kind,id);
        Runnable verify=()->{
            if (!consent.materialFingerprint.equals(hash(data.encode(material(uid,kind,id)))))
                throw conflict("复盘指标已更新，请重新查看");
        };
        if (!consent.materialFingerprint.equals(hash(data.encode(body)))) throw conflict("复盘指标已更新，请重新查看");
        Map<String,String> system=new LinkedHashMap<>(), user=new LinkedHashMap<>();
        system.put("role","system"); system.put("content","依据给出的计数简短复盘。分别说明判题、阅读自报、赛中和赛后证据。给出一项下次可检验的练习建议。样本有限时说明，不推测能力、用时或因果。");
        user.put("role","user"); user.put("content",data.encode(body));
        return assistant.generateFromMaterial(Arrays.asList(system,user),consent.modelFingerprint,verify);
    }
}
