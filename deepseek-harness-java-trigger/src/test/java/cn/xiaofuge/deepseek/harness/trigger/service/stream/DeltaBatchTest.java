package cn.xiaofuge.deepseek.harness.trigger.service.stream;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DeltaBatch} 单元测试：合批、冲刷、时间窗与空增量边界。
 */
class DeltaBatchTest {

    @Test
    void flush_mergesBufferedDeltasInOrder() {
        List<String> sent = new ArrayList<>();
        DeltaBatch batch = new DeltaBatch(sent::add);

        batch.accept("你");
        batch.accept("好");
        batch.accept("呀");
        assertTrue(sent.isEmpty(), "时间窗内不应逐条发送");

        batch.flush();

        assertEquals(List.of("你好呀"), sent, "冲刷应把缓冲区合成一个分片");
    }

    @Test
    void flush_emptyBuffer_sendsNothing() {
        List<String> sent = new ArrayList<>();
        DeltaBatch batch = new DeltaBatch(sent::add);

        batch.accept(null);
        batch.accept("");
        batch.flush();

        assertTrue(sent.isEmpty(), "空增量与空缓冲都不应产生网络帧");
    }

    @Test
    void acceptAfterWindow_flushesImmediately() throws InterruptedException {
        List<String> sent = new ArrayList<>();
        DeltaBatch batch = new DeltaBatch(sent::add);

        batch.accept("a");
        Thread.sleep(80L);
        batch.accept("b");

        assertEquals(List.of("ab"), sent, "超过 60ms 窗口后应在 accept 内立即冲刷");
        batch.flush();
        assertEquals(1, sent.size(), "已冲刷的缓冲不应重复发送");
    }

    @Test
    void flush_resetsBufferForNextBatch() {
        List<String> sent = new ArrayList<>();
        DeltaBatch batch = new DeltaBatch(sent::add);

        batch.accept("第一片");
        batch.flush();
        batch.accept("第二片");
        batch.flush();

        assertEquals(List.of("第一片", "第二片"), sent);
    }
}
