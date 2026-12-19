package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;

/** 意图探针结果：保留各类规则信号，便于检查模型兜底原因。
 * @author luyan
 */
public record IntentProbeResp(String matchedActionKeyword, String matchedQuestionKeyword,
                              String matchedNegationKeyword, String matchedClarificationKeyword,
                              String route, AgentIntent classification) {}
