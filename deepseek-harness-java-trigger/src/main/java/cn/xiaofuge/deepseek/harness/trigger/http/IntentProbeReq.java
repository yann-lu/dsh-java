package cn.xiaofuge.deepseek.harness.trigger.http;

/** 独立意图测试请求；context 只供模型消歧使用。
 * @author luyan
 */
public record IntentProbeReq(String message, String context) {}
