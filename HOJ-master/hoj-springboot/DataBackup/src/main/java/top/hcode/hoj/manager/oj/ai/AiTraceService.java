package top.hcode.hoj.manager.oj.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded async writer and read-only analytics service for ai_trace_log.
 * Never stores prompts, source code, API keys, or Authorization headers.
 * Failures are swallowed so observability never blocks or breaks user requests.
 */
@Component
public class AiTraceService {
    private static final Logger LOG = LoggerFactory.getLogger(AiTraceService.class);
    private static final int QUEUE_CAPACITY = 2048;
    private static final int BATCH_SIZE = 64;
    private static final int PURGE_BATCH_SIZE = 5000;
    private static final int MAX_PURGE_BATCHES = 20;
    private static final long DAY_MS = 86_400_000L;

    private static final String INSERT_SQL =
            "INSERT INTO ai_trace_log("
                    + "trace_id,uid,scene,model_provider,model_name,key_source,"
                    + "prompt_tokens,completion_tokens,cached_input_tokens,"
                    + "latency_ms,ttft_ms,rag_ms,guard_decision,rule_code,status,error_code"
                    + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    @Autowired private JdbcTemplate jdbc;
    @Value("${hoj.ai.trace.retention-days:60}") private int retentionDays = 60;

    private final BlockingQueue<TraceRecord> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicLong droppedCount = new AtomicLong();
    private final AtomicLong lastDropWarnMs = new AtomicLong();
    private volatile boolean running;
    private Thread writerThread;
    private ScheduledExecutorService retentionScheduler;

    public static final class TraceRecord {
        public final String traceId;
        public final String uid;
        public final String scene;
        public final String modelProvider;
        public final String modelName;
        public final String keySource;
        public final int promptTokens;
        public final int completionTokens;
        public final int cachedInputTokens;
        public final int latencyMs;
        public final Integer ttftMs;
        public final int ragMs;
        public final String guardDecision;
        public final String ruleCode;
        public final String status;
        public final String errorCode;

        public TraceRecord(String traceId, String uid, String scene, String modelProvider, String modelName,
                           String keySource, int promptTokens, int completionTokens, int cachedInputTokens,
                           int latencyMs, Integer ttftMs, int ragMs, String guardDecision, String ruleCode,
                           String status, String errorCode) {
            this.traceId = clip(nonEmpty(traceId, AiTraceContext.newTraceId()), 64);
            this.uid = clip(uid, 64);
            this.scene = clip(nonEmpty(scene, "CHAT"), 32);
            this.modelProvider = clip(modelProvider, 64);
            this.modelName = clip(modelName, 128);
            this.keySource = clip(nonEmpty(keySource, "NONE"), 16);
            this.promptTokens = Math.max(0, promptTokens);
            this.completionTokens = Math.max(0, completionTokens);
            this.cachedInputTokens = Math.max(0, cachedInputTokens);
            this.latencyMs = Math.max(0, latencyMs);
            this.ttftMs = ttftMs == null ? null : Math.max(0, ttftMs);
            this.ragMs = Math.max(0, ragMs);
            this.guardDecision = clip(nonEmpty(guardDecision, "ALLOW"), 32);
            this.ruleCode = clip(ruleCode, 64);
            this.status = clip(nonEmpty(status, "OK"), 16);
            this.errorCode = clip(errorCode, 64);
        }
    }

    @PostConstruct
    public void start() {
        if (running) {
            return;
        }
        running = true;
        writerThread = new Thread(this::runWriterLoop, "ai-trace-writer");
        writerThread.setDaemon(true);
        writerThread.start();
        retentionScheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "ai-trace-retention");
            thread.setDaemon(true);
            return thread;
        });
        retentionScheduler.scheduleAtFixedRate(this::purgeExpired, 1L, 24L, TimeUnit.HOURS);
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (writerThread != null) {
            writerThread.interrupt();
        }
        if (retentionScheduler != null) {
            retentionScheduler.shutdownNow();
        }
        try {
            flushNow();
        } catch (Throwable ignored) {
        }
    }

    protected long now() {
        return System.currentTimeMillis();
    }

    public void record(TraceRecord record) {
        if (record == null) {
            return;
        }
        try {
            if (!queue.offer(record)) {
                long dropped = droppedCount.incrementAndGet();
                long current = now();
                long last = lastDropWarnMs.get();
                if (current - last > 30_000L && lastDropWarnMs.compareAndSet(last, current)) {
                    LOG.warn("ai_trace_log queue full, dropped={}", dropped);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public void recordGuard(String uid, String scene, String guardDecision, String ruleCode, String errorCode) {
        try {
            String resolvedUid = uid != null ? uid : AiTraceContext.currentUid();
            String resolvedScene = scene != null ? scene : AiTraceContext.currentScene("CHAT");
            record(new TraceRecord(
                    AiTraceContext.currentTraceId(),
                    resolvedUid,
                    resolvedScene,
                    null,
                    null,
                    "NONE",
                    0,
                    0,
                    0,
                    0,
                    null,
                    AiTraceContext.consumeRagMs(),
                    guardDecision,
                    ruleCode,
                    "BLOCKED",
                    errorCode
            ));
        } catch (Throwable ignored) {
        }
    }

    public void recordNonLlmOk(String uid, String scene, int latencyMs, int ragMs) {
        recordNonLlmOk(uid, scene, latencyMs, ragMs, null);
    }

    public void recordNonLlmOk(String uid, String scene, int latencyMs, int ragMs, String ruleCode) {
        try {
            record(new TraceRecord(
                    AiTraceContext.currentTraceId(),
                    uid != null ? uid : AiTraceContext.currentUid(),
                    scene != null ? scene : AiTraceContext.currentScene("CHAT"),
                    null,
                    null,
                    "NONE",
                    0,
                    0,
                    0,
                    latencyMs,
                    null,
                    ragMs,
                    "ALLOW",
                    ruleCode,
                    "OK",
                    null
            ));
        } catch (Throwable ignored) {
        }
    }

    public long getDroppedCount() {
        return droppedCount.get();
    }

    private void runWriterLoop() {
        List<TraceRecord> batch = new ArrayList<>(BATCH_SIZE);
        while (running || !queue.isEmpty()) {
            try {
                TraceRecord first = queue.poll(500L, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, BATCH_SIZE - 1);
                flushBatch(batch);
                batch.clear();
            } catch (InterruptedException ignored) {
                if (!running) {
                    break;
                }
            } catch (Throwable error) {
                batch.clear();
                LOG.warn("ai-trace-writer loop error ({})", error.getClass().getSimpleName());
            }
        }
    }

    void flushNow() {
        List<TraceRecord> batch = new ArrayList<>(BATCH_SIZE);
        while (!queue.isEmpty()) {
            queue.drainTo(batch, BATCH_SIZE);
            if (!batch.isEmpty()) {
                flushBatch(batch);
                batch.clear();
            }
        }
    }

    void flushBatch(List<TraceRecord> batch) {
        if (batch == null || batch.isEmpty() || jdbc == null) {
            return;
        }
        try {
            List<Object[]> args = new ArrayList<>(batch.size());
            for (TraceRecord r : batch) {
                args.add(new Object[] {
                        r.traceId, r.uid, r.scene, r.modelProvider, r.modelName, r.keySource,
                        r.promptTokens, r.completionTokens, r.cachedInputTokens,
                        r.latencyMs, r.ttftMs, r.ragMs, r.guardDecision, r.ruleCode, r.status, r.errorCode
                });
            }
            jdbc.batchUpdate(INSERT_SQL, args);
        } catch (Throwable error) {
            LOG.warn("Failed to persist {} ai_trace_log rows ({})", batch.size(), error.getClass().getSimpleName());
        }
    }

    int purgeExpired() {
        if (jdbc == null) {
            return 0;
        }
        int days = Math.max(1, Math.min(365, retentionDays));
        Timestamp cutoff = new Timestamp(now() - days * DAY_MS);
        int deletedTotal = 0;
        try {
            String sql = "DELETE FROM ai_trace_log WHERE id IN ("
                    + "SELECT id FROM (SELECT id FROM ai_trace_log WHERE gmt_create < ? ORDER BY id LIMIT "
                    + PURGE_BATCH_SIZE + ") t)";
            for (int i = 0; i < MAX_PURGE_BATCHES; i++) {
                int removed = jdbc.update(sql, cutoff);
                deletedTotal += removed;
                if (removed < PURGE_BATCH_SIZE) {
                    break;
                }
            }
        } catch (Throwable error) {
            LOG.warn("ai_trace_log retention purge failed ({})", error.getClass().getSimpleName());
        }
        return deletedTotal;
    }

    public Map<String, Object> summary(int days) {
        int windowDays = days <= 0 ? 7 : Math.min(90, days);
        Timestamp since = new Timestamp(now() - windowDays * DAY_MS);

        List<Map<String, Object>> sceneRows = jdbc.queryForList(
                "SELECT scene, COUNT(*) AS total_calls, "
                        + "SUM(CASE WHEN status = 'OK' THEN 1 ELSE 0 END) AS ok_calls, "
                        + "SUM(CASE WHEN status = 'ERROR' THEN 1 ELSE 0 END) AS error_calls, "
                        + "SUM(CASE WHEN status = 'BLOCKED' THEN 1 ELSE 0 END) AS blocked_calls, "
                        + "COALESCE(SUM(prompt_tokens), 0) AS prompt_tokens, "
                        + "COALESCE(SUM(completion_tokens), 0) AS completion_tokens, "
                        + "COALESCE(SUM(cached_input_tokens), 0) AS cached_input_tokens, "
                        + "COALESCE(AVG(latency_ms), 0) AS avg_latency_ms, "
                        + "COALESCE(AVG(CASE WHEN rag_ms > 0 THEN rag_ms ELSE NULL END), 0) AS avg_rag_ms, "
                        + "AVG(ttft_ms) AS avg_ttft_ms "
                        + "FROM ai_trace_log WHERE gmt_create >= ? GROUP BY scene ORDER BY total_calls DESC",
                since);

        LatencyStats latencyStats = loadLatencyStats(since);
        Map<String, Map<String, Integer>> percentiles = latencyStats.byScene;

        long totalCalls = 0L;
        long totalOk = 0L;
        long totalErrors = 0L;
        long totalBlocked = 0L;
        long totalPromptTokens = 0L;
        long totalCompletionTokens = 0L;
        long totalCachedTokens = 0L;
        double weightedRagSum = 0.0;
        long ragWeight = 0L;

        List<Map<String, Object>> scenes = new ArrayList<>();
        for (Map<String, Object> row : sceneRows) {
            String scene = String.valueOf(row.get("scene"));
            long calls = asLong(row.get("total_calls"));
            long ok = asLong(row.get("ok_calls"));
            long errors = asLong(row.get("error_calls"));
            long blocked = asLong(row.get("blocked_calls"));
            long pTok = asLong(row.get("prompt_tokens"));
            long cTok = asLong(row.get("completion_tokens"));
            long cachedTok = asLong(row.get("cached_input_tokens"));
            double avgRag = asDouble(row.get("avg_rag_ms"));

            totalCalls += calls;
            totalOk += ok;
            totalErrors += errors;
            totalBlocked += blocked;
            totalPromptTokens += pTok;
            totalCompletionTokens += cTok;
            totalCachedTokens += cachedTok;
            if (avgRag > 0 && calls > 0) {
                weightedRagSum += avgRag * calls;
                ragWeight += calls;
            }

            Map<String, Integer> pct = percentiles.getOrDefault(scene, Collections.emptyMap());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("scene", scene);
            item.put("totalCalls", calls);
            item.put("okCalls", ok);
            item.put("errorCalls", errors);
            item.put("blockedCalls", blocked);
            item.put("failureRate", calls > 0 ? round4((double) errors / calls) : 0.0);
            item.put("promptTokens", pTok);
            item.put("completionTokens", cTok);
            item.put("cachedInputTokens", cachedTok);
            item.put("avgLatencyMs", Math.round(asDouble(row.get("avg_latency_ms"))));
            item.put("p50Ms", pct.getOrDefault("p50", 0));
            item.put("p95Ms", pct.getOrDefault("p95", 0));
            item.put("avgRagMs", Math.round(avgRag));
            item.put("avgTtftMs", row.get("avg_ttft_ms") == null ? null : Math.round(asDouble(row.get("avg_ttft_ms"))));
            scenes.add(item);
        }

        List<Map<String, Object>> trendRows = jdbc.queryForList(
                "SELECT CAST(gmt_create AS DATE) AS day_str, scene, COUNT(*) AS calls, "
                        + "COALESCE(SUM(prompt_tokens + completion_tokens), 0) AS total_tokens "
                        + "FROM ai_trace_log WHERE gmt_create >= ? "
                        + "GROUP BY CAST(gmt_create AS DATE), scene ORDER BY day_str ASC, scene ASC",
                since);
        List<Map<String, Object>> dailyTrend = new ArrayList<>();
        for (Map<String, Object> row : trendRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("day", String.valueOf(row.get("day_str")));
            item.put("scene", String.valueOf(row.get("scene")));
            item.put("calls", asLong(row.get("calls")));
            item.put("totalTokens", asLong(row.get("total_tokens")));
            dailyTrend.add(item);
        }

        List<Map<String, Object>> guardRows = jdbc.queryForList(
                "SELECT guard_decision, COALESCE(rule_code, 'NONE') AS rule_code, COUNT(*) AS cnt "
                        + "FROM ai_trace_log WHERE gmt_create >= ? "
                        + "GROUP BY guard_decision, COALESCE(rule_code, 'NONE') ORDER BY cnt DESC",
                since);
        List<Map<String, Object>> guardDistribution = new ArrayList<>();
        for (Map<String, Object> row : guardRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("guardDecision", String.valueOf(row.get("guard_decision")));
            item.put("ruleCode", String.valueOf(row.get("rule_code")));
            item.put("count", asLong(row.get("cnt")));
            guardDistribution.add(item);
        }

        Map<String, Object> overallPct = latencyStats.overall;
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("calls", totalCalls);
        totals.put("okCalls", totalOk);
        totals.put("errorCalls", totalErrors);
        totals.put("blockedCalls", totalBlocked);
        totals.put("failureRate", totalCalls > 0 ? round4((double) totalErrors / totalCalls) : 0.0);
        totals.put("promptTokens", totalPromptTokens);
        totals.put("completionTokens", totalCompletionTokens);
        totals.put("cachedInputTokens", totalCachedTokens);
        totals.put("avgLatencyMs", overallPct.get("avgLatencyMs"));
        totals.put("p50Ms", overallPct.get("p50Ms"));
        totals.put("p95Ms", overallPct.get("p95Ms"));
        totals.put("avgRagMs", ragWeight > 0 ? Math.round(weightedRagSum / ragWeight) : 0L);
        totals.put("droppedTraces", droppedCount.get());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("days", windowDays);
        result.put("totals", totals);
        result.put("scenes", scenes);
        result.put("dailyTrend", dailyTrend);
        result.put("guardDistribution", guardDistribution);
        result.put("cbmCloud", loadCbmCloudStats(since));
        result.put("rag", ragZeroHitStats(since));
        return result;
    }

    public Map<String, Object> ragZeroHitStats(Timestamp since) {
        long totalSearches = 0L;
        long taggedSearches = 0L;
        long zeroHitSearches = 0L;
        long avgRagMs = 0L;
        try {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT COUNT(*) AS total_searches, "
                            + "SUM(CASE WHEN rule_code IN ('RAG_HIT', 'RAG_ZERO_HIT') THEN 1 ELSE 0 END) AS tagged_searches, "
                            + "SUM(CASE WHEN rule_code = 'RAG_ZERO_HIT' THEN 1 ELSE 0 END) AS zero_hit_searches, "
                            + "COALESCE(AVG(CASE WHEN rag_ms > 0 THEN rag_ms ELSE NULL END), 0) AS avg_rag_ms "
                            + "FROM ai_trace_log "
                            + "WHERE gmt_create >= ? AND scene = 'KNOWLEDGE' AND status = 'OK'",
                    since);
            totalSearches = asLong(row.get("total_searches"));
            taggedSearches = asLong(row.get("tagged_searches"));
            zeroHitSearches = asLong(row.get("zero_hit_searches"));
            avgRagMs = Math.round(asDouble(row.get("avg_rag_ms")));
        } catch (DataAccessException ignored) {
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalSearches", totalSearches);
        stats.put("taggedSearches", taggedSearches);
        stats.put("zeroHitSearches", zeroHitSearches);
        stats.put("zeroHitRate", taggedSearches > 0 ? round4((double) zeroHitSearches / taggedSearches) : 0.0);
        stats.put("avgRagMs", avgRagMs);
        return stats;
    }

    private static final class LatencyStats {
        final Map<String, Object> overall;
        final Map<String, Map<String, Integer>> byScene;

        LatencyStats(Map<String, Object> overall, Map<String, Map<String, Integer>> byScene) {
            this.overall = overall;
            this.byScene = byScene;
        }
    }

    public Map<String, Object> overallLatencyPercentiles(Timestamp since) {
        return loadLatencyStats(since).overall;
    }

    public Map<String, Object> translationStabilityStats(Timestamp since) {
        long firstPass = 0L;
        long retryRecovered = 0L;
        long failed = 0L;
        Map<String, Long> failureReasons = new LinkedHashMap<>();
        Map<String, long[]> modelCounts = new LinkedHashMap<>();
        Map<String, List<Integer>> modelLatencies = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT model_name, rule_code, error_code, status, latency_ms FROM ai_trace_log "
                            + "WHERE scene = 'TRANSLATION' AND gmt_create >= ? ORDER BY id DESC LIMIT 10000",
                    since);
            for (Map<String, Object> row : rows) {
                String model = nonEmpty(row.get("model_name") == null ? null : String.valueOf(row.get("model_name")), "unknown");
                String rule = row.get("rule_code") == null ? "" : String.valueOf(row.get("rule_code"));
                String error = row.get("error_code") == null ? "" : String.valueOf(row.get("error_code")).trim();
                String status = row.get("status") == null ? "" : String.valueOf(row.get("status"));
                int latency = row.get("latency_ms") instanceof Number ? Math.max(0, ((Number) row.get("latency_ms")).intValue()) : 0;

                long[] mc = modelCounts.computeIfAbsent(model, k -> new long[3]);
                if ("OK".equals(status) && "FIRST_PASS".equals(rule)) {
                    firstPass++;
                    mc[0]++;
                } else if ("OK".equals(status) && "RETRY_RECOVERED".equals(rule)) {
                    retryRecovered++;
                    mc[1]++;
                    if (!error.isEmpty()) {
                        failureReasons.put(error, failureReasons.getOrDefault(error, 0L) + 1L);
                    }
                } else {
                    failed++;
                    mc[2]++;
                    if (!error.isEmpty()) {
                        failureReasons.put(error, failureReasons.getOrDefault(error, 0L) + 1L);
                    }
                }
                modelLatencies.computeIfAbsent(model, k -> new ArrayList<>()).add(latency);
            }
        } catch (DataAccessException ignored) {
        }

        long total = firstPass + retryRecovered + failed;
        long firstFailed = retryRecovered + failed;
        List<Map<String, Object>> byModel = new ArrayList<>();
        for (Map.Entry<String, long[]> entry : modelCounts.entrySet()) {
            String model = entry.getKey();
            long[] mc = entry.getValue();
            long mTotal = mc[0] + mc[1] + mc[2];
            List<Integer> samples = modelLatencies.getOrDefault(model, Collections.emptyList());
            Collections.sort(samples);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("model", model);
            item.put("total", mTotal);
            item.put("firstPassCount", mc[0]);
            item.put("retryRecoveredCount", mc[1]);
            item.put("failedCount", mc[2]);
            item.put("firstPassRate", mTotal > 0 ? round4((double) mc[0] / mTotal) : 0.0);
            item.put("finalSuccessRate", mTotal > 0 ? round4((double) (mc[0] + mc[1]) / mTotal) : 0.0);
            item.put("p50Ms", pickPercentileInt(samples, 0.50));
            item.put("p95Ms", pickPercentileInt(samples, 0.95));
            byModel.add(item);
        }

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", total);
        stats.put("firstPassCount", firstPass);
        stats.put("retryRecoveredCount", retryRecovered);
        stats.put("failedCount", failed);
        stats.put("firstPassRate", total > 0 ? round4((double) firstPass / total) : 0.0);
        stats.put("retryRecoveryRate", firstFailed > 0 ? round4((double) retryRecovered / firstFailed) : 0.0);
        stats.put("finalSuccessRate", total > 0 ? round4((double) (firstPass + retryRecovered) / total) : 0.0);
        stats.put("failureReasons", failureReasons);
        stats.put("byModel", byModel);
        return stats;
    }

    private LatencyStats loadLatencyStats(Timestamp since) {
        List<Integer> allSamples = new ArrayList<>();
        Map<String, List<Integer>> bySceneSamples = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT scene, latency_ms FROM ai_trace_log "
                            + "WHERE gmt_create >= ? AND status = 'OK' ORDER BY id DESC LIMIT 10000",
                    since);
            for (Map<String, Object> row : rows) {
                Object val = row.get("latency_ms");
                if (val instanceof Number) {
                    int ms = Math.max(0, ((Number) val).intValue());
                    allSamples.add(ms);
                    String scene = String.valueOf(row.get("scene"));
                    bySceneSamples.computeIfAbsent(scene, k -> new ArrayList<>()).add(ms);
                }
            }
        } catch (DataAccessException ignored) {
        }
        Collections.sort(allSamples);
        long sum = 0L;
        for (int v : allSamples) {
            sum += v;
        }
        Map<String, Object> overall = new LinkedHashMap<>();
        overall.put("avgLatencyMs", allSamples.isEmpty() ? 0L : Math.round((double) sum / allSamples.size()));
        overall.put("p50Ms", pickPercentileInt(allSamples, 0.50));
        overall.put("p95Ms", pickPercentileInt(allSamples, 0.95));

        Map<String, Map<String, Integer>> byScene = new LinkedHashMap<>();
        for (Map.Entry<String, List<Integer>> entry : bySceneSamples.entrySet()) {
            List<Integer> list = entry.getValue();
            Collections.sort(list);
            Map<String, Integer> pct = new LinkedHashMap<>();
            pct.put("p50", pickPercentileInt(list, 0.50));
            pct.put("p95", pickPercentileInt(list, 0.95));
            byScene.put(entry.getKey(), pct);
        }
        return new LatencyStats(overall, byScene);
    }

    private static int pickPercentileInt(List<Integer> sorted, double p) {
        if (sorted == null || sorted.isEmpty()) {
            return 0;
        }
        int rank = (int) Math.ceil(sorted.size() * p);
        int idx = Math.max(0, Math.min(sorted.size() - 1, rank - 1));
        return sorted.get(idx);
    }

    private Map<String, Object> loadCbmCloudStats(Timestamp since) {
        long shown = 0L;
        long clicked = 0L;
        long dismissed = 0L;
        long muteToday = 0L;
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT event_type, COUNT(*) AS cnt FROM ai_proactive_hint_event "
                            + "WHERE gmt_create >= ? GROUP BY event_type",
                    since);
            for (Map<String, Object> row : rows) {
                String type = String.valueOf(row.get("event_type"));
                long cnt = asLong(row.get("cnt"));
                if ("SHOWN".equals(type)) shown = cnt;
                else if ("CLICKED".equals(type)) clicked = cnt;
                else if ("DISMISSED".equals(type)) dismissed = cnt;
                else if ("MUTE_TODAY".equals(type)) muteToday = cnt;
            }
        } catch (DataAccessException ignored) {
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("shown", shown);
        stats.put("clicked", clicked);
        stats.put("dismissed", dismissed);
        stats.put("muteToday", muteToday);
        stats.put("adoptionRate", shown > 0 ? round4((double) clicked / shown) : 0.0);
        stats.put("dismissRate", shown > 0 ? round4((double) dismissed / shown) : 0.0);
        return stats;
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String clip(String value, int maxLen) {
        if (value == null) return null;
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private static long asLong(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private static double asDouble(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : 0.0;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
