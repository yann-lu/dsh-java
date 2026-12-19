package cn.xiaofuge.deepseek.harness.domain.runtime.setting.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentOptions;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AgentModelSettingResolverTest {

    @Test
    void usesActiveChannelWhenRequestHasNoChannel() {
        SettingsService settings = new SettingsService(Map.of(
                "deepseek", setting("deepseek", "deepseek", "deepseek-chat",
                        "http://db.example/v1", "db-key", "openai", true)));

        AgentOptions options = resolver(settings).resolve(null, null);

        assertEquals("deepseek", options.channelCode());
        assertEquals("deepseek", options.provider());
        assertEquals("deepseek-chat", options.model());
        assertEquals("http://db.example/v1", options.baseUrl());
        assertEquals("db-key", options.apiKey());
        assertEquals("openai", options.protocol());
        assertEquals(8192, options.maxTokens());
    }

    @Test
    void usesRequestedChannelWhenProvided() {
        SettingsService settings = new SettingsService(ordered(
                setting("deepseek", "deepseek", "deepseek-chat",
                        "http://default.example/v1", "default-key", "openai", true),
                setting("qwen", "qwen", "qwen-max",
                        "http://qwen.example/v1", "qwen-key", "anthropic", true)));

        AgentOptions options = resolver(settings).resolve("qwen", 2048);

        assertEquals("qwen", options.channelCode());
        assertEquals("qwen", options.provider());
        assertEquals("qwen-max", options.model());
        assertEquals("http://qwen.example/v1", options.baseUrl());
        assertEquals("qwen-key", options.apiKey());
        assertEquals("anthropic", options.protocol());
        assertEquals(2048, options.maxTokens());
    }

    @Test
    void disabledActiveChannelFallsBackToFileConfig() {
        SettingsService settings = new SettingsService(Map.of(
                "disabled", setting("disabled", "deepseek", "deepseek-chat",
                        "http://db.example/v1", "db-key", "openai", false)));

        AgentOptions options = resolver(settings).resolve(null, null);

        assertEquals("default", options.channelCode());
        assertEquals("deepseek", options.provider());
        assertEquals("file-model", options.model());
        assertEquals("http://file.example/v1", options.baseUrl());
        assertEquals("file-key", options.apiKey());
    }

    @Test
    void requestedChannelFallsBackWhenMissing() {
        SettingsService settings = new SettingsService(Map.of(
                "deepseek", setting("deepseek", "deepseek", "deepseek-chat",
                        "http://db.example/v1", "db-key", "openai", true)));

        AgentOptions options = resolver(settings).resolve("missing", null);

        assertEquals("default", options.channelCode());
        assertEquals("file-model", options.model());
    }

    @Test
    void reasoningEffortOverrideLowercasesValue() {
        AgentOptions options = resolver(new SettingsService(Map.of())).resolve(null, null);

        AgentOptions withEffort = options.withReasoningEffort(" HIGH ");

        assertEquals("high", withEffort.reasoningEffort());
        assertNull(options.reasoningEffort());
        assertEquals(options, options.withReasoningEffort(" "));
    }

    private AgentModelSettingResolver resolver(IModelSettingQueryService settings) {
        return new AgentModelSettingResolver(settings, "default", "deepseek",
                "file-model", "http://file.example/v1", "file-key");
    }

    private static ModelSettingVO setting(String channelCode, String providerCode, String modelCode,
                                          String baseUrl, String apiKeyRef, String protocol, boolean active) {
        return new ModelSettingVO(channelCode, channelCode, providerCode, modelCode, baseUrl, apiKeyRef,
                protocol, true, active, Instant.parse("2026-01-01T00:00:00Z"));
    }

    private static Map<String, ModelSettingVO> ordered(ModelSettingVO... values) {
        Map<String, ModelSettingVO> map = new LinkedHashMap<>();
        for (ModelSettingVO value : values) {
            map.put(value.channelCode(), value);
        }
        return map;
    }

    private static final class SettingsService implements IModelSettingQueryService {
        private final Map<String, ModelSettingVO> settings;

        private SettingsService(Map<String, ModelSettingVO> settings) {
            this.settings = new LinkedHashMap<>(settings);
        }

        @Override
        public List<ModelSettingVO> queryAll() {
            return List.copyOf(settings.values());
        }

        @Override
        public Optional<ModelSettingVO> findByChannelCode(String channelCode) {
            return Optional.ofNullable(settings.get(channelCode));
        }

        @Override
        public Optional<ModelSettingVO> findActive() {
            return settings.values().stream().filter(ModelSettingVO::active).findFirst();
        }
    }
}
