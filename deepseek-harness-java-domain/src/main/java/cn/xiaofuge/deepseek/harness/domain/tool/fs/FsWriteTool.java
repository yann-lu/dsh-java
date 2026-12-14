package cn.xiaofuge.deepseek.harness.domain.tool.fs;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 写文件：直接覆盖写入，父目录不存在时自动建。
 *
 * <p>简化说明：原版有审批门禁、变更集（diff）、产物登记；
 * 这里只保留“写下去并告诉模型写到了哪里”，产物登记留给后面的站。</p>
 *
 * @author luyan
 */
public class FsWriteTool implements ToolDefinition {

    private final Path cwd;

    public FsWriteTool(Path cwd) {
        this.cwd = cwd.toAbsolutePath().normalize();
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
