package cn.xiaofuge.deepseek.harness.infrastructure.dao.po;

import java.time.Instant;

/**
 * 数字人服务端点记录。
 */
public record DigitalHumanEndpointPO(
        String id,
        String digitalHumanId,
        String endpointType,
        String baseUrl,
        String credentialRef,
        Integer latencyMs,
        Instant checkedAt
) {
}
