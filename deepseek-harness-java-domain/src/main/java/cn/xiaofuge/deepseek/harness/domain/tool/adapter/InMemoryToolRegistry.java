package cn.xiaofuge.deepseek.harness.domain.tool.adapter;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存实现：一个 name -> ToolDefinition 的并发 Map。
 *
 * <p>注册发生在启动装配阶段，读取发生在对话过程中，
 * 两边都可能并发，所以用 ConcurrentHashMap；putIfAbsent 顺手做了“重名检查”。
 *
 * @author luyan
 */
public class InMemoryToolRegistry implements ToolRegistry {

    private final Map<String, ToolDefinition> tools = new ConcurrentHashMap<>();

    @Override
    public Runnable register(ToolDefinition tool) {
        if (tools.putIfAbsent(tool.name(), tool) != null) {
            throw new IllegalStateException("工具已注册: " + tool.name());
        }
        return () -> tools.remove(tool.name(), tool);
    }

    @Override
    public Optional<ToolDefinition> lookup(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    @Override
    public Collection<ToolDefinition> all() {
        return List.copyOf(tools.values());
    }
}
