package cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj;

/**
 * 终端输出读取结果。
 *
 * @author luyan
 */
public record TerminalReadResultVO(
        String sessionId,
        String content,
        boolean truncated,
        TerminalSessionStatus status,
        Integer exitCode
) {
}
