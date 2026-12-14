package cn.xiaofuge.deepseek.harness.cases.orchestration;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CasePipeline} 单元测试：验证「节点返回 null 就继续」这条核心语义。
 *
 * <p>这里测的不是业务，而是那条链本身。管线是第 05 站所有流程的骨架，
 * 它一旦出错（比如节点返回 null 却没往下走），表现是「接口没反应」——
 * 没有任何异常，极难定位。所以值得单独锁住。</p>
 */
class CasePipelineTest {

    /** 记录执行顺序的节点：返回 null 表示继续，返回 String 表示终止。 */
    private static final class RecordingNode extends AbstractStrategyRouter<String, List<String>, String> {

        private final String name;
        private final String result;

        RecordingNode(String name, String result,
                      StrategyHandler<String, List<String>, String> next) {
            super(next);
            this.name = name;
            this.result = result;
        }

        @Override
        protected String doApply(String input, List<String> context) {
            context.add(name);
            return result;
        }

        @Override
        public String name() {
            return name;
        }
    }

    @Test
    void execute_advancesThroughNullNodes_untilOneReturnsResult() {
        List<String> trace = new ArrayList<>();
        // a(继续) → b(继续) → c(终点)
        StrategyHandler<String, List<String>, String> c = new RecordingNode("c", "结果C", null);
        StrategyHandler<String, List<String>, String> b = new RecordingNode("b", null, c);
        StrategyHandler<String, List<String>, String> a = new RecordingNode("a", null, b);

        CasePipeline<String, List<String>, String> pipeline =
                CasePipeline.of("test", a, input -> trace);

        assertEquals("结果C", pipeline.execute("in"));
        assertEquals(List.of("a", "b", "c"), trace, "三个节点都要按顺序执行到");
    }

    @Test
    void execute_stopsAtFirstResult_skippingRemainingNodes() {
        List<String> trace = new ArrayList<>();
        StrategyHandler<String, List<String>, String> c = new RecordingNode("c", "不该到这", null);
        StrategyHandler<String, List<String>, String> b = new RecordingNode("b", "结果B", c);
        StrategyHandler<String, List<String>, String> a = new RecordingNode("a", null, b);

        CasePipeline<String, List<String>, String> pipeline =
                CasePipeline.of("test", a, input -> trace);

        assertEquals("结果B", pipeline.execute("in"));
        assertEquals(List.of("a", "b"), trace, "b 给出结果后 c 不该被执行");
    }

    @Test
    void execute_contextIsClosedOnSuccess() {
        AtomicBoolean closed = new AtomicBoolean(false);
        AutoCloseable context = () -> closed.set(true);
        StrategyHandler<String, AutoCloseable, String> terminal =
                new AbstractStrategyRouter<String, AutoCloseable, String>(null) {
                    @Override
                    protected String doApply(String input, AutoCloseable ctx) {
                        return "ok";
                    }
                };

        CasePipeline.of("test", terminal, input -> context).execute("in");

        assertTrue(closed.get(), "上下文必须在 finally 里被关闭");
    }

    @Test
    void execute_contextIsClosedWhenNodeThrows() {
        AtomicBoolean closed = new AtomicBoolean(false);
        AutoCloseable context = () -> closed.set(true);
        StrategyHandler<String, AutoCloseable, String> boom =
                new AbstractStrategyRouter<>(null) {
                    @Override
                    protected String doApply(String input, AutoCloseable ctx) {
                        throw new IllegalStateException("节点炸了");
                    }
                };

        CasePipeline<String, AutoCloseable, String> pipeline =
                CasePipeline.of("test", boom, input -> context);

        assertThrows(IllegalStateException.class, () -> pipeline.execute("in"));
        assertTrue(closed.get(), "失败路径同样要关闭上下文");
    }

    @Test
    void execute_noNodeProducesResult_failsLoudly() {
        StrategyHandler<String, List<String>, String> a = new RecordingNode("a", null, null);

        CasePipeline<String, List<String>, String> pipeline =
                CasePipeline.of("test", a, input -> new ArrayList<>());

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> pipeline.execute("in"));
        assertTrue(error.getMessage().contains("没有节点产出结果"),
                "一路 null 到底属于接线错误，不能悄悄返回 null：" + error.getMessage());
    }

    @Test
    void execute_cyclicNodesAreCaughtByStepLimit() {
        List<String> trace = new ArrayList<>();
        // 手工造环：a 的 next 指向自己
        StrategyHandler<String, List<String>, String>[] holder = new StrategyHandler[1];
        StrategyHandler<String, List<String>, String> self =
                new AbstractStrategyRouter<String, List<String>, String>(null) {
                    @Override
                    protected String doApply(String input, List<String> context) {
                        context.add("self");
                        return null;
                    }

                    @Override
                    public StrategyHandler<String, List<String>, String> next(List<String> context) {
                        return holder[0];
                    }
                };
        holder[0] = self;

        CasePipeline<String, List<String>, String> pipeline =
                CasePipeline.of("test", self, input -> trace);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> pipeline.execute("in"));
        assertTrue(error.getMessage().contains("疑似节点接成了环"), error.getMessage());
        assertFalse(trace.isEmpty());
    }
}
