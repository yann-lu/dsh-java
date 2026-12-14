package cn.xiaofuge.deepseek.harness.domain.model.entity;

import java.util.Map;

/**
 * 一个可被模型调用的工具。
 *
 * <p>只有四样东西：名字（注册表的 key，也是模型 tool_call 里带的 name）、
 * 给模型看的描述、参数 JSON Schema、真正干活的 execute。
 *
 * <p>原版是 {@code CompletableFuture<ToolExecutionResult> execute(Object, ToolRunContext)}
 * 外加并发安全标记、协作超时、内容后处理等钩子；本站只保留同步执行——
 * Agent 循环本身在独立线程里跑，工具慢就拖慢这一步，先不做并行。
 *
 * @author luyan
 */
public interface ToolDefinition {

    /** 注册表内唯一的名字。 */
    String name();

    /** 发给模型看的说明，模型靠它决定调不调。 */
    String description();

    /** 参数 JSON Schema：既给模型看，也用于拼请求体。 */
    Map<String, Object> parameters();

    /**
     * 同步执行一次工具调用。
     *
     * @param args 执行器解析好的参数（JSON object 对应的 Map）
     * @return 成功/失败 + 回填给模型的内容块
     */
    ToolExecutionResult execute(Map<String, Object> args);
}
