package cn.xiaofuge.deepseek.harness.domain.spi;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * JavaHarnessPlugin 的便捷基类：固定 pluginId 与日志装配。
 */
public abstract class AbstractHarnessPlugin implements JavaHarnessPlugin {

    private final String pluginId;
    protected final Logger log;

    protected AbstractHarnessPlugin(String pluginId) {
        this.pluginId = pluginId;
        this.log = LoggerFactory.getLogger(getClass());
    }

    @Override
    public final String pluginId() {
        return pluginId;
    }

    @Override
    public void onStart() {
        log.info("[{}] plugin started", pluginId);
    }

    @Override
    public void onStop() {
        log.info("[{}] plugin stopped", pluginId);
    }

    @Override
    public List<ToolDefinition> tools() {
        return List.of();
    }

    @Override
    public void configure(PluginContext context) {
        JavaHarnessPlugin.super.configure(context);
    }

    protected static List<ToolDefinition> toolList(ToolDefinition... tools) {
        List<ToolDefinition> list = new ArrayList<>(tools.length);
        for (ToolDefinition tool : tools) {
            if (tool != null) {
                list.add(tool);
            }
        }
        return List.copyOf(list);
    }
}
