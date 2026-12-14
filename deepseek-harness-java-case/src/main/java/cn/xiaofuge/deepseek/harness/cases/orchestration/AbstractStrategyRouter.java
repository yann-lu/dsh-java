package cn.xiaofuge.deepseek.harness.cases.orchestration;

/**
 * 节点基类：把「本节点做什么」和「下一个是谁」拆成两件事。
 *
 * <p>直接实现 {@link StrategyHandler} 也能跑，但每个节点都得自己在 {@code next()} 里
 * 记住下一个是谁，节点一多必然出现「A 指向 C，C 指向 A」这种接错线的 bug。
 * 这里把「下一个」固定成构造期传入的字段，节点只剩 {@link #doApply} 要写。</p>
 *
 * <p><b>为什么 {@code next()} 不能写成循环</b>：如果节点自己在内部 for/while 推进，
 * 它就得知道「什么时候算结束」「怎么把上下文传下去」——那等于把管线的职责搬进节点。
 * 真正的推进在 {@link CasePipeline}，节点只回答「下一个是谁」。</p>
 *
 * @param <I> 输入
 * @param <C> 上下文
 * @param <O> 输出
 * @author luyan
 */
public abstract class AbstractStrategyRouter<I, C, O> implements StrategyHandler<I, C, O> {

    private final StrategyHandler<I, C, O> nextHandler;

    protected AbstractStrategyRouter(StrategyHandler<I, C, O> nextHandler) {
        // null 当作“我是最后一个”：省得每个末端节点都写 StrategyHandler.end()
        this.nextHandler = nextHandler != null ? nextHandler : StrategyHandler.end();
    }

    @Override
    public O apply(I input, C context) throws Exception {
        return doApply(input, context);
    }

    @Override
    public StrategyHandler<I, C, O> next(C context) {
        return nextHandler;
    }

    /**
     * 本节点的动作。
     *
     * @return null = 交给下一个节点；非 null = 本轮结果
     */
    protected abstract O doApply(I input, C context) throws Exception;
}
