package cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj;

import java.time.Instant;

/**
 * 终端会话快照。
 *
 * @param sessionId   会话标识
 * @param name        会话名称
 * @param cwd         工作目录
 * @param status      会话状态
 * @param createdAt   创建时间
 * @param updatedAt   最近更新时间
 * @param exitCode    进程退出码（未退出为 null）
 * @param lastMessage 最近输出摘要
 * @param outputChars 当前缓冲区字符数
 *
 * @author luyan
 */
public record TerminalSessionSnapshotVO(
        String sessionId,
        String name,
        String cwd,
        TerminalSessionStatus status,
        Instant createdAt,
        Instant updatedAt,
        Integer exitCode,
        String lastMessage,
        int outputChars
) {
}
