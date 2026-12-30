package top.hcode.hoj.manager.admin.contest;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import top.hcode.hoj.common.exception.StatusFailException;
import top.hcode.hoj.controller.admin.AdminContestController;
import top.hcode.hoj.pojo.entity.contest.Contest;
import top.hcode.hoj.pojo.vo.AdminContestVO;

import java.lang.reflect.Method;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class AdminContestRatedUpdateTest {

    private final AdminContestManager manager = new AdminContestManager();

    private Contest ratedContest(long startOffsetMs, long endOffsetMs) {
        long now = System.currentTimeMillis();
        return new Contest()
                .setId(1002L)
                .setRated(true)
                .setAuth(0)
                .setType(0)
                .setOiRankScoreType("Highest")
                .setStartTime(new Date(now + startOffsetMs))
                .setEndTime(new Date(now + endOffsetMs));
    }

    private AdminContestVO copy(Contest contest) {
        AdminContestVO dto = new AdminContestVO();
        dto.setId(contest.getId());
        dto.setRated(contest.getRated());
        dto.setAuth(contest.getAuth());
        dto.setType(contest.getType());
        dto.setOiRankScoreType(contest.getOiRankScoreType());
        dto.setStartTime(new Date(contest.getStartTime().getTime()));
        dto.setEndTime(new Date(contest.getEndTime().getTime()));
        return dto;
    }

    @Test
    void updateContestControllerMethodMustNotDeclareTransactional() throws NoSuchMethodException {
        Method method = AdminContestController.class.getMethod("updateContest", AdminContestVO.class);
        assertFalse(method.isAnnotationPresent(Transactional.class));
    }

    @Test
    void rootCanExtendRunningRatedContestEndTime() {
        Contest previous = ratedContest(-600_000L, 600_000L);
        AdminContestVO dto = copy(previous);
        dto.setEndTime(new Date(previous.getEndTime().getTime() + 1_800_000L));
        assertDoesNotThrow(() -> manager.validateRated(previous, dto, true));
    }

    @Test
    void nonRootCannotExtendRunningRatedContestEndTime() {
        Contest previous = ratedContest(-600_000L, 600_000L);
        AdminContestVO dto = copy(previous);
        dto.setEndTime(new Date(previous.getEndTime().getTime() + 1_800_000L));
        StatusFailException ex = assertThrows(StatusFailException.class,
                () -> manager.validateRated(previous, dto, false));
        assertTrue(ex.getMessage().contains("超级管理员"));
    }

    @Test
    void rootCannotShortenRunningRatedContestEndTime() {
        Contest previous = ratedContest(-600_000L, 600_000L);
        AdminContestVO dto = copy(previous);
        dto.setEndTime(new Date(previous.getEndTime().getTime() - 60_000L));
        StatusFailException ex = assertThrows(StatusFailException.class,
                () -> manager.validateRated(previous, dto, true));
        assertTrue(ex.getMessage().contains("向后延长"));
    }

    @Test
    void rootCannotExtendEndedRatedContestEndTime() {
        Contest previous = ratedContest(-3_600_000L, -60_000L);
        AdminContestVO dto = copy(previous);
        dto.setEndTime(new Date(System.currentTimeMillis() + 1_800_000L));
        StatusFailException ex = assertThrows(StatusFailException.class,
                () -> manager.validateRated(previous, dto, true));
        assertTrue(ex.getMessage().contains("已结束"));
    }

    @Test
    void rootCannotChangeStartTimeOrRatedFlagAfterStart() {
        Contest previous = ratedContest(-600_000L, 600_000L);
        AdminContestVO changeStart = copy(previous);
        changeStart.setStartTime(new Date(previous.getStartTime().getTime() - 60_000L));
        assertThrows(StatusFailException.class, () -> manager.validateRated(previous, changeStart, true));

        AdminContestVO changeRated = copy(previous);
        changeRated.setRated(false);
        assertThrows(StatusFailException.class, () -> manager.validateRated(previous, changeRated, true));
    }
}
