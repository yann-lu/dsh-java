package cn.xiaofuge.deepseek.harness.infrastructure.adapter.extension;

import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentProvider;
import cn.xiaofuge.deepseek.harness.domain.agent.service.subagent.SubagentRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.subagent.SubagentTool;
import cn.xiaofuge.deepseek.harness.domain.plugin.IPluginRegistryService;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.entity.HarnessPluginEntity;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginRuntimeTypeEnumVO;
import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillSummary;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.mcp.McpBootstrap;
import cn.xiaofuge.deepseek.harness.domain.tool.mcp.McpServerConfig;
import cn.xiaofuge.deepseek.harness.infrastructure.adapter.mcp.McpRuntime;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 扩展管理服务（第 14 站）：MCP 服务器配置/启动、技能发现/安装/删除、Subagent/节点插件清单，
 * 配置持久化到 {@code ~/.dsh/extensions.json}（可用 harness.extensions.file 覆盖）。
 */
@Service
public class ExtensionManagementService {

    private static final String DEFAULT_SKILL_ROOTS = "./skills";

    private final ObjectMapper objectMapper;
    private final InMemoryToolRegistry sharedRegistry;
    private final McpRuntime mcpRuntime;
    private final McpBootstrap mcpBootstrap;
    private final ISkillService skillService;
    private final SubagentRegistry subagentRegistry;
    private final IPluginRegistryService pluginRegistryService;
    private final String configFile;
    private final List<String> skillRoots;
    private final Map<String, McpServerConfig> mcpServers = new LinkedHashMap<>();
    private final List<Runnable> toolDisposers = new ArrayList<>();

    public ExtensionManagementService(ObjectMapper objectMapper,
                                      InMemoryToolRegistry sharedRegistry,
                                      ISkillService skillService,
                                      SubagentRegistry subagentRegistry,
                                      IPluginRegistryService pluginRegistryService,
                                      @Value("${harness.extensions.file:${user.home}/.dsh/extensions.json}") String configFile,
                                      @Value("${harness.extensions.skills.roots:./skills}") String skillRoots) {
        this.objectMapper = objectMapper;
        this.sharedRegistry = sharedRegistry;
        this.skillService = skillService;
        this.subagentRegistry = subagentRegistry;
        this.pluginRegistryService = pluginRegistryService;
        this.mcpRuntime = new McpRuntime();
        this.mcpBootstrap = new McpBootstrap(sharedRegistry, mcpRuntime::createClient);
        this.configFile = configFile;
        this.skillRoots = parseRoots(skillRoots);
    }

    @PostConstruct
    public void init() {
        toolDisposers.add(sharedRegistry.register(new SubagentTool(subagentRegistry)));
        new ExtensionAgentToolRegistrar(this).registerAll(sharedRegistry, toolDisposers);
        loadConfig();
        mcpBootstrap.connectAll(new ArrayList<>(mcpServers.values()));
    }

    @PreDestroy
    public void shutdown() {
        mcpBootstrap.disconnectAll();
        toolDisposers.forEach(Runnable::run);
        toolDisposers.clear();
    }

    // ── MCP ──────────────────────────────────────────────────────

    public synchronized Map<String, Object> configureMcp(McpServerConfig config) {
        int count = mcpBootstrap.connectAndRegister(config);
        mcpServers.put(config.name(), config);
        saveConfig();
        return Map.of("name", config.name(), "tools", toolNamesOf(config.name()), "count", count);
    }

    public synchronized boolean removeMcp(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        boolean disconnected = mcpBootstrap.disconnectServer(name);
        boolean removed = mcpServers.remove(name) != null;
        saveConfig();
        return disconnected || removed;
    }

    public List<Map<String, Object>> listMcp() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (McpServerConfig config : mcpServers.values()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", config.name());
            item.put("transport", config.transport());
            item.put("connected", mcpBootstrap.isConnected(config.name()));
            item.put("tools", toolNamesOf(config.name()));
            result.add(item);
        }
        return result;
    }

    private List<String> toolNamesOf(String serverName) {
        String prefix = "mcp__" + serverName + "__";
        return sharedRegistry.all().stream()
                .map(cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition::name)
                .filter(name -> name.startsWith(prefix))
                .sorted()
                .toList();
    }

    // ── Skills ───────────────────────────────────────────────────

    public List<Map<String, Object>> listSkills() {
        return skillService.listSkills(System.getProperty("user.dir")).stream()
                .map(skill -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", skill.name());
                    item.put("description", skill.description());
                    item.put("path", skill.path());
                    return item;
                })
                .toList();
    }

    public synchronized SkillSummary installSkill(String name, String sourcePath) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("技能 name 不能为空");
        }
        String safeName = name.trim().replaceAll("[\\\\/]", "_");
        if (sourcePath == null || sourcePath.isBlank()) {
            throw new IllegalArgumentException("技能 sourcePath 不能为空");
        }
        Path source = Path.of(sourcePath.trim()).toAbsolutePath().normalize();
        if (!Files.exists(source)) {
            throw new IllegalArgumentException("技能源路径不存在: " + source);
        }
        Path root = Path.of(skillRoots.get(0));
        if (!root.isAbsolute()) {
            root = Path.of(System.getProperty("user.dir")).resolve(root);
        }
        root = root.toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
            if (Files.isDirectory(source)) {
                Path target = root.resolve(safeName);
                if (Files.exists(target)) {
                    deleteRecursively(target);
                }
                copyDirectory(source, target);
            } else {
                Path targetDir = root.resolve(safeName);
                Files.createDirectories(targetDir);
                Files.copy(source, targetDir.resolve("SKILL.md"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("安装技能失败: " + e.getMessage(), e);
        }
        return skillService.find(safeName, System.getProperty("user.dir"))
                .orElse(new SkillSummary(safeName, "", root.resolve(safeName).toString()));
    }

    public synchronized boolean deleteSkill(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        Optional<SkillSummary> found = skillService.find(name, System.getProperty("user.dir"));
        if (found.isEmpty()) {
            return false;
        }
        Path path = Path.of(found.get().path());
        try {
            // 目录型技能：删整个目录；单文件技能：删文件
            if (path.getFileName().toString().equals("SKILL.md") && path.getParent() != null) {
                deleteRecursively(path.getParent());
            } else {
                Files.deleteIfExists(path);
            }
            return true;
        } catch (IOException e) {
            throw new IllegalStateException("删除技能失败: " + e.getMessage(), e);
        }
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path dest = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(path, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    // ── inventory / config ───────────────────────────────────────

    public Map<String, Object> inventory() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mcpServers", listMcp());
        result.put("skills", listSkills());
        result.put("subagents", subagentRegistry.list().stream().map(provider -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", provider.name());
            item.put("provider", provider.name());
            item.put("enabled", provider.available());
            return item;
        }).toList());
        result.put("nodePlugins", pluginRegistryService.list().stream()
                .filter(p -> p.runtimeType() == PluginRuntimeTypeEnumVO.DSH_NODE_BRIDGE)
                .map(p -> Map.<String, Object>of(
                        "pluginId", p.pluginId(),
                        "status", p.status().name(),
                        "tools", pluginRegistryService.toolsOf(p.pluginId())))
                .toList());
        result.put("mcpErrors", mcpBootstrap.errors());
        return result;
    }

    private void loadConfig() {
        Path file = Path.of(configFile);
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(Files.readString(file));
            JsonNode servers = root.path("mcpServers");
            if (servers.isArray()) {
                for (JsonNode node : servers) {
                    try {
                        List<String> args = new ArrayList<>();
                        node.path("args").forEach(a -> args.add(a.asText()));
                        Map<String, String> env = new LinkedHashMap<>();
                        node.path("env").fields().forEachRemaining(e -> env.put(e.getKey(), e.getValue().asText()));
                        Map<String, String> headers = new LinkedHashMap<>();
                        node.path("headers").fields().forEachRemaining(e -> headers.put(e.getKey(), e.getValue().asText()));
                        McpServerConfig config = new McpServerConfig(
                                node.path("name").asText(),
                                node.hasNonNull("command") ? node.path("command").asText() : null,
                                args, env,
                                node.hasNonNull("cwd") ? node.path("cwd").asText() : null,
                                node.path("transport").asText("stdio"),
                                node.hasNonNull("url") ? node.path("url").asText() : null,
                                headers);
                        mcpServers.put(config.name(), config);
                    } catch (RuntimeException ignored) {
                        // 单条配置损坏时跳过
                    }
                }
            }
        } catch (IOException ignored) {
        }
    }

    private void saveConfig() {
        try {
            Path file = Path.of(configFile);
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            ObjectNode root = objectMapper.createObjectNode();
            ArrayNode servers = root.putArray("mcpServers");
            for (McpServerConfig config : mcpServers.values()) {
                ObjectNode node = servers.addObject();
                node.put("name", config.name());
                node.put("transport", config.transport());
                if (config.command() != null) node.put("command", config.command());
                ArrayNode args = node.putArray("args");
                config.args().forEach(args::add);
                if (config.cwd() != null) node.put("cwd", config.cwd());
                if (config.url() != null) node.put("url", config.url());
                ObjectNode env = node.putObject("env");
                config.env().forEach(env::put);
                ObjectNode headers = node.putObject("headers");
                config.headers().forEach(headers::put);
            }
            Files.writeString(file, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(root));
        } catch (IOException e) {
            throw new IllegalStateException("保存扩展配置失败: " + e.getMessage(), e);
        }
    }

    private static List<String> parseRoots(String raw) {
        List<String> roots = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                if (!part.isBlank()) {
                    roots.add(part.trim());
                }
            }
        }
        if (roots.isEmpty()) {
            roots.add(DEFAULT_SKILL_ROOTS);
        }
        return roots;
    }
}
