package cn.xiaofuge.deepseek.harness.cases.config;

import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentIntentClassifier;
import cn.xiaofuge.deepseek.harness.domain.agent.service.AgentRunRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.ConversationHistory;
import cn.xiaofuge.deepseek.harness.domain.agent.service.SystemPromptAssembler;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.RuntimeApprovalBroker;
import cn.xiaofuge.deepseek.harness.domain.tool.hook.HookService;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 用例层的领域服务装配。
 *
 * <p>这四个类都<b>不是</b> Spring 组件：它们是领域服务，刻意不带注解，
 * 这样单测可以直接 {@code new} 一个来用，不需要起容器。
 * 注解只出现在这一层配置里，把「领域对象的创建」和「框架的装配」隔开。</p>
 *
 * <p>如果哪天要换一个提示词装配策略（比如按租户不同的身份描述），
 * 改的是这里的一行 {@code @Bean}，而不是给领域类加一层 if。</p>
 *
 * @author luyan
 */
@Configuration
public class AgentServiceConfig {

    /**
     * Agent 实例注册表。
     *
     * <p>必须是<b>单例</b>：它的存在意义就是跨请求保存实例。如果每个请求 new 一个，
     * 多轮对话就退化成第 04 站的样子——每轮都是新的 SessionLog。</p>
     *
     * <p>第 06 站起它还要拿到审批矩阵、审批中转站、Hook 注册表和默认沙箱模式：
     * 这些都是「工具环境」的组成部分，跟着实例一起装配。</p>
     */
    @Bean
    public AgentRunRegistry agentRunRegistry(PermissionMatrix permissionMatrix,
                                            RuntimeApprovalBroker approvalBroker,
                                            HookService hookService,
                                            @Value("${harness.sandbox.default-mode:WORKSPACE_WRITE}") String sandboxMode) {
        return new AgentRunRegistry(null, permissionMatrix, approvalBroker, hookService,
                SandboxMode.from(sandboxMode));
    }

    @Bean
    public AgentIntentClassifier agentIntentClassifier() {
        return new AgentIntentClassifier();
    }

    @Bean
    public SystemPromptAssembler systemPromptAssembler() {
        return new SystemPromptAssembler();
    }

    @Bean
    public ConversationHistory conversationHistory() {
        return new ConversationHistory();
    }
}
