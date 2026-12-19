package cn.xiaofuge.deepseek.harness.infrastructure.adapter.extension;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.mcp.McpServerConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 把扩展管理能力暴露成 Agent 工具：extension_skill_install/list/manage 与 extension_mcp_list/configure/remove。
 */
public class ExtensionAgentToolRegistrar {

    private final ExtensionManagementService management;

    public ExtensionAgentToolRegistrar(ExtensionManagementService management) {
        this.management = management;
    }

    public void registerAll(InMemoryToolRegistry registry, List<Runnable> disposers) {
        register(registry, disposers, new SkillListTool());
        register(registry, disposers, new SkillInstallTool());
        register(registry, disposers, new SkillManageTool());
        register(registry, disposers, new McpListTool());
        register(registry, disposers, new McpConfigureTool());
        register(registry, disposers, new McpRemoveTool());
    }

    private void register(InMemoryToolRegistry registry, List<Runnable> disposers, ToolDefinition tool) {
        disposers.add(registry.register(tool));
    }

    private abstract static class Base implements ToolDefinition {
        protected static String str(Map<String, Object> args, String key) {
            Object value = args == null ? null : args.get(key);
            return value == null ? "" : String.valueOf(value).trim();
        }
    }

    private final class SkillListTool extends Base {
        @Override public String name() { return "extension_skill_list"; }

        @Override
        public String description() {
            return "List discovered skills under configured skill roots.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            List<Map<String, Object>> skills = management.listSkills();
            if (skills.isEmpty()) {
                return ToolExecutionResult.ok("没有发现技能。");
            }
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> skill : skills) {
                sb.append("- ").append(skill.get("name")).append(": ")
                        .append(skill.get("description")).append('\n');
            }
            return ToolExecutionResult.ok(sb.toString().trim());
        }
    }

    private final class SkillInstallTool extends Base {
        @Override public String name() { return "extension_skill_install"; }

        @Override
        public String description() {
            return "Install a skill from a local file or directory into the first configured skill root.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "name", Map.of("type", "string", "description", "技能名"),
                            "sourcePath", Map.of("type", "string", "description", "源文件或目录路径")),
                    "required", List.of("name", "sourcePath"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            try {
                var skill = management.installSkill(str(args, "name"), str(args, "sourcePath"));
                return ToolExecutionResult.ok("技能已安装: " + skill.name() + " -> " + skill.path());
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("安装技能失败: " + e.getMessage(), "SKILL_INSTALL_FAILED");
            }
        }
    }

    private final class SkillManageTool extends Base {
        @Override public String name() { return "extension_skill_manage"; }

        @Override
        public String description() {
            return "Manage a skill: action=remove deletes the skill package.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "action", Map.of("type", "string", "enum", List.of("remove", "delete")),
                            "name", Map.of("type", "string")),
                    "required", List.of("action", "name"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            String action = str(args, "action");
            if (!"remove".equalsIgnoreCase(action) && !"delete".equalsIgnoreCase(action)) {
                return ToolExecutionResult.fail("不支持的 action: " + action, "INVALID_ARGS");
            }
            boolean removed = management.deleteSkill(str(args, "name"));
            return removed
                    ? ToolExecutionResult.ok("技能已删除: " + str(args, "name"))
                    : ToolExecutionResult.fail("技能不存在: " + str(args, "name"), "SKILL_NOT_FOUND");
        }
    }

    private final class McpListTool extends Base {
        @Override public String name() { return "extension_mcp_list"; }

        @Override
        public String description() {
            return "List configured MCP servers and their registered tools.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            List<Map<String, Object>> servers = management.listMcp();
            if (servers.isEmpty()) {
                return ToolExecutionResult.ok("没有配置 MCP 服务器。");
            }
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> server : servers) {
                sb.append("- ").append(server.get("name")).append(" [").append(server.get("transport"))
                        .append("] connected=").append(server.get("connected"))
                        .append(" tools=").append(server.get("tools")).append('\n');
            }
            return ToolExecutionResult.ok(sb.toString().trim());
        }
    }

    private final class McpConfigureTool extends Base {
        @Override public String name() { return "extension_mcp_configure"; }

        @Override
        public String description() {
            return "Configure and connect an MCP server (stdio or streamable-http).";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "name", Map.of("type", "string"),
                            "transport", Map.of("type", "string", "description", "stdio | sse | streamable-http"),
                            "command", Map.of("type", "string"),
                            "args", Map.of("type", "array", "items", Map.of("type", "string")),
                            "url", Map.of("type", "string")),
                    "required", List.of("name"));
        }

        @Override
        @SuppressWarnings("unchecked")
        public ToolExecutionResult execute(Map<String, Object> args) {
            try {
                List<String> argList = new ArrayList<>();
                Object rawArgs = args == null ? null : args.get("args");
                if (rawArgs instanceof List<?> list) {
                    list.forEach(item -> argList.add(String.valueOf(item)));
                } else if (rawArgs != null && !String.valueOf(rawArgs).isBlank()) {
                    argList.addAll(List.of(String.valueOf(rawArgs).trim().split("\\s+")));
                }
                McpServerConfig config = new McpServerConfig(
                        str(args, "name"), emptyToNull(str(args, "command")), argList, Map.of(),
                        null, emptyToNull(str(args, "transport")), emptyToNull(str(args, "url")), Map.of());
                Map<String, Object> result = management.configureMcp(config);
                return ToolExecutionResult.ok("MCP 服务器已配置: " + result);
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("配置 MCP 失败: " + e.getMessage(), "MCP_CONFIGURE_FAILED");
            }
        }
    }

    private final class McpRemoveTool extends Base {
        @Override public String name() { return "extension_mcp_remove"; }

        @Override
        public String description() {
            return "Disconnect and remove an MCP server by name.";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of("name", Map.of("type", "string")),
                    "required", List.of("name"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            boolean removed = management.removeMcp(str(args, "name"));
            return removed
                    ? ToolExecutionResult.ok("MCP 服务器已移除: " + str(args, "name"))
                    : ToolExecutionResult.fail("MCP 服务器不存在: " + str(args, "name"), "MCP_NOT_FOUND");
        }
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
