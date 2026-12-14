package cn.xiaofuge.deepseek.harness.domain.tool.hook;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hook 注册表与执行器：按触发点跑所有 handler，合并结果。
 *
 * <p>合并规则只有一条：<b>任何一个 handler 说拦住，就拦住</b>。没有投票、没有优先级、
 * 没有「后注册的覆盖先注册的」——安全边界上的规则越简单越不会错。</p>
 *
 * <p><b>handler 抛异常时按拦下处理（fail-closed）</b>。理由：Hook 常常是安全审计，
 * 它坏了不代表这道检查可以跳过；宁可让这一轮工具调用失败并给出明确原因，
 * 也不要让一个坏掉的审计钩子静默放行。</p>
 *
 * <p>线程安全：注册可能发生在运行期（插件热加载），执行发生在多个 Agent 线程上，
 * 所以用 {@link CopyOnWriteArrayList}——读多写极少，正合适。</p>
 *
 * @author luyan
 */
public class HookService {

    private final List<HookHandler> handlers = new CopyOnWriteArrayList<>();

    /** 注册一个 Hook；返回撤销句柄（插件卸载时用）。 */
    public Runnable register(HookHandler handler) {
        if (handler != null) {
            handlers.add(handler);
        }
        return () -> handlers.remove(handler);
    }

    /** 跑一次 Hook 链；没有任何 handler 时直接放行。 */
    public HookOutcome run(HookEvent event) {
        for (HookHandler handler : handlers) {
            HookOutcome outcome;
            try {
                outcome = handler.handle(event);
            } catch (RuntimeException e) {
                return HookOutcome.block("Hook 执行异常（已按拦截处理）: " + e.getMessage());
            }
            if (outcome != null && outcome.blocked()) {
                return outcome;
            }
        }
        return HookOutcome.allow();
    }

    public int size() {
        return handlers.size();
    }
}
