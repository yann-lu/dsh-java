package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import java.time.Instant;
import java.util.List;

/**
 * 数字人身份记录（与连接端点解耦）。
 */
public record DigitalHumanEntity(
        String id,
        String displayName,
        String avatarRef,
        String purpose,
        List<String> roleTags,
        String themeColor,
        String approvalPolicy,
        int concurrencyLimit,
        String projectPath,
        Instant createdAt,
        Instant updatedAt
) {
}
