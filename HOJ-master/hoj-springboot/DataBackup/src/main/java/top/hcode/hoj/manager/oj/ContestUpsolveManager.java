package top.hcode.hoj.manager.oj;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import top.hcode.hoj.common.exception.StatusForbiddenException;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.entity.problem.Problem;
import top.hcode.hoj.pojo.entity.user.UserInfo;
import top.hcode.hoj.pojo.vo.ACMContestRankVO;
import top.hcode.hoj.pojo.vo.ContestUpsolveVO;
import top.hcode.hoj.pojo.vo.OIContestRankVO;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class ContestUpsolveManager {
    public static final int DEFAULT_DAYS = 7;
    private static final String UPSOLVE_TABLES = " FROM judge j JOIN contest_problem cp ON cp.cid=j.cid AND cp.id=j.cpid"
            + " JOIN problem p ON p.id=cp.pid";
    private static final String UPSOLVE_FILTER = " WHERE j.cid=? AND j.submit_time>=? AND j.paper_run_id IS NULL"
            + " AND j.status IN (-3,-2,-1,0,1,2,3,8)"
            + " AND NOT (COALESCE(p.is_remote,0)=1 AND (p.problem_id LIKE 'CF-%' OR p.problem_id LIKE 'GYM-%'))";

    private final JdbcTemplate jdbc;

    public ContestUpsolveManager(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static void validateSubmission(Contest contest, Problem problem, Date submittedAt) throws StatusForbiddenException {
        if (contest.getEndTime() == null || submittedAt.before(contest.getEndTime())) return;
        if (!Boolean.TRUE.equals(contest.getAllowEndSubmit())) {
            throw new StatusForbiddenException("该比赛未开放赛后补题");
        }
        if (submittedAt.getTime() >= deadline(contest)) {
            throw new StatusForbiddenException("补题已截止");
        }
        String problemId = problem.getProblemId();
        if (Boolean.TRUE.equals(problem.getIsRemote()) && problemId != null
                && (problemId.startsWith("CF-") || problemId.startsWith("GYM-"))) {
            throw new StatusForbiddenException("CF 题暂未开放赛后补题");
        }
    }

    static long deadline(Contest contest) {
        int days = contest.getUpsolveDays() == null ? DEFAULT_DAYS : contest.getUpsolveDays();
        return contest.getEndTime().getTime() + TimeUnit.DAYS.toMillis(days);
    }

    public Map<Long, ContestUpsolveVO> personalProgress(Contest contest, String uid) {
        Map<Long, ContestUpsolveVO> result = new HashMap<>();
        for (Progress row : progress(contest, Collections.singleton(uid))) {
            result.put(row.pid, row.value);
        }
        return result;
    }

    public void addRankMarks(IPage<?> page, Contest contest) {
        List<String> uids = page.getRecords().stream().map(ContestUpsolveManager::uid).distinct().collect(Collectors.toList());
        Map<String, Map<String, ContestUpsolveVO>> marks = new HashMap<>();
        for (Progress row : progress(contest, uids)) {
            marks.computeIfAbsent(row.uid, ignored -> new HashMap<>()).put(row.displayId, row.value);
        }
        for (Object row : page.getRecords()) {
            Map<String, ContestUpsolveVO> problems = marks.get(uid(row));
            if (row instanceof ACMContestRankVO) {
                ((ACMContestRankVO) row).setUpsolveInfo(problems);
            } else {
                ((OIContestRankVO) row).setUpsolveInfo(problems);
            }
        }
    }

    <T> List<T> appendUnrankedParticipants(Contest contest, List<T> ranked, Set<String> hiddenUsernames,
                                          Function<UserInfo, T> toRankRow) {
        if (!ended(contest)) return ranked;
        Set<String> registered = ranked.stream().map(ContestUpsolveManager::uid).collect(Collectors.toSet());
        List<UserInfo> participants = jdbc.query("SELECT DISTINCT u.uuid,u.username,u.realname,u.nickname,u.school,u.gender,u.avatar"
                        + UPSOLVE_TABLES + " JOIN user_info u ON u.uuid=j.uid"
                        + UPSOLVE_FILTER + " ORDER BY u.username,u.uuid",
                new BeanPropertyRowMapper<>(UserInfo.class), contest.getId(), new Timestamp(contest.getEndTime().getTime()));
        List<T> rows = new ArrayList<>(ranked);
        for (UserInfo participant : participants) {
            if (!registered.contains(participant.getUuid()) && !hiddenUsernames.contains(participant.getUsername())) {
                rows.add(toRankRow.apply(participant));
            }
        }
        return rows;
    }

    private static String uid(Object row) {
        return row instanceof ACMContestRankVO ? ((ACMContestRankVO) row).getUid() : ((OIContestRankVO) row).getUid();
    }

    private List<Progress> progress(Contest contest, Collection<String> uids) {
        if (uids.isEmpty() || !ended(contest)) {
            return Collections.emptyList();
        }
        List<Object> parameters = new ArrayList<>();
        parameters.add(contest.getId());
        parameters.add(new Timestamp(contest.getEndTime().getTime()));
        parameters.addAll(uids);
        String placeholders = String.join(",", Collections.nCopies(uids.size(), "?"));
        return jdbc.query("SELECT j.uid,cp.pid,cp.display_id,MAX(CASE WHEN j.status=0 THEN 1 ELSE 0 END) AS accepted,"
                        + " SUM(CASE WHEN j.status<>0 THEN 1 ELSE 0 END) AS wrong_attempts"
                        + UPSOLVE_TABLES + UPSOLVE_FILTER
                        + " AND j.uid IN (" + placeholders + ") GROUP BY j.uid,cp.pid,cp.display_id",
                (rs, index) -> new Progress(rs.getString("uid"), rs.getLong("pid"), rs.getString("display_id"),
                        new ContestUpsolveVO(rs.getBoolean("accepted"), rs.getInt("wrong_attempts"))), parameters.toArray());
    }

    private boolean ended(Contest contest) {
        return contest.getEndTime() != null && contest.getEndTime().getTime() <= System.currentTimeMillis();
    }

    private static final class Progress {
        final String uid;
        final long pid;
        final String displayId;
        final ContestUpsolveVO value;

        Progress(String uid, long pid, String displayId, ContestUpsolveVO value) {
            this.uid = uid;
            this.pid = pid;
            this.displayId = displayId;
            this.value = value;
        }
    }
}
