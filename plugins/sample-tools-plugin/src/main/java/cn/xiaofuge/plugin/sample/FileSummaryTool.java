package cn.xiaofuge.plugin.sample;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/**
 * 示例工具：返回文件内容摘要的 JSON（不真正读盘，避免插件访问越权路径）。
 */
public class FileSummaryTool implements ToolDefinition {

    @Override
    public String name() {
        return "file_summary";
    }

    @Override
    public String description() {
        return "生成指定路径的文件摘要（示例插件工具）。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("path", Map.of("type", "string", "description", "文件路径")),
                "required", List.of("path"));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        Object pathValue = args == null ? null : args.get("path");
        String path = pathValue == null ? "" : String.valueOf(pathValue).trim();
        if (path.isEmpty()) {
            return ToolExecutionResult.fail("path is required", "MISSING_PARAM");
        }
        return ToolExecutionResult.ok("{\"path\":\"" + path + "\",\"summary\":\"sample summary\",\"lines\":3}");
    }
}
