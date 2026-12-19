package cn.xiaofuge.deepseek.harness.domain.tool.skill;

import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRegistry;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRequest;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentResult;
import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillSummary;
import cn.xiaofuge.deepseek.harness.domain.tool.subagent.SubagentTool;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillToolAndSubagentTest {

    @Test
    void skillToolListsAndLoadsContentByName() {
        ISkillService service = new ISkillService() {
            @Override
            public List<SkillSummary> listSkills(String cwd) {
                return List.of(new SkillSummary("demo", "演示技能", "/tmp/demo.md"));
            }

            @Override
            public Optional<SkillSummary> find(String name, String cwd) {
                return listSkills(cwd).stream().filter(s -> s.name().equals(name)).findFirst();
            }

            @Override
            public Optional<String> readContent(String name, String cwd) {
                return name.equals("demo") ? Optional.of("# demo skill content") : Optional.empty();
            }
        };
        SkillTool tool = new SkillTool(service, Path.of("/tmp"));

        var list = tool.execute(Map.of());
        assertFalse(list.error());
        assertTrue(list.content().get(0).toString().contains("demo"));

        var load = tool.execute(Map.of("name", "demo"));
        assertFalse(load.error());
        assertTrue(load.content().get(0).toString().contains("demo skill content"));

        var missing = tool.execute(Map.of("name", "missing"));
        assertTrue(missing.error());
    }

    @Test
    void subagentToolDelegatesToRegistryAndSurfacesResult() {
        SubagentRegistry registry = new SubagentRegistry();
        registry.register(new SubagentProvider() {
            @Override public String name() { return "spawn"; }

            @Override
            public SubagentResult execute(SubagentRequest request) {
                return new SubagentResult("spawn", "子任务结果: " + request.prompt(), true, null, 12);
            }
        });
        SubagentTool tool = new SubagentTool(registry);

        var ok = tool.execute(Map.of("prompt", "总结代码"));
        assertFalse(ok.error());
        assertTrue(ok.content().get(0).toString().contains("子任务结果"));

        var unknown = tool.execute(Map.of("prompt", "x", "provider", "not-exist"));
        assertTrue(unknown.error());
    }
}
