package cn.xiaofuge.deepseek.harness.infrastructure.adapter.skill;

import cn.xiaofuge.deepseek.harness.domain.skill.adapter.port.ISkillProviderPort;
import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillCandidate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件系统技能发现：扫描配置的 roots，支持 &lt;name&gt;/SKILL.md 与 &lt;name&gt;.md。
 */
public class FilesystemSkillProviderPort implements ISkillProviderPort {

    private final List<String> roots;

    public FilesystemSkillProviderPort(List<String> roots) {
        this.roots = roots == null ? List.of() : List.copyOf(roots);
    }

    @Override
    public List<SkillCandidate> discover(String cwd) {
        Map<String, SkillCandidate> found = new LinkedHashMap<>();
        for (String rootText : roots) {
            if (rootText == null || rootText.isBlank()) {
                continue;
            }
            Path root = Path.of(rootText.trim());
            if (!root.isAbsolute()) {
                Path cwdBase = cwd == null || cwd.isBlank()
                        ? Path.of(System.getProperty("user.dir")) : Path.of(cwd);
                Path byCwd = cwdBase.resolve(root).toAbsolutePath().normalize();
                if (Files.isDirectory(byCwd)) {
                    root = byCwd;
                } else {
                    root = Path.of(System.getProperty("user.dir")).resolve(root).toAbsolutePath().normalize();
                }
            }
            root = root.toAbsolutePath().normalize();
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
                for (Path child : stream) {
                    if (Files.isDirectory(child)) {
                        Path skillFile = child.resolve("SKILL.md");
                        if (Files.isRegularFile(skillFile)) {
                            SkillCandidate candidate = parse(skillFile, child.getFileName().toString());
                            found.putIfAbsent(candidate.name().toLowerCase(), candidate);
                        }
                    } else if (Files.isRegularFile(child) && child.getFileName().toString().endsWith(".md")) {
                        String fileName = child.getFileName().toString();
                        String baseName = fileName.substring(0, fileName.length() - 3);
                        SkillCandidate candidate = parse(child, baseName);
                        found.putIfAbsent(candidate.name().toLowerCase(), candidate);
                    }
                }
            } catch (IOException ignored) {
                // 单个 root 读取失败不影响其他 root
            }
        }
        return new ArrayList<>(found.values());
    }

    private SkillCandidate parse(Path file, String fallbackName) {
        String name = fallbackName;
        String description = "";
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            int start = 0;
            if (!lines.isEmpty() && lines.get(0).trim().equals("---")) {
                for (int i = 1; i < lines.size(); i++) {
                    String line = lines.get(i).trim();
                    if (line.equals("---")) {
                        start = i + 1;
                        break;
                    }
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        String key = line.substring(0, colon).trim().toLowerCase();
                        String value = stripQuotes(line.substring(colon + 1).trim());
                        if ("name".equals(key) && !value.isBlank()) {
                            name = value;
                        } else if ("description".equals(key)) {
                            description = value;
                        }
                    }
                    start = i + 1;
                }
            }
            if (description.isBlank()) {
                for (int i = start; i < lines.size(); i++) {
                    String line = lines.get(i).trim();
                    if (!line.isBlank() && !line.startsWith("#")) {
                        description = line.length() > 120 ? line.substring(0, 120) : line;
                        break;
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return new SkillCandidate(name, description, file.toAbsolutePath().toString());
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }
}
