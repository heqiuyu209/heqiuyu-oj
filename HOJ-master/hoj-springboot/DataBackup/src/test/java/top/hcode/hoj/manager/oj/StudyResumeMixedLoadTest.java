package top.hcode.hoj.manager.oj;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.alibaba.druid.pool.GetConnectionTimeoutException;
import org.apache.shiro.authc.AuthenticationInfo;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.AuthorizingRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import top.hcode.hoj.controller.oj.LearningResumeController;
import top.hcode.hoj.shiro.AccountProfile;

import java.net.SocketTimeoutException;
import java.sql.SQLTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.Executors.newScheduledThreadPool;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static top.hcode.hoj.manager.oj.StudyResumeMySqlFixture.ALICE;

@EnabledIfEnvironmentVariable(named = "HOJ_RESUME_MIXED_LOAD_TEST", matches = "1")
class StudyResumeMixedLoadTest {
    private static final int STUDENTS = 400;
    private static final int SUBMISSIONS = 200;
    private static final int CONCURRENT_READERS = 64;
    private static final long REQUEST_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    @Test void classroomMixedLoad() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Level original = root.getLevel();
        root.setLevel(Level.WARN);
        try (StudyResumeMySqlFixture f = new StudyResumeMySqlFixture(true)) {
            seed(f);
            DefaultSecurityManager security = security();
            try {
                MockMvc http = http(f, security);
                List<Subject> students = new ArrayList<>();
                for (int i = 1; i <= STUDENTS; i++) {
                    students.add(subject(security, i));
                }
                for (Subject student : students) {
                    assertTrue(available(resume(http, security, student)), "Warm-up resume must succeed");
                }
                Wave baseline = wave(f, http, security, Collections.emptyList(), 0);
                Wave classroom = wave(f, http, security, students, 25);
                Wave sameInstant = wave(f, http, security, students, 0);
                report("baseline", baseline);
                report("classroom_40_per_second", classroom);
                report("simultaneous_400", sameInstant);
                System.out.printf(Locale.ROOT, "RESUME_LOAD submit_p95_delta_pct=%.2f%n",
                        (classroom.submitP95 / baseline.submitP95 - 1) * 100);
                assertEquals(STUDENTS, classroom.resumes.latencies.size(), "Classroom requests failed");
                assertTrue(p95(classroom.resumes.latencies) <= 150, "Classroom synthetic resume P95 exceeded 150 ms");
                assertEquals(STUDENTS, sameInstant.resumes.latencies.size(), "Burst requests failed");
                assertTrue(p95(sameInstant.resumes.latencies) <= 1000, "Burst synthetic resume P95 exceeded 1 s");
            } finally {
                security.destroy();
            }
        } finally {
            root.setLevel(original);
        }
    }

    private static void seed(StudyResumeMySqlFixture f) {
        f.db.update("INSERT INTO user_info(uuid,username,password,gmt_create) "
                + "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<?) "
                + "SELECT LPAD(HEX(i),32,'0'),CONCAT('synthetic_',i),'unused',NOW()-INTERVAL 1 YEAR FROM n", STUDENTS);
        f.db.update("INSERT INTO user_record(uid,gmt_create) "
                + "SELECT uuid,NOW()-INTERVAL 1 YEAR FROM user_info WHERE username LIKE 'synthetic_%'");
        f.db.update("INSERT INTO user_role(uid,role_id) SELECT uid,1 FROM user_record WHERE id>22");
        f.db.update("INSERT INTO study_resume(uid,target_kind,target_id,event_at,recorded_at,updated_at) "
                + "SELECT id,1,101,NOW(),NOW(),NOW() FROM user_record WHERE id>22");
        f.db.update("INSERT INTO judge(pid,display_pid,uid,submit_time,status,code) "
                + "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<12) "
                + "SELECT 101,'T101',u.uuid,NOW()-INTERVAL n.i MINUTE,-1,'synthetic' "
                + "FROM user_info u CROSS JOIN n WHERE u.username LIKE 'synthetic_%'");
    }

    private static DefaultSecurityManager security() {
        return new DefaultSecurityManager(new AuthorizingRealm() {
            @Override protected AuthenticationInfo doGetAuthenticationInfo(AuthenticationToken token) {
                return null;
            }

            @Override protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                SimpleAuthorizationInfo info = new SimpleAuthorizationInfo();
                info.addStringPermission("submit");
                return info;
            }
        });
    }

    private static MockMvc http(StudyResumeMySqlFixture f, DefaultSecurityManager security) {
        AuthorizationAttributeSourceAdvisor advisor = new AuthorizationAttributeSourceAdvisor();
        advisor.setSecurityManager(security);
        ProxyFactory proxy = new ProxyFactory(new LearningResumeController(f.manager));
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(advisor);
        return MockMvcBuilders.standaloneSetup(proxy.getProxy()).build();
    }

    private static Subject subject(DefaultSecurityManager security, int id) {
        AccountProfile account = new AccountProfile();
        account.setUid(String.format(Locale.ROOT, "%032X", id));
        return new Subject.Builder(security).principals(new SimplePrincipalCollection(account, "synthetic-resume"))
                .authenticated(true).buildSubject();
    }

    private static MockHttpServletResponse resume(MockMvc http, DefaultSecurityManager security, Subject student)
            throws Exception {
        ThreadContext.bind(security);
        ThreadContext.bind(student);
        try {
            return http.perform(post("/api/learning/resume")).andReturn().getResponse();
        } finally {
            ThreadContext.remove();
        }
    }

    private static boolean available(MockHttpServletResponse response) throws Exception {
        return response.getStatus() == 200 && response.getContentAsString().contains("\"available\":\"OK\"");
    }

    private static ReadResult read(MockMvc http, DefaultSecurityManager security, Subject student, long arrival) {
        long queued = Math.max(0, System.nanoTime() - arrival);
        try {
            MockHttpServletResponse response = resume(http, security, student);
            boolean success = available(response);
            return new ReadResult(System.nanoTime() - arrival, queued, response.getStatus(), success, false);
        } catch (Exception e) {
            return new ReadResult(System.nanoTime() - arrival, queued, 0, false, causedByTimeout(e));
        }
    }

    private static boolean causedByTimeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof GetConnectionTimeoutException || cause instanceof QueryTimeoutException
                    || cause instanceof SQLTimeoutException || cause instanceof SocketTimeoutException
                    || cause instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static Wave wave(StudyResumeMySqlFixture f, MockMvc http, DefaultSecurityManager security,
                             List<Subject> students, long arrivalIntervalMs) throws Exception {
        ScheduledExecutorService readers = newScheduledThreadPool(CONCURRENT_READERS);
        ScheduledExecutorService writers = newScheduledThreadPool(8);
        long waitsBefore = status(f, "Innodb_row_lock_waits");
        long waitMsBefore = status(f, "Innodb_row_lock_time");
        long poolWaitsBefore = f.pool.getNotEmptyWaitCount();
        long poolWaitNanosBefore = f.pool.getNotEmptyWaitNanos();
        long interval = TimeUnit.MILLISECONDS.toNanos(arrivalIntervalMs);
        long start = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        try {
            List<Future<ReadResult>> reads = new ArrayList<>();
            List<Future<Long>> inserts = new ArrayList<>();
            List<Future<Integer>> rejudges = new ArrayList<>();
            for (int i = 0; i < students.size(); i++) {
                Subject student = students.get(i);
                long at = start + i * interval;
                reads.add(readers.schedule(() -> read(http, security, student, at), delay(at), TimeUnit.NANOSECONDS));
            }
            for (int i = 0; i < SUBMISSIONS; i++) {
                long at = start + TimeUnit.MILLISECONDS.toNanos(i * 50);
                inserts.add(writers.schedule(() -> {
                    f.db.update("INSERT INTO judge(pid,display_pid,uid,submit_time,status,code) "
                            + "VALUES(101,'T101',?,NOW(),5,'synthetic')", ALICE);
                    return System.nanoTime() - at;
                }, delay(at), TimeUnit.NANOSECONDS));
            }
            for (int batch = 0; batch < 4; batch++) {
                int min = 1 + batch * 40;
                long at = start + TimeUnit.SECONDS.toNanos(batch * 2L);
                rejudges.add(writers.schedule(() -> f.db.update("UPDATE judge SET version=version+1,status=0 "
                        + "WHERE submit_id>=? AND submit_id<?", min, min + 40), delay(at), TimeUnit.NANOSECONDS));
            }
            ReadStats resumes = collectReads(reads, start, interval);
            List<Long> submitTimes = new ArrayList<>();
            for (Future<Long> insert : inserts) {
                submitTimes.add(insert.get(30, TimeUnit.SECONDS));
            }
            for (Future<Integer> rejudge : rejudges) {
                assertEquals(40, rejudge.get(30, TimeUnit.SECONDS));
            }
            long poolWaits = f.pool.getNotEmptyWaitCount() - poolWaitsBefore;
            long poolWaitNanos = f.pool.getNotEmptyWaitNanos() - poolWaitNanosBefore;
            return new Wave(reads.size(), resumes, p95(submitTimes),
                    status(f, "Innodb_row_lock_waits") - waitsBefore, status(f, "Innodb_row_lock_time") - waitMsBefore,
                    poolWaits, poolWaitNanos);
        } finally {
            readers.shutdownNow();
            writers.shutdownNow();
            assertTrue(readers.awaitTermination(5, TimeUnit.SECONDS));
            assertTrue(writers.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static long delay(long timestamp) {
        return Math.max(0, timestamp - System.nanoTime());
    }

    private static ReadStats collectReads(List<Future<ReadResult>> requests, long start, long interval)
            throws InterruptedException {
        ReadStats stats = new ReadStats();
        for (int i = 0; i < requests.size(); i++) {
            long deadline = start + i * interval + REQUEST_TIMEOUT_NANOS;
            Future<ReadResult> request = requests.get(i);
            try {
                stats.add(request.get(delay(deadline), TimeUnit.NANOSECONDS));
            } catch (TimeoutException e) {
                stats.timeouts++;
                request.cancel(true);
            } catch (ExecutionException e) {
                if (causedByTimeout(e)) {
                    stats.timeouts++;
                } else {
                    stats.otherErrors++;
                }
            }
        }
        return stats;
    }

    private static double p95(List<Long> durations) {
        if (durations.isEmpty()) {
            return Double.NaN;
        }
        Collections.sort(durations);
        int index = (int) Math.ceil(durations.size() * 0.95) - 1;
        return durations.get(index) / 1_000_000.0;
    }

    private static long status(StudyResumeMySqlFixture f, String name) {
        String value = f.db.queryForObject("SHOW GLOBAL STATUS LIKE ?", (row, i) -> row.getString(2), name);
        return Long.parseLong(value);
    }

    private static void report(String name, Wave wave) {
        ReadStats resumes = wave.resumes;
        int succeeded = resumes.latencies.size();
        int failed = wave.reads - succeeded;
        double errorRate = wave.reads == 0 ? 0 : 100.0 * failed / wave.reads;
        System.out.printf(Locale.ROOT, "RESUME_LOAD %s attempts=%d succeeded=%d failed=%d error_rate_pct=%.2f "
                        + "http_5xx=%d timeouts=%d other_errors=%d resume_p95_ms=%.2f dispatch_queue_p95_ms=%.2f "
                        + "pool_waits=%d pool_wait_ms=%.2f submit_db_p95_ms=%.2f row_lock_waits=%d row_lock_ms=%d%n",
                name, wave.reads, succeeded, failed, errorRate, resumes.serverErrors, resumes.timeouts,
                resumes.otherErrors, p95(resumes.latencies), p95(resumes.queues), wave.poolWaits,
                wave.poolWaitNanos / 1_000_000.0, wave.submitP95, wave.lockWaits, wave.lockMs);
    }

    @lombok.RequiredArgsConstructor
    private static final class ReadResult {
        final long elapsed;
        final long queued;
        final int status;
        final boolean success;
        final boolean timedOut;
    }

    private static final class ReadStats {
        final List<Long> latencies = new ArrayList<>();
        final List<Long> queues = new ArrayList<>();
        int serverErrors;
        int timeouts;
        int otherErrors;

        void add(ReadResult result) {
            boolean serverError = result.status >= 500 && result.status < 600;
            if (serverError) {
                serverErrors++;
            }
            if (result.timedOut || result.elapsed > REQUEST_TIMEOUT_NANOS) {
                timeouts++;
            } else if (result.success) {
                latencies.add(result.elapsed);
                queues.add(result.queued);
            } else if (!serverError) {
                otherErrors++;
            }
        }
    }

    @lombok.RequiredArgsConstructor
    private static final class Wave {
        final int reads;
        final ReadStats resumes;
        final double submitP95;
        final long lockWaits;
        final long lockMs;
        final long poolWaits;
        final long poolWaitNanos;
    }
}
