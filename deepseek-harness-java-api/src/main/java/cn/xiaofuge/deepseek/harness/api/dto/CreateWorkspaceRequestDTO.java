package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 创建工作区请求。
 *
 * @param name 工作区名称（必填）
 * @param path 可选：工作区目录的实际路径；为空时在配置的 workspace root 下按 name 创建
 *
 * @author luyan
 */
public record CreateWorkspaceRequestDTO(
        String name,
        String path
) {
}
