package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 子 Agent 注册表：按 provider 名查找并执行，默认使用 spawn。
 */
public class SubagentRegistry {

    private final Map<String, SubagentProvider> providers = new ConcurrentHashMap<>();

    public void register(SubagentProvider provider) {
        if (provider == null || provider.name() == null || provider.name().isBlank()) {
            throw new IllegalArgumentException("provider must have a name");
        }
        providers.put(provider.name(), provider);
    }

    public Optional<SubagentProvider> find(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(providers.get(name));
    }

    public List<SubagentProvider> list() {
        return providers.values().stream()
                .sorted(Comparator.comparing(SubagentProvider::name))
                .toList();
    }

    public SubagentResult run(SubagentRequest request) {
        String providerName = request.provider() == null || request.provider().isBlank()
                ? "spawn" : request.provider().trim();
        SubagentProvider provider = providers.get(providerName);
        if (provider == null) {
            return new SubagentResult(providerName, "", false, "未知 subagent provider: " + providerName, 0);
        }
        if (!provider.available()) {
            return new SubagentResult(providerName, "", false, "subagent provider 不可用: " + providerName, 0);
        }
        return provider.execute(request);
    }
}
