package cn.xiaofuge.deepseek.harness.domain.skill;

import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillSummary;

import java.util.List;
import java.util.Optional;

/**
 * 技能服务接口。
 */
public interface ISkillService {

    List<SkillSummary> listSkills(String cwd);

    Optional<SkillSummary> find(String name, String cwd);

    Optional<String> readContent(String name, String cwd);
}
