package cn.xiaofuge.deepseek.harness.api.dto;

/**
 * 工作区列表条目。
 *
 * @param name 工作区名称
 * @param path 工作区目录绝对路径
 *
 * @author luyan
 */
public record WorkspaceEntryResponseDTO(String name, String path) {
}
