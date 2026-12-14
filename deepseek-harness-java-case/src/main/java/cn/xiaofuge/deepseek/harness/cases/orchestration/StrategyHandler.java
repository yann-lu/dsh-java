package cn.xiaofuge.deepseek.harness.cases.orchestration;

/**
 * 管线里的一个节点。
 *
 * <p>契约只有两条：</p>
 * <ul>
 *   <li>{@link #apply}：做本节点该做的事。<b>返回 null 表示「我不管输出，交给下一个」</b>；
 *       返回非 null 表示「本轮到此为止，这就是结果」。</li>
 *   <li>{@link #next}：告诉管线下一个是谁。终止节点返回 {@link #END}。</li>
 * </ul>
 *
 * <p>为什么用「返回 null 就继续」而不是一个 boolean：节点天然知道自己这步产不产出结果。
 * Resolve 只负责准备好 Agent，它没有「响应」可给；Collect 才有。用一个返回值同时表达
 * 「做完了吗」和「结果是什么」，比再加一个 {@code isTerminal()} 少一处撒谎的机会。</p>
 *
 * <p>参数三件套 {@code I / C / O}：输入（请求）、上下文（本轮共享状态）、输出（响应）。
 * 泛型在这里不是为了复用，而是为了让「Resolve 塞进去的东西 Collect 能拿到」这件事
 * 在编译期就被检查——上下文类型写错，编译不过，不用等运行期 ClassCastException。</p>
 *
 * @param <I> 输入，通常是请求 DTO
 * @param <C> 上下文，本轮共享的可变状态
 * @param <O> 输出，通常是响应 DTO
 * @author luyan
 */
@FunctionalInterface
public interface StrategyHandler<I, C, O> {

    /** 链的终点：什么都不做，也没有结果。 */
    StrategyHandler<Object, Object, Object> END_RAW = new StrategyHandler<>() {
        @Override
        public Object apply(Object input, Object context) {
            return null;
        }

        @Override
        public StrategyHandler<Object, Object, Object> next(Object context) {
            return this;
        }

        @Override
        public boolean isEnd() {
            return true;
        }

        @Override
        public String name() {
            return "END";
        }
    };

    /**
     * 终止节点。用泛型强制转换是为了让 {@code END_RAW} 一个实例适配所有类型组合，
     * 而不是给每个 I/C/O 都造一个空节点。
     */
    @SuppressWarnings("unchecked")
    static <I, C, O> StrategyHandler<I, C, O> end() {
        return (StrategyHandler<I, C, O>) END_RAW;
    }

    /**
     * 执行本节点。
     *
     * @return null = 继续下一个节点；非 null = 本轮结果，终止
     */
    O apply(I input, C context) throws Exception;

    /** 下一个节点；默认终止，所以叶子节点不用重写。 */
    default StrategyHandler<I, C, O> next(C context) {
        return end();
    }

    /**
     * 是否是终点。
     *
     * <p>管线必须靠这个标记认出终点，而不能只看「next 返回了谁」：
     * 终点的 next 按默认实现返回自己，管线若继续推进就会在同一对象上自旋，
     * 最后被步数上限当成「接成环」——错误信息会指向环，而真实原因是走到头了没人产出结果。
     * 两种接线错误长得一样，排查成本完全不同。</p>
     */
    default boolean isEnd() {
        return false;
    }

    /**
     * 节点名，只用于日志（管线打 {@code [Resolve] ...} 这种行）。
     *
     * <p>为什么放在接口上而不是让管线自己反射取类名：日志字符串会被验收脚本 grep，
     * 类名一改日志就失配；显式给个名字，重命名类时至少会被看见。</p>
     */
    default String name() {
        String simple = getClass().getSimpleName();
        return simple.endsWith("Node") ? simple.substring(0, simple.length() - 4) : simple;
    }
}
