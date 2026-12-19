package cn.xiaofuge.deepseek.harness.domain.skill.adapter.port;

import cn.xiaofuge.deepseek.harness.domain.skill.model.entity.SkillCandidate;

import java.util.List;

/**
 * 技能提供方端口：从文件系统发现技能包。
 */
public interface ISkillProviderPort {

    List<SkillCandidate> discover(String cwd);
}
