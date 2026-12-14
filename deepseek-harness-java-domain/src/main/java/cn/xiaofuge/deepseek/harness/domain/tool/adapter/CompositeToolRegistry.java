package cn.xiaofuge.deepseek.harness.domain.tool.adapter;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 两层目录：会话级 local + 全局 shared。
 *
 * <p>查找先 local 后 shared；all() 以 shared 打底、local 覆盖同名项。
 * 用途：某个会话临时加工具不污染全局，同名时以会话级为准。
 *
 * <p>原版叫 CompositeToolRegistry，这里保持同样的分工，只去掉 executionMode()。
 *
 * @author luyan
 */
public class CompositeToolRegistry implements ToolRegistry {

    private final ToolRegistry local;
    private final ToolRegistry shared;

    public CompositeToolRegistry(ToolRegistry local, ToolRegistry shared) {
        this.local = local;
        this.shared = shared;
    }

    @Override
    public Runnable register(ToolDefinition tool) {
        return local.register(tool);
    }

    @Override
    public Optional<ToolDefinition> lookup(String name) {
        return local.lookup(name).or(() -> shared.lookup(name));
    }

    @Override
    public Collection<ToolDefinition> all() {
        Map<String, ToolDefinition> merged = new LinkedHashMap<>();
        shared.all().forEach(t -> merged.put(t.name(), t));
        local.all().forEach(t -> merged.put(t.name(), t));
        return merged.values();
    }
}
