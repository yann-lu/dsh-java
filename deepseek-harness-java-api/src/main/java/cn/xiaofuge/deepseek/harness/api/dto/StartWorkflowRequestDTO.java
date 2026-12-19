package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.Map;

/**
 * 启动工作流请求。
 * <p>当前本地实现把 script 或 prompt 当作提示词执行（两者至少提供一个）。</p>
 *
 * @author luyan
 */
public record StartWorkflowRequestDTO(
        String script,
        String name,
        String parentCwd,
        Map<String, Object> args,
        String prompt
) {
}
