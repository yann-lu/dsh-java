package cn.xiaofuge.deepseek.harness.trigger.service.stream;

import java.util.function.Consumer;

/**
 * 流式增量合批缓冲：把 LLM 逐 token 到达的小增量攒成稍大的分片再推送。
 *
 * <p>为什么需要：逐 token 推 SSE 会让前端每来一个字节就重渲染整条消息，
 * 长回答时表现为明显闪烁。按时间窗（{@link #FLUSH_INTERVAL_MS}）合批后，
 * 网络写与渲染频率降下来，人眼几乎感知不到延迟。</p>
 *
 * <p>触发时机：{@link #accept} 时距上次发送已超过时间窗，或收尾前显式
 * {@link #flush()}。没有后台线程——纯被动缓冲，flush 的责任在调用方。</p>
 *
 * <p>顺序保证：整个类用一把锁，发送也在锁内执行，因此多线程并发 accept 时
 * 分片顺序与接收顺序一致，不会出现后到的增量先发出去。</p>
 */
final class DeltaBatch {

    /** 合批时间窗：60ms 大约对应前端 16 帧/秒的渲染节奏。 */
    private static final long FLUSH_INTERVAL_MS = 60L;

    private final Consumer<String> sender;
    private final StringBuilder buffer = new StringBuilder();
    private long lastFlushAt = System.currentTimeMillis();

    DeltaBatch(Consumer<String> sender) {
        this.sender = sender;
    }

    /** 收下一个增量；空增量忽略，超过时间窗就立刻发送。 */
    synchronized void accept(String delta) {
        if (delta == null || delta.isEmpty()) {
            return;
        }
        buffer.append(delta);
        if (System.currentTimeMillis() - lastFlushAt >= FLUSH_INTERVAL_MS) {
            flush();
        }
    }

    /** 把缓冲区里剩余内容立即发送；缓冲区为空时什么也不做。 */
    synchronized void flush() {
        if (buffer.isEmpty()) {
            return;
        }
        String content = buffer.toString();
        buffer.setLength(0);
        lastFlushAt = System.currentTimeMillis();
        sender.accept(content);
    }
}
