package cn.xiaofuge.deepseek.harness.domain.spi;

import java.util.List;

/**
 * 插件内核事件总线（发送后即忘；单个监听器异常隔离）。
 */
public interface PluginEventBus {

    void publish(PluginEvent event);

    AutoCloseable subscribe(String eventName, String pluginId, PluginEventHandler handler);

    int subscriberCount(String eventName);

    void unsubscribeAll(String pluginId);

    List<String> eventNames();
}
