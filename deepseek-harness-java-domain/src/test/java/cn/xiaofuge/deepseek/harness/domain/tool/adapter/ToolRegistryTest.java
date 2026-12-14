package cn.xiaofuge.deepseek.harness.domain.tool.adapter;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.ToolSchema;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ToolRegistry} 单元测试：注册/撤销、重名拒绝、两层覆盖顺序、schema 映射。
 */
class ToolRegistryTest {

    @Test
    void registerLookupUnregister() {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        ToolDefinition read = tool("fs_read");

        Runnable undo = registry.register(read);

        assertSame(read, registry.lookup("fs_read").orElseThrow());
        assertEquals(List.of("fs_read"), registry.all().stream().map(ToolDefinition::name).toList());

        undo.run();

        assertTrue(registry.lookup("fs_read").isEmpty(), "撤销后应查不到");
        assertTrue(registry.all().isEmpty());
    }

    @Test
    void duplicateNameRejected() {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_read"));

        assertThrows(IllegalStateException.class,
                () -> registry.register(tool("fs_read")),
                "同名工具第二次注册必须拒绝，否则模型会看到两个同名 schema");

        assertEquals(1, registry.all().size());
    }

    @Test
    void compositePrefersLocalThenShared() {
        InMemoryToolRegistry local = new InMemoryToolRegistry();
        InMemoryToolRegistry shared = new InMemoryToolRegistry();
        ToolDefinition sharedOnly = tool("shared_only");
        ToolDefinition localWins = tool("overlap");
        ToolDefinition sharedLoses = tool("overlap");

        shared.register(sharedOnly);
        shared.register(sharedLoses);
        local.register(localWins);
        CompositeToolRegistry composite = new CompositeToolRegistry(local, shared);

        assertSame(localWins, composite.lookup("overlap").orElseThrow(), "同名以会话级为准");
        assertSame(sharedOnly, composite.lookup("shared_only").orElseThrow(), "local 没有时落到 shared");
        assertTrue(composite.lookup("nope").isEmpty());
        assertEquals(2, composite.all().size(), "同名合并成一条，不能出现重复");
    }

    @Test
    void schemasMirrorAll() {
        InMemoryToolRegistry registry = new InMemoryToolRegistry();
        registry.register(tool("fs_read"));
        registry.register(tool("shell_execute"));

        List<ToolSchema> schemas = registry.schemas();

        assertEquals(List.of("fs_read", "shell_execute"),
                schemas.stream().map(ToolSchema::name).sorted().toList());
        ToolSchema first = schemas.get(0);
        assertEquals("描述-fs_read", first.description());
        assertEquals("object", first.parameters().get("type"));
        assertFalse(schemas.isEmpty());
    }

    /** 最小工具桩：只关心名字，执行直接回 ok。 */
    private static ToolDefinition tool(String name) {
        return new ToolDefinition() {
            @Override public String name() { return name; }

            @Override public String description() { return "描述-" + name; }

            @Override public Map<String, Object> parameters() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override public ToolExecutionResult execute(Map<String, Object> args) {
                return ToolExecutionResult.ok("ok");
            }
        };
    }
}
