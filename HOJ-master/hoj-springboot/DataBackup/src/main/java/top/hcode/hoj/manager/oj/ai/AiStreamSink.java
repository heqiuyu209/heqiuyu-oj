package top.hcode.hoj.manager.oj.ai;

public interface AiStreamSink {
    AiStreamSink NOOP = new AiStreamSink() {
        @Override
        public void onStatus(String text) {
        }

        @Override
        public void onDelta(String content) {
        }
    };

    void onStatus(String text);

    void onDelta(String content);

    static AiStreamSink noop() {
        return NOOP;
    }

    static AiStreamSink safe(AiStreamSink sink) {
        return sink == null ? NOOP : sink;
    }
}
