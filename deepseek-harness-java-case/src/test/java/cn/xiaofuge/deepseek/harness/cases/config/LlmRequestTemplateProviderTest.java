package cn.xiaofuge.deepseek.harness.cases.config;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LlmRequestTemplateProviderTest {

    @Test
    void templateUsesActiveChannelFromDatabase() {
        Map<String, ModelSettingVO> settings = new LinkedHashMap<>();
        settings.put("db-channel", setting("db-channel", "qwen", "qwen-max",
                "http://db.example/v1", "db-key", "anthropic", true));
        LlmRequestTemplateProvider provider = provider(settings);

        GenerateOptions template = provider.templateFor(request(null, null, null), "s-1");

        assertEquals("qwen", template.provider());
        assertEquals("qwen-max", template.model());
        assertEquals("http://db.example/v1", template.baseUrl());
        assertEquals("db-key", template.apiKey());
        assertEquals("anthropic", template.protocol());
        assertEquals("medium", template.reasoningEffort());
    }

    @Test
    void explicitChannelCodeOverridesActiveChannel() {
        Map<String, ModelSettingVO> settings = new LinkedHashMap<>();
        settings.put("active", setting("active", "deepseek", "deepseek-chat",
                "http://active.example/v1", "active-key", "openai", true));
        settings.put("other", setting("other", "qwen", "qwen-max",
                "http://other.example/v1", "other-key", "openai", false));
        LlmRequestTemplateProvider provider = provider(settings);

        GenerateOptions template = provider.templateFor(
                request("other", 1024, "HIGH"), "s-1");

        assertEquals("qwen", template.provider());
        assertEquals("qwen-max", template.model());
        assertEquals("http://other.example/v1", template.baseUrl());
        assertEquals("high", template.reasoningEffort());
        assertEquals(1024, template.maxTokens());
    }

    @Test
    void emptyDatabaseFallsBackToFileConfig() {
        LlmRequestTemplateProvider provider = provider(Map.of());

        GenerateOptions template = provider.templateFor(request(null, null, null), "s-1");

        assertEquals("deepseek", template.provider());
        assertEquals("file-model", template.model());
        assertEquals("http://file.example/v1", template.baseUrl());
        assertEquals("file-key", template.apiKey());
        assertEquals("openai", template.protocol());
    }

    private LlmRequestTemplateProvider provider(Map<String, ModelSettingVO> settings) {
        IModelSettingQueryService query = new IModelSettingQueryService() {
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
        };
        AgentModelSettingResolver resolver = new AgentModelSettingResolver(
                query, "default", "deepseek", "file-model",
                "http://file.example/v1", "file-key");
        return new LlmRequestTemplateProvider(resolver);
    }

    private static AgentMessageRequestDTO request(String channelCode, Integer maxTokens, String reasoningEffort) {
        return new AgentMessageRequestDTO("agent-1", channelCode, maxTokens, null,
                "你好", null, null, reasoningEffort, null);
    }

    private static ModelSettingVO setting(String channelCode, String providerCode, String modelCode,
                                          String baseUrl, String apiKeyRef, String protocol, boolean active) {
        return new ModelSettingVO(channelCode, channelCode, providerCode, modelCode, baseUrl, apiKeyRef,
                protocol, true, active, Instant.parse("2026-01-01T00:00:00Z"));
    }
}
