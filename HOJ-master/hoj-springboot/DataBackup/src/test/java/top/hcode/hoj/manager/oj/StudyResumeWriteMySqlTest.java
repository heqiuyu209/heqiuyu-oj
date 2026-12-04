package top.hcode.hoj.manager.oj;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import top.hcode.hoj.common.exception.ObjectiveException;
import top.hcode.hoj.manager.oj.StudyResumeStore.Snapshot;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static top.hcode.hoj.manager.oj.StudyResumeMySqlFixture.*;

@EnabledIfEnvironmentVariable(named = "HOJ_RESUME_TEST_DB_PREFIX", matches = ".+")
class StudyResumeWriteMySqlTest {
    private StudyResumeMySqlFixture f;

    @BeforeEach void setup() throws Exception {
        f = new StudyResumeMySqlFixture();
    }

    @AfterEach void teardown() {
        if (f != null) {
            f.close();
        }
    }

    @Test void a1OlderSequenceAffectsZeroRowsAndDoesNotChangeEventTimes() {
        f.select(ALICE, 0, 1, "101");
        f.submit(30, 101, ALICE, -1, ACTION_TIME);
        f.action(ALICE, 1, "submit:30");
        Snapshot latest = f.store.load(ALICE);
        assertEquals(0, f.store.record(latest, 1, 29, "submit:29", ACTION_TIME.minusMinutes(1)));
        Snapshot actual = f.store.load(ALICE);
        assertEquals("submit:30", actual.lastActionRef);
        assertEquals(30L, actual.lastActionSeq);
        assertEquals(latest.version, actual.version);
        assertEquals(ACTION_TIME, actual.eventAt);
        assertTrue(f.db.queryForObject("SELECT recorded_at>event_at FROM study_resume WHERE uid=11", Boolean.class));
    }

    @Test void a2OldEpochAffectsZeroRowsAfterTargetSwitch() {
        f.select(ALICE, 0, 1, "101");
        Snapshot previous = f.store.load(ALICE);
        f.select(ALICE, 1, 1, "102");
        Snapshot fresh = f.store.load(ALICE);
        assertEquals(0, f.store.record(fresh, previous.epoch, 45, "submit:45", ACTION_TIME));
        assertNull(f.store.load(ALICE).lastActionRef);
        assertEquals(409, assertThrows(ObjectiveException.class,
                () -> f.action(ALICE, previous.epoch, "submit:45")).getStatus());
    }

    @Test void a3DifferentSequencesWritingFromTheSameVersionHaveOneWinner() throws Exception {
        f.select(ALICE, 0, 1, "101");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier ready = new CyclicBarrier(2);
        try {
            Future<Integer> first = pool.submit(concurrent(ready, 45));
            Future<Integer> second = pool.submit(concurrent(ready, 46));
            List<Integer> result = Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            Collections.sort(result);
            assertEquals(Arrays.asList(0, 1), result);
            assertEquals(2L, f.store.load(ALICE).version);
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private Callable<Integer> concurrent(CyclicBarrier ready, long seq) {
        return () -> f.transaction.execute(status -> {
            Snapshot current = f.store.load(ALICE);
            try {
                ready.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return f.store.record(current, current.epoch, seq, "submit:" + seq, ACTION_TIME);
        });
    }

    @Test void a4SwitchChangesTheTargetAndResetsTheSequence() {
        f.select(ALICE, 0, 1, "101");
        f.submit(30, 101, ALICE, -1, ACTION_TIME);
        f.action(ALICE, 1, "submit:30");
        f.select(ALICE, 1, 1, "102");
        Snapshot current = f.store.load(ALICE);
        assertEquals(102L, current.targetId);
        assertEquals(2L, current.epoch);
        assertEquals(0L, current.lastActionSeq);
        assertNull(current.lastActionRef);
    }

    @Test void a5ClearingKeepsTheRowAndRejectsThePreviousEpoch() {
        f.select(ALICE, 0, 1, "101");
        Snapshot previous = f.store.load(ALICE);
        f.manager.clear(ALICE, previous.epoch);
        Snapshot cleared = f.store.load(ALICE);
        assertEquals(30, cleared.state);
        assertEquals(previous.epoch + 1, cleared.epoch);
        assertEquals(previous.targetId, cleared.targetId);
        assertEquals(0, f.store.record(previous, previous.epoch, 10, "submit:10", ACTION_TIME));
        assertEquals(1, f.db.queryForObject("SELECT COUNT(*) FROM study_resume", Integer.class));
    }

    @Test void stringAccountsAndTasksResolveToOwnedKeys() {
        f.todo(TODO, ALICE, 70);
        f.select(ALICE, 0, 2, TODO);
        f.action(ALICE, 1, "task-event:70");
        assertEquals(70L, f.store.load(ALICE).targetId);
        assertEquals("task-event:70", f.store.load(ALICE).lastActionRef);
        assertEquals(403, assertThrows(ObjectiveException.class, () -> f.select(BOB, 0, 2, TODO)).getStatus());
        f.submit(90, 101, BOB, -1, ACTION_TIME);
        f.select(ALICE, 1, 1, "101");
        assertEquals(404, assertThrows(ObjectiveException.class,
                () -> f.action(ALICE, 2, "submit:90")).getStatus());
        assertEquals(1, f.db.queryForObject("SELECT COUNT(*) FROM study_resume", Integer.class));
    }

    @Test void ambiguousAccountAndReassignedOwnerDoNotOpenAnOldRecord() {
        f.select(ALICE, 0, 1, "101");
        f.db.update("INSERT INTO user_record(id,uid) VALUES(11,?)", BOB);
        assertNull(f.store.load(ALICE));
        assertNull(f.store.load(BOB));
        assertEquals(409, assertThrows(ObjectiveException.class, () -> f.select(BOB, 0, 1, "102")).getStatus());
        f.db.update("DELETE FROM user_record WHERE id=11");
        f.db.update("DELETE FROM user_record WHERE uid=?", BOB);
        f.db.update("UPDATE study_resume SET recorded_at='2025-01-01' WHERE uid=11");
        f.db.update("INSERT INTO user_record(id,uid,gmt_create) VALUES(11,?,'2025-02-01')", BOB);
        assertEquals(0, f.store.load(BOB).epoch);
        assertEquals(409, assertThrows(ObjectiveException.class, () -> f.select(BOB, 0, 1, "102")).getStatus());
        assertEquals(101, f.db.queryForObject("SELECT target_id FROM study_resume WHERE uid=11", Integer.class));
    }
}
