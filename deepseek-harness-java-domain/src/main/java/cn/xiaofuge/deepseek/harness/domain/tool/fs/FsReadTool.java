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
 * 读文件：模型拿真实内容，而不是凭记忆编。
 *
 * <p>参数 {@code path} 可以是相对路径（解释到会话 cwd）或绝对路径。</p>
 *
 * <p>简化说明：原版包了一层 {@code IFsPort} 端口 + 沙箱/审批拦截；
 * 这里直接读本地文件系统，只保留“读写失败要给模型一段可读的错因”。</p>
 *
 * @author luyan
 */
public class FsReadTool implements ToolDefinition {

    private static final int MAX_CHARS = 20_000;

    private final Path cwd;

    public FsReadTool(Path cwd) {
        this.cwd = cwd.toAbsolutePath().normalize();
    }

    @Override
    public String name() {
        return "fs_read";
    }

    @Override
    public String description() {
        return "读取一个文本文件并返回内容。需要看文件真实内容时用它，不要靠记忆回答。";
    }

    @Override
    public Map<String, Object> parameters() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "path", Map.of("type", "string", "description", "文件路径，相对路径基于会话工作目录")),
                "required", List.of("path"));
    }

    @Override
    public ToolExecutionResult execute(Map<String, Object> args) {
        Object raw = args.get("path");
        if (raw == null || raw.toString().isBlank()) {
            return ToolExecutionResult.fail("缺少参数 path", "INVALID_ARGS");
        }
        Path target = resolve(raw.toString());
        try {
            if (!Files.exists(target)) {
                return ToolExecutionResult.fail("文件不存在: " + target, "FS_NOT_FOUND");
            }
            if (Files.isDirectory(target)) {
                return ToolExecutionResult.fail("这是一个目录，不是文件: " + target, "FS_IS_DIRECTORY");
            }
            String content = Files.readString(target, StandardCharsets.UTF_8);
            if (content.length() > MAX_CHARS) {
                content = content.substring(0, MAX_CHARS) + "\n...[已截断，原文 " + content.length() + " 字符]";
            }
            return ToolExecutionResult.ok(content);
        } catch (IOException e) {
            return ToolExecutionResult.fail("读取失败: " + e.getMessage(), "FS_READ_ERROR");
        }
    }

    private Path resolve(String path) {
        Path candidate = Path.of(path);
        return candidate.isAbsolute() ? candidate.normalize() : cwd.resolve(candidate).normalize();
    }
}
