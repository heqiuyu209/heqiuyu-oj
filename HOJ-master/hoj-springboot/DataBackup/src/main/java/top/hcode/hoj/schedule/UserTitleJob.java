package top.hcode.hoj.schedule;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import top.hcode.hoj.manager.oj.UserTitleRankManager;

/**
 * Rebuilds user algorithm-direction titles every Monday 02:00.
 * A single full scan is cheap (one aggregate query + in-memory ranking),
 * so no incremental bookkeeping is needed.
 */
@Component
@Slf4j
public class UserTitleJob {
    @Autowired private UserTitleRankManager titles;

    @Scheduled(cron = "0 0 2 * * MON", zone = "Asia/Shanghai")
    public void weeklyRebuild() {
        try {
            titles.rebuild();
            log.info("User algorithm title rebuild finished");
        } catch (Exception e) {
            // keep last week's snapshot on failure; the table is only replaced on success
            log.error("User algorithm title rebuild failed; retaining previous snapshot", e);
        }
    }
}
