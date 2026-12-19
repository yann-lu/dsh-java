package cn.xiaofuge.deepseek.harness.domain.skill.model.entity;

/**
 * 技能发现结果（一次磁盘扫描的条目）。
 */
public record SkillCandidate(String name, String description, String path) {
}
