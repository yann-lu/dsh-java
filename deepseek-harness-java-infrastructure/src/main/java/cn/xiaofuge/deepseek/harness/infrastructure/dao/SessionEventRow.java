package cn.xiaofuge.deepseek.harness.infrastructure.dao;

import java.time.Instant;

/**
 * {@code harness_session_event_log} 的一行。
 *
 * <p>record 直接做 MyBatis 的构造器映射目标（需要编译期 {@code -parameters}，
 * Spring Boot 父 POM 默认开启）。列名与字段靠 {@code map-underscore-to-camel-case} 对齐。</p>
 *
 * @param id               物理自增 id（入库时可为 null）
 * @param sessionId        会话标识
 * @param seq              会话内序号
 * @param eventType        事件 wire name（如 user/message）
 * @param eventTime        事件时间
 * @param payloadJson      完整事件 JSON（SessionEventCodec 编码）
 * @param surfaceOp        渲染意图（append / replace），冗余列，便于按类型统计
 * @param sourceEventSeqs  因果来源 seq（压缩摘要用），逗号分隔
 *
 * @author luyan
 */
public record SessionEventRow(
        Long id,
        String sessionId,
        Long seq,
        String eventType,
        Instant eventTime,
        String payloadJson,
        String surfaceOp,
        String sourceEventSeqs
) {
}
