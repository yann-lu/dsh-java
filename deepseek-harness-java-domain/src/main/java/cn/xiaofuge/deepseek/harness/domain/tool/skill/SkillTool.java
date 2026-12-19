package cn.xiaofuge.deepseek.harness.domain.tool.skill;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillSummary;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 技能工具：不传 name 时列出可用技能；传 name 时返回 SKILL.md 内容。
 */
public class SkillTool implements ToolDefinition {

    private final ISkillService skillService;
    private final Path cwd;

    public SkillTool(ISkillService skillService, Path cwd) {
        this.skillService = skillService;
        this.cwd = cwd;
    }

    @Override
    public String name() {
        return "skill";
    }

    @Override
    public String description() {
        return "List available skills or load a skill's content by name. Skills are Markdown packages under configured skill roots.";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of(
                        "name", Map.of("type", "string", "description", "技能名；不填则列出全部技能")));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        String cwdText = cwd == null ? null : cwd.toString();
        Object nameValue = args == null ? null : args.get("name");
        String name = nameValue == null ? "" : String.valueOf(nameValue).trim();
        if (name.isEmpty()) {
            List<SkillSummary> skills = skillService.listSkills(cwdText);
            if (skills.isEmpty()) {
                return ToolExecutionResult.ok("没有发现技能。");
            }
            StringBuilder sb = new StringBuilder("Available skills:\n");
            for (SkillSummary skill : skills) {
                sb.append("- ").append(skill.name());
                if (skill.description() != null && !skill.description().isBlank()) {
                    sb.append(": ").append(skill.description());
                }
                sb.append('\n');
            }
            return ToolExecutionResult.ok(sb.toString().trim());
        }
        return skillService.readContent(name, cwdText)
                .map(content -> ToolExecutionResult.ok(content))
                .orElseGet(() -> ToolExecutionResult.fail("技能不存在: " + name, "SKILL_NOT_FOUND"));
    }
}
