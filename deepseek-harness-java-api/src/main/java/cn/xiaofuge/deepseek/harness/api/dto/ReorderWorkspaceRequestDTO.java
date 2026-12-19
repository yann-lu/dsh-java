package cn.xiaofuge.deepseek.harness.api.dto;

import java.util.List;

/**
 * 工作区排序请求。
 *
 * @param order 按期望顺序排列的工作区名称
 *
 * @author luyan
 */
public record ReorderWorkspaceRequestDTO(List<String> order) {
}
