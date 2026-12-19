package cn.xiaofuge.deepseek.harness.domain.agent.service.subagent;

import java.util.List;

/**
 * ACP 外部子 Agent（命令未配置时 available=false）。
 */
public class AcpSubagentProvider extends ProcessSubagentProvider {

    public AcpSubagentProvider(String command) {
        super("acp", command, List.of(), 120_000L);
    }
}
