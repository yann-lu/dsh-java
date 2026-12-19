package cn.xiaofuge.deepseek.harness.domain.spi;

import java.util.Objects;

/**
 * META-INF/plugin.yaml 清单的解析结果。
 *
 * @param id 插件 ID
 * @param name 名称
 * @param version 版本
 * @param author 作者（可空）
 * @param description 描述（可空）
 * @param entrypoint 实现 JavaHarnessPlugin 的全限定类名（可空，空时走 ServiceLoader）
 */
public final class PluginManifest {

    private final String id;
    private final String name;
    private final String version;
    private final String author;
    private final String description;
    private final String entrypoint;

    public PluginManifest(String id, String name, String version, String author, String description, String entrypoint) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.version = Objects.requireNonNull(version, "version");
        this.author = author;
        this.description = description;
        this.entrypoint = entrypoint;
    }

    public String id() { return id; }
    public String name() { return name; }
    public String version() { return version; }
    public String author() { return author; }
    public String description() { return description; }
    public String entrypoint() { return entrypoint; }
}
