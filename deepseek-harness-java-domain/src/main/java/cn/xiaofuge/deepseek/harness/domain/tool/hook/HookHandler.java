package cn.xiaofuge.deepseek.harness.domain.tool.hook;

/**
 * 一个 Hook 实现。
 *
 * <p><b>这就是可插拔缝本身</b>：插件（第 12 站）只需要产出一个实现这个接口的对象，
 * 注册进 {@link HookService} 就能参与拦截，执行器/<b>用例层一个字都不用改</b>。</p>
 *
 * <p>函数式接口：一个 lambda 就是一个 Hook。</p>
 *
 * @author luyan
 */
@FunctionalInterface
public interface HookHandler {

    HookOutcome handle(HookEvent event);
}
