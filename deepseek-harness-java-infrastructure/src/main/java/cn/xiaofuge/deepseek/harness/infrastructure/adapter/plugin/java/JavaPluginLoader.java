package cn.xiaofuge.deepseek.harness.infrastructure.adapter.plugin.java;

import cn.xiaofuge.deepseek.harness.domain.spi.JavaHarnessPlugin;
import cn.xiaofuge.deepseek.harness.domain.spi.PluginManifest;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Java 插件加载器：URLClassLoader 隔离加载，读 META-INF/plugin.yaml，
 * 按 entrypoint 实例化，缺省回退 ServiceLoader。
 */
public class JavaPluginLoader {

    public record LoadedPlugin(JavaHarnessPlugin plugin, PluginManifest manifest, URLClassLoader classLoader) {
    }

    public LoadedPlugin load(String sourcePath, String entrypointHint) {
        if (sourcePath == null || sourcePath.isBlank()) {
            throw new IllegalArgumentException("插件源路径不能为空");
        }
        Path source = Path.of(sourcePath.trim()).toAbsolutePath().normalize();
        if (!Files.exists(source)) {
            throw new IllegalArgumentException("插件制品不存在: " + source);
        }
        URLClassLoader loader = null;
        try {
            URL url = source.toUri().toURL();
            loader = new URLClassLoader(new URL[]{url}, JavaPluginLoader.class.getClassLoader());
            PluginManifest manifest = readManifest(source);
            String className = manifest.entrypoint();
            if (className == null || className.isBlank() || className.endsWith(".jar")) {
                className = entrypointHint != null && !entrypointHint.isBlank()
                        && !entrypointHint.endsWith(".jar") ? entrypointHint.trim() : null;
            }
            JavaHarnessPlugin plugin = instantiate(className, loader);
            if (!plugin.pluginId().equals(manifest.id())) {
                throw new IllegalStateException("pluginId 不一致: manifest=" + manifest.id()
                        + ", plugin.pluginId()=" + plugin.pluginId());
            }
            return new LoadedPlugin(plugin, manifest, loader);
        } catch (RuntimeException e) {
            closeQuietly(loader);
            throw e;
        } catch (Exception e) {
            closeQuietly(loader);
            throw new IllegalStateException("加载插件失败: " + e.getMessage(), e);
        }
    }

    private JavaHarnessPlugin instantiate(String className, URLClassLoader loader) {
        if (className != null && !className.isBlank()) {
            try {
                Class<?> clazz = Class.forName(className, true, loader);
                Object instance = clazz.getDeclaredConstructor().newInstance();
                if (instance instanceof JavaHarnessPlugin plugin) {
                    return plugin;
                }
                throw new IllegalStateException("entrypoint 未实现 JavaHarnessPlugin: " + className);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("实例化 entrypoint 失败: " + className + " - " + e.getMessage(), e);
            }
        }
        ServiceLoader<JavaHarnessPlugin> serviceLoader = ServiceLoader.load(JavaHarnessPlugin.class, loader);
        return serviceLoader.stream()
                .map(ServiceLoader.Provider::get)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "未找到 JavaHarnessPlugin 实现（检查 plugin.yaml entrypoint 或 META-INF/services）"));
    }

    private PluginManifest readManifest(Path source) throws IOException {
        String yaml = null;
        if (Files.isDirectory(source)) {
            Path file = source.resolve("META-INF").resolve("plugin.yaml");
            if (Files.isRegularFile(file)) {
                yaml = Files.readString(file, StandardCharsets.UTF_8);
            }
        } else {
            try (JarFile jar = new JarFile(source.toFile())) {
                JarEntry entry = jar.getJarEntry("META-INF/plugin.yaml");
                if (entry != null) {
                    try (var in = jar.getInputStream(entry)) {
                        yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
        }
        if (yaml == null) {
            throw new IllegalStateException("插件制品缺少 META-INF/plugin.yaml");
        }
        Map<String, String> values = parseSimpleYaml(yaml);
        String id = values.get("id");
        if (id == null || id.isBlank()) {
            throw new IllegalStateException("plugin.yaml 缺少 id");
        }
        return new PluginManifest(
                id.trim(),
                values.getOrDefault("name", id).trim(),
                values.getOrDefault("version", "0.0.0").trim(),
                values.get("author"),
                values.get("description"),
                values.get("entrypoint"));
    }

    private static Map<String, String> parseSimpleYaml(String yaml) {
        Map<String, String> values = new HashMap<>();
        for (String rawLine : yaml.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("-")) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'")))) {
                value = value.substring(1, value.length() - 1);
            }
            values.put(key, value);
        }
        return values;
    }

    private static void closeQuietly(URLClassLoader loader) {
        if (loader != null) {
            try {
                loader.close();
            } catch (IOException ignored) {
                // ignore
            }
        }
    }
}
