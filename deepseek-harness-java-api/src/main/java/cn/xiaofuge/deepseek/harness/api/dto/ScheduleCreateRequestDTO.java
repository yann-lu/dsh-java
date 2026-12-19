package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 创建调度提醒请求。
 *
 * @author luyan
 */
public record ScheduleCreateRequestDTO(
        String sessionId,
        String prompt,
        Long afterSeconds,
        String at,
        Long everySeconds
) {
}
