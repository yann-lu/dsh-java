package cn.xiaofuge.deepseek.harness.trigger.service.workspace;

import cn.xiaofuge.deepseek.harness.api.dto.CreateWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.RenameWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.ReorderWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.WorkspaceEntryResponseDTO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于文件系统的工作区注册服务。
 * <p>
 * 工作区来自三处并合并：配置的 {@code harness.workspaces}、workspace root 下的目录、
 * 以及注册文件（支持用户指定任意路径的工作区，例如 /tmp/learn-10）。
 * 排序保存在 root 下的顺序文件里；删除/重命名/新建都会同步磁盘与注册信息。
 *
 * @author luyan
 */
@Service
public class WorkspaceRegistryService {

    private static final String ORDER_FILE = ".workspace-order.json";
    private static final String REGISTRY_FILE = ".workspaces.tsv";

    private final Map<String, String> configuredWorkspaces = new LinkedHashMap<>();
    private final String workspaceRoot;

    public WorkspaceRegistryService(
            @Value("${harness.workspaces:}") String configuredWorkspaces,
            @Value("${harness.workspace.root:./workspaces}") String workspaceRoot
    ) {
        this.workspaceRoot = workspaceRoot;
        if (configuredWorkspaces != null && !configuredWorkspaces.isBlank()) {
            for (String raw : configuredWorkspaces.split(",\\s*")) {
                String name = raw.trim();
                if (name.isBlank()) {
                    continue;
                }
                String safe = safeName(name);
                this.configuredWorkspaces.put(safe, rootPath().resolve(safe).normalize().toString());
            }
        }
    }

    /** 读取工作区列表：注册表 + 配置 + root 下目录，按排序文件排序。 */
    public synchronized List<WorkspaceEntryResponseDTO> listWorkspaces() throws IOException {
        Map<String, String> merged = mergedWorkspaces();
        return toEntries(ordered(merged));
    }

    /** 创建工作区目录（可指定实际路径，否则在 workspace root 下按名创建）。 */
    public synchronized List<WorkspaceEntryResponseDTO> createWorkspace(CreateWorkspaceRequestDTO request)
            throws IOException {
        if (request == null) {
            throw new IllegalArgumentException("create workspace request must not be null");
        }
        String safe = safeName(request.name());
        if (mergedWorkspaces().containsKey(safe)) {
            throw new IllegalArgumentException("workspace already exists: " + safe);
        }
        if (request.path() != null && !request.path().isBlank()) {
            String raw = request.path().trim();
            if (raw.contains("..")) {
                throw new IllegalArgumentException("工作区路径不允许包含 ..: " + raw);
            }
            Path dir = Paths.get(raw).toAbsolutePath().normalize();
            if (Files.exists(dir) && !Files.isDirectory(dir)) {
                throw new IllegalArgumentException("目标路径不是目录: " + dir);
            }
            Files.createDirectories(dir);
            putRegistryEntry(safe, dir.toString());
        } else {
            Path dir = resolveUnderRoot(safe);
            if (Files.exists(dir)) {
                throw new IllegalArgumentException("workspace already exists: " + safe);
            }
            Files.createDirectories(dir);
        }
        return listWorkspaces();
    }

    /** 删除工作区目录并清理注册与排序记录。 */
    public synchronized List<WorkspaceEntryResponseDTO> deleteWorkspace(String name) throws IOException {
        String safe = safeName(name);
        String path = mergedWorkspaces().get(safe);
        Path dir = path != null ? Paths.get(path) : resolveUnderRoot(safe);
        if (Files.isDirectory(dir)) {
            deleteRecursively(dir);
        }
        configuredWorkspaces.remove(safe);
        removeRegistryEntry(safe);
        removeFromOrder(safe);
        return listWorkspaces();
    }

    /** 重命名工作区目录并同步注册与排序记录。 */
    public synchronized List<WorkspaceEntryResponseDTO> renameWorkspace(String name, RenameWorkspaceRequestDTO request)
            throws IOException {
        String oldSafe = safeName(name);
        if (request == null) {
            throw new IllegalArgumentException("rename workspace request must not be null");
        }
        String newSafe = safeName(request.name());
        Map<String, String> merged = mergedWorkspaces();
        if (merged.containsKey(newSafe)) {
            throw new IllegalArgumentException("workspace already exists: " + newSafe);
        }
        String oldPathText = merged.get(oldSafe);
        if (oldPathText == null) {
            throw new IllegalArgumentException("workspace not found: " + oldSafe);
        }
        Path oldDir = Paths.get(oldPathText).toAbsolutePath().normalize();
        if (!Files.isDirectory(oldDir)) {
            throw new IllegalArgumentException("workspace not found: " + oldSafe);
        }
        Path newDir = oldDir.startsWith(rootPath())
                ? resolveUnderRoot(newSafe)
                : oldDir.getParent().resolve(newSafe).normalize();
        if (Files.exists(newDir)) {
            throw new IllegalArgumentException("workspace already exists: " + newSafe);
        }
        try {
            Files.move(oldDir, newDir, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(oldDir, newDir);
        }
        configuredWorkspaces.remove(oldSafe);
        removeRegistryEntry(oldSafe);
        putRegistryEntry(newSafe, newDir.toString());
        renameInOrder(oldSafe, newSafe);
        return listWorkspaces();
    }

    /** 保存工作区排序。 */
    public synchronized List<WorkspaceEntryResponseDTO> reorderWorkspaces(ReorderWorkspaceRequestDTO request)
            throws IOException {
        List<String> order = request == null || request.order() == null ? List.of() : request.order();
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : order) {
            if (raw != null && !raw.isBlank()) {
                seen.add(safeName(raw));
            }
        }
        saveOrder(seen);
        return listWorkspaces();
    }

    /** 列出指定路径下的直接子目录（供前端目录选择器）。 */
    public synchronized List<String> listDirectories(String path) throws IOException {
        Path base = path == null || path.isBlank()
                ? rootPath().toAbsolutePath()
                : Paths.get(path).toAbsolutePath().normalize();
        if (!Files.isDirectory(base)) {
            return List.of();
        }
        List<String> entries = new ArrayList<>();
        Path rootAbs = rootPath();
        Path parent = base.getParent();
        if (parent != null && !base.equals(rootAbs)) {
            entries.add("../");
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(base)) {
            for (Path child : stream) {
                if (Files.isDirectory(child) && !isMetaFile(child)) {
                    entries.add(child.getFileName().toString() + "/");
                }
            }
        }
        return entries;
    }

    /**
     * 校验终端等入口的显式 cwd：必须是已存在目录，且（解析符号链接后）位于
     * workspace root 或任一已注册工作区目录之内。
     *
     * @return 规范化后的路径；入参为空返回 null
     */
    public synchronized String validateCwd(String cwd) throws IOException {
        if (cwd == null || cwd.isBlank()) {
            return null;
        }
        Path target = Paths.get(cwd).toAbsolutePath().normalize();
        if (!Files.isDirectory(target)) {
            throw new IllegalArgumentException("工作目录不存在: " + target);
        }
        Path realTarget = target.toRealPath();
        List<Path> allowedRoots = new ArrayList<>();
        Path root = rootPath();
        if (Files.isDirectory(root)) {
            allowedRoots.add(root.toRealPath());
        }
        for (String workspacePath : mergedWorkspaces().values()) {
            Path path = Paths.get(workspacePath);
            if (Files.isDirectory(path)) {
                allowedRoots.add(path.toRealPath());
            }
        }
        for (Path allowed : allowedRoots) {
            if (realTarget.startsWith(allowed)) {
                return realTarget.toString();
            }
        }
        throw new IllegalArgumentException("cwd 越界：终端工作目录必须位于工作区内: " + target);
    }

    private Map<String, String> mergedWorkspaces() {

        Map<String, String> merged = new LinkedHashMap<>(loadRegistry());
        merged.putAll(configuredWorkspaces);
        Path root = rootPath();
        if (Files.isDirectory(root)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
                for (Path child : stream) {
                    if (Files.isDirectory(child) && !isMetaFile(child)) {
                        merged.putIfAbsent(child.getFileName().toString(), child.toAbsolutePath().toString());
                    }
                }
            } catch (IOException ignored) {
                // 目录扫描失败时仍返回内存与注册表中的工作区
            }
        }
        return merged;
    }

    private Path rootPath() {
        return Paths.get(workspaceRoot).toAbsolutePath().normalize();
    }

    private Path resolveUnderRoot(String safe) {
        return rootPath().resolve(safe).normalize();
    }

    private static boolean isMetaFile(Path child) {
        String name = child == null || child.getFileName() == null ? "" : child.getFileName().toString();
        return ORDER_FILE.equals(name) || REGISTRY_FILE.equals(name);
    }

    private static String safeName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("workspace name must not be blank");
        }
        String trimmed = name.trim();
        if (".".equals(trimmed) || "..".equals(trimmed)) {
            throw new IllegalArgumentException("invalid workspace name: " + trimmed);
        }
        return trimmed.replaceAll("[\\\\/]", "_");
    }

    private Path orderPath() {
        return rootPath().resolve(ORDER_FILE);
    }

    private Path registryPath() {
        return rootPath().resolve(REGISTRY_FILE);
    }

    private Map<String, String> loadRegistry() {
        Map<String, String> result = new LinkedHashMap<>();
        try {
            Path file = registryPath();
            if (Files.isRegularFile(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    int tab = line.indexOf('\t');
                    if (tab > 0) {
                        String name = line.substring(0, tab).trim();
                        String path = line.substring(tab + 1).trim();
                        if (!name.isBlank() && !path.isBlank()) {
                            result.put(name, path);
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            // 注册文件不存在或不可读时按无额外工作区处理
        }
        return result;
    }

    private void putRegistryEntry(String name, String path) throws IOException {
        Map<String, String> registry = loadRegistry();
        registry.put(name, path);
        writeRegistry(registry);
    }

    private void removeRegistryEntry(String name) throws IOException {
        Map<String, String> registry = loadRegistry();
        if (registry.remove(name) != null) {
            writeRegistry(registry);
        }
    }

    private void writeRegistry(Map<String, String> registry) throws IOException {
        Files.createDirectories(rootPath());
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : registry.entrySet()) {
            sb.append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
        }
        Files.writeString(registryPath(), sb.toString(), StandardCharsets.UTF_8);
    }

    private List<String> readOrder() {
        try {
            Path file = orderPath();
            if (Files.isRegularFile(file)) {
                List<String> order = new ArrayList<>();
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String name = line.trim();
                    if (!name.isBlank()) {
                        order.add(name);
                    }
                }
                return order;
            }
        } catch (IOException ignored) {
            // 排序文件不可读时回落默认顺序
        }
        return List.of();
    }

    private void saveOrder(Set<String> order) throws IOException {
        Files.createDirectories(rootPath());
        Files.writeString(orderPath(), String.join("\n", order), StandardCharsets.UTF_8);
    }

    private void removeFromOrder(String name) throws IOException {
        List<String> order = new ArrayList<>(readOrder());
        order.remove(name);
        saveOrder(new LinkedHashSet<>(order));
    }

    private void renameInOrder(String oldName, String newName) throws IOException {
        List<String> order = readOrder();
        List<String> updated = new ArrayList<>();
        for (String name : order) {
            updated.add(name.equals(oldName) ? newName : name);
        }
        if (!updated.contains(newName)) {
            updated.add(newName);
        }
        saveOrder(new LinkedHashSet<>(updated));
    }

    private Map<String, String> ordered(Map<String, String> merged) {
        List<String> order = readOrder();
        Map<String, String> result = new LinkedHashMap<>();
        for (String name : order) {
            String path = merged.remove(name);
            if (path != null) {
                result.put(name, path);
            }
        }
        result.putAll(merged);
        return result;
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 单个节点删除失败时继续清理其余节点
                }
            });
        }
    }

    private static List<WorkspaceEntryResponseDTO> toEntries(Map<String, String> nameToPath) {
        List<WorkspaceEntryResponseDTO> entries = new ArrayList<>();
        for (Map.Entry<String, String> entry : nameToPath.entrySet()) {
            entries.add(new WorkspaceEntryResponseDTO(entry.getKey(), entry.getValue()));
        }
        return entries;
    }
}
