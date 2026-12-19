package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import java.util.List;

/**
 * Codex 外部子 Agent（命令未配置时 available=false）。
 */
public class CodexSubagentProvider extends ProcessSubagentProvider {

    public CodexSubagentProvider(String command) {
        super("codex", command, List.of("exec"), 120_000L);
    }
}
