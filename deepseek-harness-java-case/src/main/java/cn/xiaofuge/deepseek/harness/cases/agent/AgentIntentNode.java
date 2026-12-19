package cn.xiaofuge.deepseek.harness.cases.agent;

import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.AgentMessageResponseDTO;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AbstractStrategyRouter;
import cn.xiaofuge.deepseek.harness.cases.orchestration.AgentMessageContext;
import cn.xiaofuge.deepseek.harness.cases.orchestration.StrategyHandler;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 节点二：判断这条消息想干什么，写进上下文供 Dispatch 决定提示词。
 *
 * <p>刻意做成「纯计算 + 写上下文」，没有任何 IO：分类是正则，几微秒的事，
 * 放在管线上不会成为瓶颈。也正因为它纯、无副作用，单测可以完全脱离 Spring。</p>
 *
 * <p>它<b>不决定权限</b>。哪怕它把「删库」判成了 CHAT，模型的工具调用该被审批拦下还是会被拦下
 * （第 06 站）。这是刻意的分层：启发式规则只影响提示词这种「软约束」，
 * 权限走独立的硬门禁，两条路互不依赖。</p>
 *
 * @author luyan
 */
public class AgentIntentNode extends AbstractStrategyRouter<AgentMessageRequestDTO, AgentMessageContext,
        AgentMessageResponseDTO> {

    private static final Logger log = LoggerFactory.getLogger(AgentIntentNode.class);

    private final AgentIntentClassifier classifier;
    private final ModelIntentClassifier modelClassifier;
    private final ConversationHistory history;

    public AgentIntentNode(AgentIntentClassifier classifier,
                           StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                   AgentMessageResponseDTO> next) {
        super(next);
        this.classifier = classifier;
        this.modelClassifier = null;
        this.history = null;
    }

    public AgentIntentNode(ModelIntentClassifier modelClassifier, ConversationHistory history,
                           StrategyHandler<AgentMessageRequestDTO, AgentMessageContext,
                                   AgentMessageResponseDTO> next) {
        super(next);
        this.classifier = null;
        this.modelClassifier = modelClassifier;
        this.history = history;
    }

    @Override
    protected AgentMessageResponseDTO doApply(AgentMessageRequestDTO request, AgentMessageContext context) {
        IntentClassification classification = modelClassifier == null
                ? new IntentClassification(classifier.classify(context.userText()), "RULE")
                : modelClassifier.classifyWithSource(context.userText(),
                history.rebuildCompletedTurns(context.agent().sessionLog()));
        AgentIntent intent = classification.intent();
        context.intent(intent);
        log.info("[Intent] agentId={} text=\"{}\" intent={} prefersTools={} source={}",
                request.agentId(), truncate(context.userText()), intent, intent.prefersTools(), classification.source());
        return null;
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }
}
