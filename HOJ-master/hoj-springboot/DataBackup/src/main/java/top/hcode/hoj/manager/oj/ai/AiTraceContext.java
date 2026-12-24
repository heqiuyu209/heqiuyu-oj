package top.hcode.hoj.manager.oj.ai;

import java.util.Map;
import java.util.UUID;

/**
 * Request-scoped observability context carrying only metadata (never prompts, code, or credentials).
 * Always opened with try-with-resources to guarantee ThreadLocal cleanup across pooled HTTP threads.
 */
public final class AiTraceContext {
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();

    public static final class State {
        public final String traceId;
        public String uid;
        public String scene;
        public String keySource;
        public long ragMs;

        State(String traceId, String scene, String uid, String keySource) {
            this.traceId = traceId;
            this.scene = scene;
            this.uid = uid;
            this.keySource = keySource;
            this.ragMs = 0L;
        }
    }

    public static final class Scope implements AutoCloseable {
        private final State previous;

        Scope(State previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    private AiTraceContext() {
    }

    public static Scope open(String scene, String uid) {
        State previous = CURRENT.get();
        String traceId = previous != null && previous.traceId != null ? previous.traceId : newTraceId();
        String resolvedScene = scene != null && !scene.trim().isEmpty()
                ? scene.trim()
                : (previous != null ? previous.scene : "CHAT");
        String resolvedUid = uid != null ? uid : (previous != null ? previous.uid : null);
        String resolvedKeySource = previous != null ? previous.keySource : "NONE";
        CURRENT.set(new State(traceId, resolvedScene, resolvedUid, resolvedKeySource));
        return new Scope(previous);
    }

    public static State current() {
        return CURRENT.get();
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String currentTraceId() {
        State state = CURRENT.get();
        return state != null && state.traceId != null ? state.traceId : newTraceId();
    }

    public static String currentScene(String fallback) {
        State state = CURRENT.get();
        if (state != null && state.scene != null && !state.scene.isEmpty()) {
            return state.scene;
        }
        return fallback;
    }

    public static String currentUid() {
        State state = CURRENT.get();
        return state != null ? state.uid : null;
    }

    public static String currentKeySource(String fallback) {
        State state = CURRENT.get();
        if (state != null && state.keySource != null && !state.keySource.isEmpty()) {
            return state.keySource;
        }
        return fallback;
    }

    public static void setUid(String uid) {
        State state = CURRENT.get();
        if (state != null && uid != null) {
            state.uid = uid;
        }
    }

    public static void setScene(String scene) {
        State state = CURRENT.get();
        if (state != null && scene != null && !scene.trim().isEmpty()) {
            state.scene = scene.trim();
        }
    }

    public static void setKeySource(String keySource) {
        State state = CURRENT.get();
        if (state != null && keySource != null && !keySource.trim().isEmpty()) {
            state.keySource = keySource.trim();
        }
    }

    public static void setKeySourceFromSetting(Map<String, Object> row) {
        if (row == null) {
            return;
        }
        setKeySource("SHARED".equals(row.get("source")) ? "SHARED" : "USER");
    }

    public static void addRagMs(long elapsedMs) {
        State state = CURRENT.get();
        if (state != null && elapsedMs > 0L) {
            state.ragMs += elapsedMs;
        }
    }

    public static int consumeRagMs() {
        State state = CURRENT.get();
        if (state == null || state.ragMs <= 0L) {
            return 0;
        }
        long val = state.ragMs;
        state.ragMs = 0L;
        return val > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) val;
    }
}
