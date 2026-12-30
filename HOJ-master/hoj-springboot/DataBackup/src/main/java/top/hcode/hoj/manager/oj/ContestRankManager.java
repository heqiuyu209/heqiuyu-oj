package top.hcode.hoj.manager.oj;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Component;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.pojo.vo.OIContestRankVO;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @Author: Himit_ZH
 * @Date: 2022/3/11 20:30
 * @Description:
 */
@Component
public class ContestRankManager {


    @Resource
    private ContestCalculateRankManager contestCalculateRankManager;

    @Resource
    private ContestUpsolveManager contestUpsolveManager;

    /**
     * @param isOpenSealRank 是否封榜
     * @param removeStar     是否移除打星队伍
     * @param currentUserId  当前用户id
     * @param concernedList  关联比赛的id列表
     * @param contest        比赛信息
     * @param currentPage    当前页面
     * @param limit          分页大小
     * @param keyword        搜索关键词：匹配学校或榜单显示名称
     * @param showUpsolve     是否显示补题选手
     * @desc 获取ACM比赛排行榜
     */
    public IPage<ACMContestRankVO> getContestACMRankPage(Boolean isOpenSealRank,
                                                         Boolean removeStar,
                                                         String currentUserId,
                                                         List<String> concernedList,
                                                         List<Integer> externalCidList,
                                                         Contest contest,
                                                         int currentPage,
                                                         int limit,
                                                         String keyword,
                                                         boolean showUpsolve) {
        return getContestACMRankPage(isOpenSealRank, removeStar, currentUserId, concernedList,
                externalCidList, contest, currentPage, limit, keyword, showUpsolve, true);
    }

    public IPage<ACMContestRankVO> getContestACMRankPage(Boolean isOpenSealRank,
                                                         Boolean removeStar,
                                                         String currentUserId,
                                                         List<String> concernedList,
                                                         List<Integer> externalCidList,
                                                         Contest contest,
                                                         int currentPage,
                                                         int limit,
                                                         String keyword,
                                                         boolean showUpsolve,
                                                         boolean includeGhost) {

        // 进行排序计算
        List<ACMContestRankVO> orderResultList = contestCalculateRankManager.calcACMRank(isOpenSealRank,
                removeStar,
                contest,
                currentUserId,
                concernedList,
                externalCidList,
                false);
        if (!includeGhost) {
            orderResultList = filterOutGhostAndRerank(orderResultList);
        }
        return acmPage(contest, orderResultList, currentPage, limit, keyword, showUpsolve, removeStar);
    }

    private List<ACMContestRankVO> filterOutGhostAndRerank(List<ACMContestRankVO> rows) {
        List<ACMContestRankVO> filtered = rows.stream()
                .filter(row -> !Boolean.TRUE.equals(row.getIsGhost()))
                .collect(Collectors.toList());
        int rankNum = 1;
        ACMContestRankVO prev = null;
        for (ACMContestRankVO row : filtered) {
            if (Integer.valueOf(-1).equals(row.getRank())) continue;
            if (prev != null && row.getAc().equals(prev.getAc()) && row.getTotalTime().equals(prev.getTotalTime())) {
                row.setRank(prev.getRank());
            } else {
                row.setRank(rankNum);
            }
            prev = row;
            rankNum++;
        }
        return filtered;
    }


    /**
     * @param isOpenSealRank 是否封榜
     * @param removeStar     是否移除打星队伍
     * @param currentUserId  当前用户id
     * @param concernedList  关联比赛的id列表
     * @param contest        比赛信息
     * @param currentPage    当前页面
     * @param limit          分页大小
     * @param keyword        搜索关键词：匹配学校或榜单显示名称
     * @param showUpsolve     是否显示补题选手
     * @desc 获取OI比赛排行榜
     */
    public IPage<OIContestRankVO> getContestOIRankPage(Boolean isOpenSealRank,
                                                       Boolean removeStar,
                                                       String currentUserId,
                                                       List<String> concernedList,
                                                       List<Integer> externalCidList,
                                                       Contest contest,
                                                       int currentPage,
                                                       int limit,
                                                       String keyword,
                                                       boolean showUpsolve) {

        List<OIContestRankVO> orderResultList = contestCalculateRankManager.calcOIRank(isOpenSealRank,
                removeStar,
                contest,
                currentUserId,
                concernedList,
                externalCidList,
                false);
        return oiPage(contest, orderResultList, currentPage, limit, keyword, showUpsolve, removeStar);
    }

    /**
     * 获取ACM比赛排行榜外榜
     *
     * @param isOpenSealRank  是否开启封榜
     * @param removeStar      是否移除打星队伍
     * @param contest         比赛信息
     * @param currentUserId   当前用户id
     * @param concernedList   关注用户uid列表
     * @param externalCidList 关联比赛id列表
     * @param currentPage     当前页码
     * @param limit           分页大小
     * @param keyword         搜索关键词
     * @param useCache        是否启用缓存
     * @param cacheTime       缓存时间（秒）
     * @param showUpsolve      是否显示补题选手
     * @return
     */
    public IPage<ACMContestRankVO> getACMContestScoreboard(Boolean isOpenSealRank,
                                                           Boolean removeStar,
                                                           Contest contest,
                                                           String currentUserId,
                                                           List<String> concernedList,
                                                           List<Integer> externalCidList,
                                                           int currentPage,
                                                           int limit,
                                                           String keyword,
                                                           Boolean useCache,
                                                           Long cacheTime,
                                                           boolean showUpsolve) {
        if (CollectionUtil.isNotEmpty(externalCidList)) {
            useCache = false;
        }
        List<ACMContestRankVO> acmContestRankVOS = contestCalculateRankManager.calcACMRank(isOpenSealRank,
                removeStar,
                contest,
                currentUserId,
                concernedList,
                externalCidList,
                useCache,
                cacheTime,
                false);
        return acmPage(contest, acmContestRankVOS, currentPage, limit, keyword, showUpsolve, removeStar);
    }

    /**
     * 获取OI比赛排行榜外榜
     *
     * @param isOpenSealRank  是否开启封榜
     * @param removeStar      是否移除打星队伍
     * @param contest         比赛信息
     * @param currentUserId   当前用户id
     * @param concernedList   关注用户uid列表
     * @param externalCidList 关联比赛id列表
     * @param currentPage     当前页码
     * @param limit           分页大小
     * @param keyword         搜索关键词
     * @param useCache        是否启用缓存
     * @param cacheTime       缓存时间（秒）
     * @param showUpsolve      是否显示补题选手
     * @return
     */
    public IPage<OIContestRankVO> getOIContestScoreboard(Boolean isOpenSealRank,
                                                         Boolean removeStar,
                                                         Contest contest,
                                                         String currentUserId,
                                                         List<String> concernedList,
                                                         List<Integer> externalCidList,
                                                         int currentPage,
                                                         int limit,
                                                         String keyword,
                                                         Boolean useCache,
                                                         Long cacheTime,
                                                         boolean showUpsolve) {

        if (CollectionUtil.isNotEmpty(externalCidList)) {
            useCache = false;
        }
        List<OIContestRankVO> oiContestRankVOList = contestCalculateRankManager.calcOIRank(isOpenSealRank,
                removeStar,
                contest,
                currentUserId,
                concernedList,
                externalCidList,
                useCache,
                cacheTime,
                false);
        return oiPage(contest, oiContestRankVOList, currentPage, limit, keyword, showUpsolve, removeStar);
    }

    private IPage<ACMContestRankVO> acmPage(Contest contest, List<ACMContestRankVO> rows, int currentPage,
                                           int limit, String keyword, boolean showUpsolve, boolean removeStar) {
        if (showUpsolve) {
            rows = contestUpsolveManager.appendUnrankedParticipants(contest, rows, removedStarAccounts(contest, removeStar),
                    user -> BeanUtil.copyProperties(user, ACMContestRankVO.class).setUid(user.getUuid())
                            .setUpsolveOnly(true).setSubmissionInfo(new HashMap<>()));
        }
        if (StrUtil.isNotBlank(keyword)) {
            String finalKeyword = keyword.trim().toLowerCase();
            rows = rows.stream().filter(row -> filterBySchoolORRankShowName(finalKeyword, row.getSchool(),
                    getUserRankShowName(contest.getRankShowName(), row.getUsername(), row.getRealname(), row.getNickname())))
                    .collect(Collectors.toList());
        }
        return getPagingRankList(rows, currentPage, limit);
    }

    private IPage<OIContestRankVO> oiPage(Contest contest, List<OIContestRankVO> rows, int currentPage,
                                         int limit, String keyword, boolean showUpsolve, boolean removeStar) {
        if (showUpsolve) {
            rows = contestUpsolveManager.appendUnrankedParticipants(contest, rows, removedStarAccounts(contest, removeStar),
                    user -> BeanUtil.copyProperties(user, OIContestRankVO.class).setUid(user.getUuid())
                            .setUpsolveOnly(true).setSubmissionInfo(new HashMap<>()));
        }
        if (StrUtil.isNotBlank(keyword)) {
            String finalKeyword = keyword.trim().toLowerCase();
            rows = rows.stream().filter(row -> filterBySchoolORRankShowName(finalKeyword, row.getSchool(),
                    getUserRankShowName(contest.getRankShowName(), row.getUsername(), row.getRealname(), row.getNickname())))
                    .collect(Collectors.toList());
        }
        return getPagingRankList(rows, currentPage, limit);
    }

    private Set<String> removedStarAccounts(Contest contest, boolean removeStar) {
        return removeStar ? contestCalculateRankManager.starAccountToMap(contest.getStarAccount()).keySet()
                : Collections.emptySet();
    }

    private <T> Page<T> getPagingRankList(List<T> rankList, int currentPage, int limit) {
        Page<T> page = new Page<>(currentPage, limit);
        int count = rankList.size();
        List<T> pageList = new ArrayList<>();
        int currId = currentPage > 1 ? (currentPage - 1) * limit : 0;
        for (int i = 0; i < limit && i < count - currId; i++) {
            pageList.add(rankList.get(currId + i));
        }
        page.setSize(limit);
        page.setCurrent(currentPage);
        page.setTotal(count);
        page.setRecords(pageList);
        return page;
    }

    private String getUserRankShowName(String contestRankShowName, String username, String realName, String nickname) {
        switch (contestRankShowName) {
            case "username":
                return username;
            case "realname":
                return realName;
            case "nickname":
                return nickname;
        }
        return null;
    }

    private boolean filterBySchoolORRankShowName(String keyword, String school, String rankShowName) {
        if (StrUtil.isNotEmpty(school) && school.toLowerCase().contains(keyword)) {
            return true;
        }
        return StrUtil.isNotEmpty(rankShowName) && rankShowName.toLowerCase().contains(keyword);
    }

}
