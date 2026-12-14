package cn.xiaofuge.deepseek.harness.domain.tool.adapter;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolSchema;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 工具目录：按名字注册 / 查找 / 列出。
 *
 * <p>上层只有两种用法：模型每轮要 schema 列表（schemas()），
 * 执行器拿到 tool_call 后按 name 找实现（lookup()）。
 * 原版还多一个 executionMode()（判断该调用能否并行），本站砍掉。
 *
 * @author luyan
 */
public interface ToolRegistry {

    /** 注册工具，返回“撤销注册”的句柄；重名抛异常。 */
    Runnable register(ToolDefinition tool);

    Optional<ToolDefinition> lookup(String name);

    Collection<ToolDefinition> all();

    /** 给模型看的 schema 列表；由 all() 统一映射，各实现不用重复写。 */
    default List<ToolSchema> schemas() {
        return all().stream()
                .map(t -> new ToolSchema(t.name(), t.description(), t.parameters()))
                .toList();
    }
}
