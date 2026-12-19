package cn.xiaofuge.plugin.sample;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/**
 * 示例工具：按城市返回固定天气 JSON。
 */
public class WeatherQueryTool implements ToolDefinition {

    @Override
    public String name() {
        return "weather_query";
    }

    @Override
    public String description() {
        return "查询指定城市的天气（示例插件工具，返回固定 JSON）。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("city", Map.of("type", "string", "description", "城市名")),
                "required", List.of("city"));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        Object cityValue = args == null ? null : args.get("city");
        String city = cityValue == null ? "" : String.valueOf(cityValue).trim();
        if (city.isEmpty()) {
            return ToolExecutionResult.fail("city is required", "MISSING_PARAM");
        }
        return ToolExecutionResult.ok("{\"city\":\"" + city + "\",\"weather\":\"sunny\",\"tempC\":25}");
    }
}
