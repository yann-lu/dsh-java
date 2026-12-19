package cn.xiaofuge.deepseek.harness.domain.agent.service;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentRun;
import cn.xiaofuge.deepseek.harness.domain.agent.model.valobj.AgentIntent;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统提示词装配：把「你是谁 + 现在在哪 + 这次该干什么」拼成一段 system 文本。
 *
 * <p>为什么不能像第 04 站那样写死一句 "user"：system prompt 是模型行为的<b>唯一</b>软约束。
 * 不告诉它当前 cwd，它就会去猜路径；不告诉它这轮是任务，它就只聊天不动手。
 * 但也不能一股脑塞进去——每多一段指令，模型的注意力就被稀释一点，
 * 所以这里按<b>必要性分层</b>，只在需要时才加。</p>
 *
 * <p>三段结构：</p>
 * <ol>
 *   <li><b>身份</b>：恒定，永不变。换成别的角色就是另一个产品了。</li>
 *   <li><b>运行时上下文</b>：cwd、当前时间这类环境事实。模型无法自己感知这些。</li>
 *   <li><b>意图指令</b>：本轮才需要的行为约束，由 {@link AgentIntent} 决定加不加。</li>
 * </ol>
 *
 * <p>为什么做成「可注册的 section」而不是一个大 StringBuilder：第 12/13 站的插件要能往
 * 提示词里加自己的段落（比如某个 skill 的说明）。如果这里是写死的，插件就只能改我的代码。
 * 现在是 {@code registerSection} 一行的事，而且顺序可控。</p>
 *
 * @author luyan
 */
public class SystemPromptAssembler {

    /** 身份段：恒定。这里写得克制——越长的身份描述，模型越容易在无关话题上发挥。 */
    private static final String IDENTITY = """
            你是 DeepSeek Harness 的编程助手，运行在用户本机。
            你回答简洁、直接、不灌水；不确定的事情明说不确定，不要编造。""";

    /** 任务类消息的指令：强调先查后做。 */
    private static final String TASK_INSTRUCTION = """
            ## 本轮要求
            用户在让你动手做事。请优先使用工具获取真实信息（读文件、跑命令），不要凭印象猜。
            完成前自检：拿到的事实是否来自工具输出，而不是你的记忆。""";

    /** 问答类消息的指令：允许工具，但不催。 */
    private static final String QUESTION_INSTRUCTION = """
            ## 本轮要求
            用户在问原理。先讲清楚概念与取舍；若需要看代码才能回答准确，再用工具确认，不要臆测实现。""";

    /** 寒暄的指令：反向约束，防止模型过度发挥。 */
    private static final String CHAT_INSTRUCTION = """
            ## 本轮要求
            用户在寒暄。直接自然回应即可，不要主动调用工具、不要罗列功能清单。""";

    /** 插拔式段落：插件/skill 用它追加自己的说明。 */
    @FunctionalInterface
    public interface PromptSection {
        String render(AgentRun agent, AgentIntent intent);

        /** 带名字的段落，方便日志里看清是谁加的。 */
        record Named(String name, PromptSection section) implements PromptSection {
            @Override
            public String render(AgentRun agent, AgentIntent intent) {
                return section.render(agent, intent);
            }

            @Override
            public String toString() {
                return "PromptSection[" + name + "]";
            }
        }
    }

    private final List<PromptSection.Named> sections = new ArrayList<>();

    /** 注册一个附加段落；按注册顺序渲染在意图指令之后。返回可撤销句柄（供插件卸载时移除）。 */
    public AutoCloseable registerSection(String name, PromptSection section) {
        PromptSection.Named named = new PromptSection.Named(name, section);
        sections.add(named);
        return () -> sections.remove(named);
    }

    /**
     * 装配本轮的 system 提示词。
     *
     * @param agent  当前实例，用来取 cwd 等运行时事实
     * @param intent 本轮意图
     * @return 可直接放进 GenerateOptions.system 的文本；永不为 null
     */
    public String assemble(AgentRun agent, AgentIntent intent) {
        StringBuilder prompt = new StringBuilder(IDENTITY);

        prompt.append("\n\n## 运行环境\n");
        prompt.append("工作目录：").append(agent.cwd().toAbsolutePath()).append('\n');
        prompt.append("工具的相对路径都基于此目录解析。\n");

        String instruction = instructionOf(intent);
        if (instruction != null) {
            prompt.append('\n').append(instruction);
        }

        for (PromptSection.Named section : sections) {
            String rendered = section.render(agent, intent);
            if (rendered != null && !rendered.isBlank()) {
                prompt.append("\n\n").append(rendered.strip());
            }
        }
        return prompt.toString();
    }

    private static String instructionOf(AgentIntent intent) {
        if (intent == null) {
            return null;
        }
        return switch (intent) {
            case TASK_EXECUTION -> TASK_INSTRUCTION;
            case CODE_QUESTION -> QUESTION_INSTRUCTION;
            case CHAT -> CHAT_INSTRUCTION;
            // 澄清类：不追加任何指令，让模型自己决定要不要反问
            case CLARIFICATION -> null;
        };
    }
}
