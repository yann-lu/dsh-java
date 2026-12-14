package cn.xiaofuge.deepseek.harness.cases.orchestration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Function;

/**
 * 管线：从一个根节点开始，沿 {@link StrategyHandler#next} 一路推进，直到某个节点给出结果。
 *
 * <p>它做的事只有四件，但每一件都值得单独说：</p>
 * <ol>
 *   <li><b>推进</b>：调 {@code apply}，返回 null 就拿 {@code next(context)} 继续。
 *       推进逻辑集中在这一处，节点之间互不调用——这是「链」和「递归」的分界线。</li>
 *   <li><b>打日志</b>：每个节点进出各打一行。第 05 站的验收就是 grep 这几行，
 *       所以日志是<b>接口</b>，不是调试残留。</li>
 *   <li><b>兜底</b>：节点抛出受检异常时收敛成一次 RuntimeException，
 *       由 Controller 统一转成错误响应。管线自己不吞异常——吞了就没有错误可查。</li>
 *   <li><b>清理</b>：上下文若实现了 {@link AutoCloseable}，在 finally 里关掉。
 *       本轮的 sink、临时目录都挂在上下文上，靠这行保证一定被回收。</li>
 * </ol>
 *
 * <p><b>防死循环</b>：节点接错线（A→B→A）会让管线无限跑。这里用一条硬上限兜住——
 * 节点数再多也不会超过 {@value #MAX_STEPS}，超了就是接线错误，直接报错而不是挂死。</p>
 *
 * @param <I> 输入
 * @param <C> 上下文
 * @param <O> 输出
 * @author luyan
 */
public final class CasePipeline<I, C, O> {

    private static final Logger log = LoggerFactory.getLogger(CasePipeline.class);

    /** 一条管线的节点数远超这个值就说明接错线了。 */
    private static final int MAX_STEPS = 32;

    private final String name;
    private final StrategyHandler<I, C, O> root;
    private final Function<I, C> contextFactory;

    private CasePipeline(String name, StrategyHandler<I, C, O> root, Function<I, C> contextFactory) {
        this.name = name;
        this.root = root;
        this.contextFactory = contextFactory;
    }

    /** 建一条管线；上下文由请求推导而来（通常是 new 一个上下文对象）。 */
    public static <I, C, O> CasePipeline<I, C, O> of(String name,
                                                     StrategyHandler<I, C, O> root,
                                                     Function<I, C> contextFactory) {
        return new CasePipeline<>(name, root, contextFactory);
    }

    /**
     * 跑完整条管线。
     *
     * @return 第一个非 null 的节点结果；一路 null 到底则抛出——说明管线没有终点，
     *         那是接线错误，不该悄悄返回 null 让调用方去 NPE
     */
    public O execute(I input) {
        C context = contextFactory.apply(input);
        long startedAt = System.currentTimeMillis();
        try {
            StrategyHandler<I, C, O> handler = root;
            int steps = 0;
            while (handler != null && !handler.isEnd()) {
                steps++;
                if (steps > MAX_STEPS) {
                    throw new IllegalStateException(
                            "管线 " + name + " 超过 " + MAX_STEPS + " 步仍未产出结果，疑似节点接成了环");
                }
                log.info("[{}] {} 进入", name, handler.name());
                O result = handler.apply(input, context);
                log.info("[{}] {} 退出 result={}", name, handler.name(),
                        result == null ? "null(继续)" : "有结果(终止)");
                if (result != null) {
                    return result;
                }
                handler = handler.next(context);
            }
            // 走到 END：所有节点都返回 null，没有节点负责产出结果
            throw new IllegalStateException("管线 " + name + " 走到终点但没有节点产出结果");
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // 节点签名允许抛受检异常，但上层（Controller）只认 RuntimeException
            throw new IllegalStateException("管线 " + name + " 执行失败：" + e.getMessage(), e);
        } finally {
            closeQuietly(context);
            log.info("[{}] 完成 耗时={}ms", name, System.currentTimeMillis() - startedAt);
        }
    }

    private static void closeQuietly(Object context) {
        if (context instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("上下文关闭失败：{}", e.getMessage());
            }
        }
    }
}
