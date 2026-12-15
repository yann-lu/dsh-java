package cn.xiaofuge.deepseek.harness.domain.agent.service.compaction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 压缩事件（{@code SESSION_COMPACT}）的载荷。
 *
 * <p>为什么单独立一个类而不是把 JSON 拼在业务代码里：编码和解码必须成对演进——
 * 今天写摘要的格式，明天恢复时要能按同一格式读出来。放一处，改的时候只用改一处。</p>
 *
 * @param summary          摘要正文
 * @param coversThroughSeq 摘要覆盖到的最大事件 seq
 *
 * @author luyan
 */
public record CompactionPayload(String summary, long coversThroughSeq) {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static String encode(String summary, long coversThroughSeq) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("summary", summary);
        node.put("coversThroughSeq", coversThroughSeq);
        return node.toString();
    }

    /** 解不出来就返回 null：坏掉的摘要不该让整段会话无法恢复。 */
    public static CompactionPayload decode(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            return new CompactionPayload(node.path("summary").asText(""),
                    node.path("coversThroughSeq").asLong(0));
        } catch (Exception e) {
            return null;
        }
    }
}
