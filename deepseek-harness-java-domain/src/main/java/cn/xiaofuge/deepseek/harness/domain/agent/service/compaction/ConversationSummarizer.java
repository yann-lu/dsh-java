package cn.xiaofuge.deepseek.harness.domain.agent.service.compaction;

/**
 * 把一段对话文本压成摘要。
 *
 * <p>抽成接口是为了两件事：单测可以塞一个假的摘要器（不调模型）；
 * 将来换成本地小模型/规则摘要只换实现，引擎与管线不用动。</p>
 *
 * @author luyan
 */
@FunctionalInterface
public interface ConversationSummarizer {

    /** @return 摘要正文；失败时应抛异常，由调用方决定是否跳过本轮压缩 */
    String summarize(String transcript);
}
