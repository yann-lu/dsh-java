package cn.xiaofuge.deepseek.harness.api.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 终端发送请求。
 *
 * @param command   要发送的命令（也接受别名 input）
 * @param timeoutMs 等待超时毫秒（可空，默认 120s）
 *
 * @author luyan
 */
public record TerminalSendRequestDTO(
        @JsonAlias("input") String command,
        Long timeoutMs
) {
}
