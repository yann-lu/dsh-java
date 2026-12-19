package cn.xiaofuge.deepseek.harness.domain.channel.service;

import cn.xiaofuge.deepseek.harness.domain.channel.model.valobj.ChannelPresets;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChannelPresetsAndUriTest {

    @Test
    void keepsExistingVersionForModelsEndpoint() {
        assertEquals(URI.create("https://open.bigmodel.cn/api/paas/v4/models"),
                OpenAiCompatibleUriResolver.resolveModelsUri("https://open.bigmodel.cn/api/paas/v4/"));
        assertEquals(URI.create("https://ark.cn-beijing.volces.com/api/v3/models"),
                OpenAiCompatibleUriResolver.resolveModelsUri("https://ark.cn-beijing.volces.com/api/v3"));
    }

    @Test
    void keepsExistingVersionForChatEndpoint() {
        assertEquals(URI.create("https://open.bigmodel.cn/api/paas/v4/chat/completions"),
                OpenAiCompatibleUriResolver.resolveChatCompletionsUri("https://open.bigmodel.cn/api/paas/v4"));
        assertEquals(URI.create("https://open.bigmodel.cn/api/paas/v4/chat/completions"),
                OpenAiCompatibleUriResolver.resolveChatCompletionsUri(
                        "https://open.bigmodel.cn/api/paas/v4/chat/completions"));
    }

    @Test
    void keepsPreReleaseVersions() {
        assertEquals(URI.create("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"),
                OpenAiCompatibleUriResolver.resolveChatCompletionsUri(
                        "https://generativelanguage.googleapis.com/v1beta/openai/"));
    }

    @Test
    void appendsV1OnlyWhenBaseUrlHasNoVersion() {
        assertEquals(URI.create("https://api.example.com/openai/v1/models"),
                OpenAiCompatibleUriResolver.resolveModelsUri("https://api.example.com/openai"));
        assertEquals(URI.create("https://api.example.com/openai/v1/chat/completions"),
                OpenAiCompatibleUriResolver.resolveChatCompletionsUri("https://api.example.com/openai"));
    }

    @Test
    void builtinPresetsCoverMainProvidersAndCustomFallback() {
        assertTrue(ChannelPresets.findById("openai").isPresent());
        assertTrue(ChannelPresets.findById("deepseek").isPresent());
        assertTrue(ChannelPresets.findById("qwen").isPresent());
        assertTrue(ChannelPresets.findById("zhipu").isPresent());
        assertTrue(ChannelPresets.findById("doubao").isPresent());
        assertTrue(ChannelPresets.findById("moonshot").isPresent());
        assertTrue(ChannelPresets.findById("anthropic").isPresent());
        assertTrue(ChannelPresets.findById("ollama").isPresent());
        assertTrue(ChannelPresets.findById("custom").isPresent());
        assertEquals("anthropic", ChannelPresets.defaultProtocolOf("anthropic"));
        assertEquals("openai", ChannelPresets.defaultProtocolOf("unknown-provider"));
    }
}
