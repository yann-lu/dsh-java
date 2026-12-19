package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;

/** 主链路意图及其判断来源。
 * @author luyan
 */
public record IntentClassification(AgentIntent intent, String source) {
}
