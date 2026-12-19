package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.spi.PluginEvent;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventBus;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginEventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 进程内插件事件总线：同步分发、单个处理器异常隔离、按事件名/插件取消订阅。
 */
public class InProcessPluginEventBus implements PluginEventBus {

    private static final Logger log = LoggerFactory.getLogger(InProcessPluginEventBus.class);

    private record Subscription(String pluginId, PluginEventHandler handler) {
    }

    private final Map<String, List<Subscription>> subscriptions = new ConcurrentHashMap<>();

    @Override
    public void publish(PluginEvent event) {
        List<Subscription> list = subscriptions.get(event.name());
        if (list == null) {
            return;
        }
        for (Subscription subscription : List.copyOf(list)) {
            try {
                subscription.handler().handle(event);
            } catch (RuntimeException e) {
                log.warn("[PluginEventBus] handler failed for event={} plugin={}: {}",
                        event.name(), subscription.pluginId(), e.getMessage());
            }
        }
    }

    @Override
    public AutoCloseable subscribe(String eventName, String pluginId, PluginEventHandler handler) {
        if (eventName == null || eventName.isBlank() || handler == null) {
            throw new IllegalArgumentException("eventName and handler must not be null");
        }
        Subscription subscription = new Subscription(pluginId, handler);
        subscriptions.computeIfAbsent(eventName, name -> new CopyOnWriteArrayList<>()).add(subscription);
        return () -> {
            List<Subscription> list = subscriptions.get(eventName);
            if (list != null) {
                list.remove(subscription);
            }
        };
    }

    @Override
    public int subscriberCount(String eventName) {
        List<Subscription> list = subscriptions.get(eventName);
        return list == null ? 0 : list.size();
    }

    @Override
    public void unsubscribeAll(String pluginId) {
        for (List<Subscription> list : subscriptions.values()) {
            list.removeIf(subscription -> subscription.pluginId().equals(pluginId));
        }
    }

    @Override
    public List<String> eventNames() {
        return subscriptions.entrySet().stream()
                .filter(entry -> !entry.getValue().isEmpty())
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }
}
