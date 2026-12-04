package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.LearningResumeManager.TargetQuery;
import top.hcode.hoj.manager.oj.StudyResumeStore.Snapshot;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static top.hcode.hoj.manager.oj.StudyResumeMySqlFixture.*;

@EnabledIfEnvironmentVariable(named = "HOJ_RESUME_TEST_DB_PREFIX", matches = ".+")
class StudyResumeReadMySqlTest {
    private StudyResumeMySqlFixture f;

    @BeforeEach void setup() throws Exception {
        f = new StudyResumeMySqlFixture();
    }

    @AfterEach void teardown() {
        if (f != null) {
            f.close();
        }
    }

    @Test void b1RestoresTheSavedActionAndFindsTheLatestEligibleSubmission() {
        f.select(ALICE, 0, 1, "101");
        f.submit(10, 101, ALICE, -1, ACTION_TIME);
        f.submit(11, 101, ALICE, 0, ACTION_TIME);
        f.submit(12, 101, ALICE, -2, ACTION_TIME.minusSeconds(1));
        f.submit(13, 101, BOB, 0, ACTION_TIME.plusSeconds(1));
        f.submit(14, 102, ALICE, -1, ACTION_TIME.plusSeconds(1));
        f.submit(15, 101, ALICE, 0, ACTION_TIME.plusSeconds(1));
        f.submit(16, 101, ALICE, 0, ACTION_TIME.plusSeconds(1));
        f.submit(17, 101, ALICE, 0, ACTION_TIME.plusSeconds(1));
        f.db.update("UPDATE judge SET cid=8 WHERE submit_id=15");
        f.db.update("UPDATE judge SET paper_run_id=8 WHERE submit_id=16");
        f.db.update("UPDATE judge SET judger='CodeforcesSync' WHERE submit_id=17");
        f.action(ALICE, 1, "submit:10");
        Map<String, Object> card = f.manager.resume(ALICE, null);
        assertEquals("OK", nested(card, "target", "available"));
        assertEquals(101L, nested(card, "target", "id"));
        assertEquals("示例题一", nested(card, "target", "title"));
        assertEquals(11L, nested(card, "liveStatus", "submitId"));
        assertEquals(0, nested(card, "liveStatus", "status"));
        assertEquals(ACTION_TIME, nested(card, "liveStatus", "submitTime"));
        assertEquals("submit:10", nested(card, "lastAction", "ref"));
        assertEquals(ACTION_TIME, nested(card, "lastAction", "eventAt"));
        assertEquals(Boolean.FALSE, card.get("degraded"));
    }

    @Test void b2MissingExplicitTargetReturnsNotFoundWithoutMarkingTheSavedTarget() {
        f.select(ALICE, 0, 1, "101");
        Map<String, Object> card = f.manager.resume(ALICE, target(1, "999"));
        assertHidden(card, "NOT_FOUND");
        assertEquals(999L, nested(card, "target", "id"));
        assertEquals(Boolean.FALSE, card.get("degraded"));
        assertEquals(10, f.store.load(ALICE).state);
        assertEquals(101L, f.store.load(ALICE).targetId);
    }

    @Test void b3NoAuthHidesDataAndLeavesTheSavedRowActive() {
        f.select(ALICE, 0, 1, "101");
        f.submit(10, 101, ALICE, -1, ACTION_TIME);
        f.action(ALICE, 1, "submit:10");
        f.db.update("UPDATE problem SET auth=2 WHERE id=101");
        assertHidden(f.manager.resume(ALICE, null), "NO_AUTH");
        assertEquals(10, f.store.load(ALICE).state);
        assertEquals("submit:10", f.store.load(ALICE).lastActionRef);
    }

    @Test void b4GroupOnlyHidesTheTitleAndLeavesTheSavedRowActive() {
        f.select(ALICE, 0, 1, "101");
        f.db.update("UPDATE problem SET is_group=1 WHERE id=101");
        assertHidden(f.manager.resume(ALICE, null), "GROUP_ONLY");
        assertEquals(10, f.store.load(ALICE).state);
    }

    @Test void b5DeletedTargetIsMarkedStaleInAnIndependentTransaction() {
        f.select(ALICE, 0, 1, "101");
        f.db.update("DELETE FROM problem WHERE id=101");
        Map<String, Object> card = f.transaction.execute(status -> {
            Map<String, Object> result = f.manager.resume(ALICE, null);
            status.setRollbackOnly();
            return result;
        });
        assertHidden(card, "NOT_FOUND");
        assertEquals("STALE_TARGET", card.get("degraded"));
        assertEquals(20, f.store.load(ALICE).state);
        assertEquals(1L, f.store.load(ALICE).version);
        assertEquals("STALE_TARGET", f.manager.resume(ALICE, null).get("degraded"));
    }

    @Test void staleMarkerCannotMarkANewerTarget() {
        f.select(ALICE, 0, 1, "101");
        Snapshot old = f.store.load(ALICE);
        f.select(ALICE, 1, 1, "102");
        assertEquals(0, f.store.markStale(old));
        assertEquals("OK", nested(f.manager.resume(ALICE, null), "target", "available"));
    }

    @Test void blockedStaleMarkTimesOutAndStillReturnsTheMissingCard() throws Exception {
        f.select(ALICE, 0, 1, "101");
        f.db.update("DELETE FROM problem WHERE id=101");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Future<?> writer = worker.submit(() -> f.transaction.executeWithoutResult(status -> {
            f.db.update("UPDATE study_resume SET version=version+1 WHERE uid=11");
            locked.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }));
        try {
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            long start = System.nanoTime();
            assertHidden(f.manager.resume(ALICE, null), "NOT_FOUND");
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 4500);
        } finally {
            release.countDown();
            worker.shutdown();
            assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        }
        writer.get(5, TimeUnit.SECONDS);
        assertEquals(10, f.store.load(ALICE).state);
        assertEquals("STALE_TARGET", f.manager.resume(ALICE, null).get("degraded"));
        assertEquals(20, f.store.load(ALICE).state);
    }

    @Test void missingAssignmentReferenceDoesNotProveATaskWasDeleted() {
        f.todo(TODO, ALICE, 70);
        f.select(ALICE, 0, 2, TODO);
        f.db.update("DELETE FROM learning_task_event WHERE id=70");
        Map<String, Object> card = f.manager.resume(ALICE, null);
        assertHidden(card, "NOT_FOUND");
        assertEquals("STALE_TARGET", card.get("degraded"));
        assertEquals(10, f.store.load(ALICE).state);
    }

    @Test void b6AndPaper4LateCallbackAfterClearLeavesTheCardEmpty() {
        f.select(ALICE, 0, 1, "101");
        f.submit(10, 101, ALICE, -1, ACTION_TIME);
        f.manager.clear(ALICE, 1L);
        assertEquals(409, assertThrows(ObjectiveException.class,
                () -> f.action(ALICE, 1, "submit:10")).getStatus());
        Map<String, Object> card = f.manager.resume(ALICE, null);
        assertNull(card.get("target"));
        assertNull(card.get("lastAction"));
        assertNull(card.get("liveStatus"));
        assertEquals(Collections.emptyList(), card.get("claims"));
        assertEquals(30, f.store.load(ALICE).state);
    }

    @Test void b7TheRealJudgeSchemaHasABoundedScanForTheSecondQuery() {
        f.db.update("INSERT INTO judge(pid,display_pid,uid,submit_time,status,code) "
                        + "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<360) "
                        + "SELECT IF(i<=120,101,102),'fixture',IF(i<=240,?,?),NOW()-INTERVAL i SECOND,0,'test' FROM n",
                ALICE, BOB);
        List<Map<String, Object>> plan = f.db.queryForList("EXPLAIN " + StudyResumeTargets.PROBLEM_CARD, 101, ALICE, 101);
        Map<String, Object> judge = plan.stream().filter(row -> "j".equals(row.get("table"))).findFirst()
                .orElseThrow(() -> new AssertionError(plan));
        String extra = String.valueOf(judge.get("Extra"));
        int estimatedRows = ((Number) judge.get("rows")).intValue();
        System.out.printf("RESUME_EXPLAIN judge_key=%s rows=%d extra=%s%n", judge.get("key"), estimatedRows, extra);
        String actual = f.db.queryForObject("EXPLAIN ANALYZE " + StudyResumeTargets.LATEST_PROBLEM_SUBMISSION,
                String.class, ALICE, 101);
        System.out.println("RESUME_EXPLAIN_ANALYZE " + actual.replace('\n', ' '));
        assertNotNull(judge.get("key"), plan.toString());
        assertTrue(!extra.contains("Using filesort") || estimatedRows <= 240, plan.toString());
    }

    @Test void paper1MultiplePracticeAttemptsAreRestoredWithoutCreatingClaimGroups() {
        f.db.update("INSERT INTO problem(id,problem_id,title,author) VALUES(103,'T103','示例题三',?)", ALICE);
        f.submit(10, 101, ALICE, -1, ACTION_TIME);
        f.submit(11, 102, ALICE, -1, ACTION_TIME.plusMinutes(1));
        f.submit(12, 103, ALICE, -1, ACTION_TIME.plusMinutes(2));
        for (int i = 0; i < 3; i++) {
            Map<String, Object> card = f.manager.resume(ALICE, target(1, String.valueOf(101 + i)));
            assertEquals(10L + i, nested(card, "liveStatus", "submitId"));
            assertEquals(Collections.emptyList(), card.get("claims"));
        }
        assertEquals(0, f.db.queryForObject("SELECT COUNT(*) FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME LIKE 'learning_claim%'", Integer.class));
        assertNull(f.manager.resume(ALICE, null).get("target"));
    }

    @Test void paper2RejudgeReadsTheCurrentVerdictWithoutRewritingTheSavedAction() {
        f.select(ALICE, 0, 1, "101");
        f.submit(10, 101, ALICE, -1, ACTION_TIME);
        f.action(ALICE, 1, "submit:10");
        assertEquals(-1, nested(f.manager.resume(ALICE, null), "liveStatus", "status"));
        f.db.update("UPDATE judge SET status=0,version=version+1 WHERE submit_id=10");
        Map<String, Object> card = f.manager.resume(ALICE, null);
        assertEquals(0, nested(card, "liveStatus", "status"));
        assertEquals(ACTION_TIME, nested(card, "lastAction", "eventAt"));
        assertEquals(Collections.emptyList(), card.get("claims"));
        assertEquals(2L, f.store.load(ALICE).version);
        assertEquals(0, f.db.queryForObject("SELECT COUNT(*) FROM learning_task_event", Integer.class));
    }

    @Test void paper3SixMonthsOldPracticeStillShowsItsVerifiedEventTime() {
        LocalDateTime oldTime = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).minusMonths(6).withNano(0);
        f.select(ALICE, 0, 1, "101");
        f.submit(10, 101, ALICE, -1, oldTime);
        f.action(ALICE, 1, "submit:10");
        Map<String, Object> card = f.manager.resume(ALICE, null);
        assertEquals(oldTime, nested(card, "lastAction", "eventAt"));
        assertEquals(10L, nested(card, "liveStatus", "submitId"));
        assertEquals(Collections.emptyList(), card.get("claims"));
    }

    @Test void paper5TheClaimSlotsStayEmptyForSavedAndExplicitGoals() {
        f.select(ALICE, 0, 1, "101");
        f.submit(10, 101, ALICE, 0, ACTION_TIME);
        f.action(ALICE, 1, "submit:10");
        Map<String, Object> saved = f.manager.resume(ALICE, null);
        Map<String, Object> explicit = f.manager.resume(ALICE, target(1, "102"));
        assertEquals(Collections.emptyList(), saved.get("claims"));
        assertEquals(Collections.emptyList(), explicit.get("claims"));
        assertNull(explicit.get("lastAction"));
        assertNull(explicit.get("liveStatus"));
        assertEquals(101L, f.store.load(ALICE).targetId);
    }

    @Test void accountTaskReadRespectsOwnershipAndDoesNotSyncProgressEvents() {
        f.todo(TODO, ALICE, 70);
        f.db.update("UPDATE learning_account_task SET kind='PROBLEM',problem_id=101,assigned_ms=0 WHERE id=?", TODO);
        f.select(ALICE, 0, 2, TODO);
        f.submit(10, 101, ALICE, 0, ACTION_TIME);
        Map<String, Object> card = f.manager.resume(ALICE, null);
        assertEquals(TODO, nested(card, "target", "id"));
        assertEquals(10L, nested(card, "liveStatus", "submitId"));
        assertHidden(f.manager.resume(BOB, target(2, TODO)), "NO_AUTH");
        assertEquals(1, f.db.queryForObject("SELECT COUNT(*) FROM learning_task_event", Integer.class));
        assertNull(f.db.queryForObject("SELECT observed_ac_ms FROM learning_account_task WHERE id=?", Long.class, TODO));
        f.db.update("UPDATE learning_account_task SET deleted_ms=100 WHERE id=?", TODO);
        assertHidden(f.manager.resume(ALICE, null), "NOT_FOUND");
        assertEquals(20, f.store.load(ALICE).state);
    }

    @Test void explicitPreviewDoesNotRequireAnExistingResumeRowAndContestModeRejectsIt() {
        assertEquals("OK", nested(f.manager.resume(ALICE, target(1, "101")), "target", "available"));
        assertEquals(0, f.db.queryForObject("SELECT COUNT(*) FROM study_resume", Integer.class));
        f.db.update("UPDATE ai_site_policy SET contest_mode=TRUE WHERE id=1");
        assertEquals(403, assertThrows(ObjectiveException.class,
                () -> f.manager.resume(ALICE, target(1, "101"))).getStatus());
    }

    private static TargetQuery target(int kind, String id) {
        TargetQuery query = new TargetQuery();
        query.targetKind = kind;
        query.targetId = id;
        return query;
    }

    private static Object nested(Map<String, Object> card, String object, String attribute) {
        return ((Map<?, ?>) card.get(object)).get(attribute);
    }

    private static void assertHidden(Map<String, Object> card, String visibility) {
        assertEquals(visibility, nested(card, "target", "available"));
        assertNull(nested(card, "target", "title"));
        assertNull(card.get("lastAction"));
        assertNull(card.get("liveStatus"));
    }
}
