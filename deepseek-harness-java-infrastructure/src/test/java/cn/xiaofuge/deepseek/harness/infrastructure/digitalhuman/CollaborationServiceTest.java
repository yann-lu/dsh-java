package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import cn.xiaofuge.deepseek.harness.domain.llm.adapter.LlmAdapter;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.FinishReason;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.StreamChunk;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.IModelSettingQueryService;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.model.valobj.ModelSettingVO;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollaborationServiceTest {

    @Test
    void roomMessageTriggersAgentAndRecordsEventsAndArtifact() throws Exception {
        DigitalHumanService humans = new DigitalHumanService(
                new InMemoryDigitalHumanEndpointDao(), new RemoteEndpointCredentialRegistry());
        Map<String, Object> human = humans.create(Map.of(
                "displayName", "小助", "purpose", "负责评审"));
        String humanId = String.valueOf(human.get("id"));

        CollaborationService collaboration = new CollaborationService(
                humans, new EchoPort(), resolver());
        Map<String, Object> room = collaboration.createRoom("default", "发布评审", "整理发布清单", "MANUAL");
        String roomId = String.valueOf(room.get("id"));
        collaboration.joinRoom(roomId, humanId, "owner");
        Map<String, Object> posted = collaboration.postMessage(roomId, "帮我总结发布步骤", null, null, null, null);
        assertEquals(Boolean.TRUE, posted.get("accepted"));

        long deadline = System.currentTimeMillis() + 5_000;
        Map<String, Object> detail = null;
        while (System.currentTimeMillis() < deadline) {
            detail = collaboration.roomDetail(roomId);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
            if (!tasks.isEmpty() && "COMPLETED".equals(tasks.get(0).get("state"))) {
                break;
            }
            Thread.sleep(30);
        }
        assertNotNull(detail);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) detail.get("tasks");
        assertEquals(1, tasks.size());
        assertEquals("COMPLETED", tasks.get(0).get("state"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> artifacts = (List<Map<String, Object>>) detail.get("artifacts");
        assertEquals(1, artifacts.size());
        assertTrue(String.valueOf(artifacts.get(0).get("content")).contains("数字人回复"));

        List<Map<String, Object>> events = collaboration.listEvents(roomId, 0);
        List<Long> seqs = events.stream().map(e -> ((Number) e.get("seq")).longValue()).toList();
        for (int i = 1; i < seqs.size(); i++) {
            assertEquals(seqs.get(i - 1) + 1, seqs.get(i), "房间事件 seq 必须单调连续");
        }
        List<String> types = events.stream().map(e -> String.valueOf(e.get("eventType"))).toList();
        assertTrue(types.contains("user_message"));
        assertTrue(types.contains("task_started"));
        assertTrue(types.contains("assistant_message"));
        assertTrue(types.contains("task_completed"));
    }

    private static AgentModelSettingResolver resolver() {
        IModelSettingQueryService empty = new IModelSettingQueryService() {
            @Override public List<ModelSettingVO> queryAll() { return List.of(); }

            @Override public Optional<ModelSettingVO> findByChannelCode(String channelCode) { return Optional.empty(); }

            @Override public Optional<ModelSettingVO> findActive() { return Optional.empty(); }
        };
        return new AgentModelSettingResolver(empty, "default", "deepseek", "mock-model",
                "http://localhost/v1", "key");
    }

    private static final class EchoPort implements ILlmRuntimePort {
        @Override
        public Flow.Publisher<StreamChunk> stream(GenerateOptions options) {
            return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
                private boolean started;

                @Override
                public void request(long n) {
                    if (started) return;
                    started = true;
                    subscriber.onNext(new StreamChunk.TextDelta(0, "数字人回复：已完成房间任务"));
                    subscriber.onNext(new StreamChunk.Finish(new FinishReason.Stop()));
                    subscriber.onComplete();
                }

                @Override
                public void cancel() {
                    started = true;
                }
            });
        }

        @Override public void registerAdapter(String provider, LlmAdapter adapter) { }
        @Override public void unregisterAdapter(String provider) { }
        @Override public List<LlmAdapter.LlmProviderInfo> listProviders() { return List.of(); }
        @Override public List<LlmAdapter.LlmModelInfo> listModels(String provider) { return List.of(); }
        @Override public LlmAdapter.LlmResolvedModelInfo resolveModel(String provider, String model) {
            throw new UnsupportedOperationException();
        }
    }
}
