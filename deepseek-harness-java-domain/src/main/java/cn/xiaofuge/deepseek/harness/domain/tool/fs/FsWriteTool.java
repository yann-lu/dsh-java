package cn.xiaofuge.deepseek.harness.domain.tool.fs;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxPolicy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 写文件：工作区内直接覆盖写，父目录不存在时自动建。
 *
 * <p>第 06 站加了沙箱判定：只读模式拒写，工作区写模式只能写 cwd 之下的路径。
 * 判定放在「解析出绝对路径之后、真正写之前」——太早拿不到目标路径，太晚文件已经变了。</p>
 *
 * <p>读不设边界：读别处的文件不会改变系统状态，真正的风险是写和跑。这也是
 * 「沙箱管副作用」这句话的具体含义。</p>
 *
 * @author luyan
 */
public class FsWriteTool implements ToolDefinition {

    private final Path cwd;
    private final SandboxPolicy sandbox;

    /** 便捷构造：工作区写模式。 */
    public FsWriteTool(Path cwd) {
        this(cwd, SandboxPolicy.of(cwd, SandboxMode.WORKSPACE_WRITE));
    }

    public FsWriteTool(Path cwd, SandboxPolicy sandbox) {
        this.cwd = cwd.toAbsolutePath().normalize();
        this.sandbox = sandbox;
    }

    @Override
    public String name() {
        return "fs_write";
    }

    @Override
    public String description() {
        return "把文本内容写入文件（覆盖写，父目录会自动创建）。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "path", Map.of("type", "string", "description", "文件路径，相对路径基于会话工作目录"),
                        "content", Map.of("type", "string", "description", "要写入的完整文本")),
                "required", List.of("path", "content"));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        Object rawPath = args.get("path");
        Object rawContent = args.get("content");
        if (rawPath == null || rawPath.toString().isBlank()) {
            return ToolExecutionResult.fail("缺少参数 path", "INVALID_ARGS");
        }
        if (rawContent == null) {
            return ToolExecutionResult.fail("缺少参数 content", "INVALID_ARGS");
        }
        Path target = resolve(rawPath.toString());

        String denied = sandbox.denyWrite(target);
        if (denied != null) {
            return ToolExecutionResult.fail(denied, "SANDBOX_DENIED");
        }

        try {
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            String content = rawContent.toString();
            Files.writeString(target, content, StandardCharsets.UTF_8);
            return ToolExecutionResult.ok("已写入 " + target + "（" + content.length() + " 字符）");
        } catch (IOException e) {
            return ToolExecutionResult.fail("写入失败: " + e.getMessage(), "FS_WRITE_ERROR");
        }
    }

    private Path resolve(String path) {
        Path candidate = Path.of(path);
        return candidate.isAbsolute() ? candidate.normalize() : cwd.resolve(candidate).normalize();
    }
}
