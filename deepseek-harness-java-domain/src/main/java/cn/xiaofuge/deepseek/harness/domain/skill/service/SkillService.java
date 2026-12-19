package cn.xiaofuge.deepseek.harness.domain.skill.service;

import cn.xiaofuge.deepseek.harness.domain.skill.ISkillService;
import cn.xiaofuge.deepseek.harness.domain.skill.adapter.port.ISkillProviderPort;
import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillCandidate;
import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillSummary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * 技能服务：发现列表、定位与读取技能内容。
 */
public class SkillService implements ISkillService {

    private final ISkillProviderPort provider;

    public SkillService(ISkillProviderPort provider) {
        this.provider = provider;
    }

    @Override
    public List<SkillSummary> listSkills(String cwd) {
        return provider.discover(cwd).stream()
                .map(c -> new SkillSummary(c.name(), c.description(), c.path()))
                .toList();
    }

    @Override
    public Optional<SkillSummary> find(String name, String cwd) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return provider.discover(cwd).stream()
                .filter(c -> c.name().equalsIgnoreCase(name.trim()))
                .findFirst()
                .map(c -> new SkillSummary(c.name(), c.description(), c.path()));
    }

    @Override
    public Optional<String> readContent(String name, String cwd) {
        return find(name, cwd).flatMap(skill -> {
            try {
                return Optional.of(Files.readString(Path.of(skill.path()), StandardCharsets.UTF_8));
            } catch (IOException e) {
                return Optional.empty();
            }
        });
    }
}
