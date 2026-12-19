package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import java.util.List;

/**
 * Claude Code 外部子 Agent（命令未配置时 available=false）。
 */
public class ClaudeCodeSubagentProvider extends ProcessSubagentProvider {

    public ClaudeCodeSubagentProvider(String command) {
        super("claude-code", command, List.of("-p"), 120_000L);
    }
}
