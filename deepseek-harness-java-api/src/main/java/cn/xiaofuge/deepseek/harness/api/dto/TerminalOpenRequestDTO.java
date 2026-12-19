package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 终端打开请求。
 *
 * @param name 会话名称（可空）
 * @param cwd  工作目录（可空，默认使用终端默认 cwd）
 *
 * @author luyan
 */
public record TerminalOpenRequestDTO(String name, String cwd) {
}
