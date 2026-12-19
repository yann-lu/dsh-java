package cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.anthropic.AnthropicAdapter;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.llm.openai.OpenAiCompatibleAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmAdapterFactoryTest {

    private final LlmAdapterFactory factory = new LlmAdapterFactory(new ObjectMapper());

    @Test
    void createReturnsProtocolRoutingAdapterForAnyProvider() {
        LlmAdapter adapter = factory.create("brand-new-provider");

        assertInstanceOf(ProtocolRoutingAdapter.class, adapter);
        assertTrue(adapter.listModels("brand-new-provider").isEmpty());
        assertNull(adapter.retryPolicy("brand-new-provider"));
    }

    @Test
    void openAiAndOllamaProtocolsUseOpenAiCompatibleAdapter() {
        assertInstanceOf(OpenAiCompatibleAdapter.class, factory.createForProtocol("qwen", "openai"));
        assertInstanceOf(OpenAiCompatibleAdapter.class, factory.createForProtocol("ollama", "ollama"));
        assertInstanceOf(OpenAiCompatibleAdapter.class, factory.createForProtocol("unknown", ""));
    }

    @Test
    void anthropicProtocolUsesAnthropicAdapter() {
        assertInstanceOf(AnthropicAdapter.class, factory.createForProtocol("any-provider", "anthropic"));
    }
}
