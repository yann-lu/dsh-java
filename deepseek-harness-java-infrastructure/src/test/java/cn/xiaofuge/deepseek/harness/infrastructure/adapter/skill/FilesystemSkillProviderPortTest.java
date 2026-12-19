package cn.xiaofuge.deepseek.harness.infrastructure.adapter.skill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilesystemSkillProviderPortTest {

    @Test
    void discoversDirectoryAndSingleFileSkills(@TempDir Path temp) throws Exception {
        Path root = temp.resolve("skills");
        Files.createDirectories(root.resolve("baidu-ai-search"));
        Files.writeString(root.resolve("baidu-ai-search").resolve("SKILL.md"),
                "---\nname: baidu-ai-search\ndescription: 搜索技能\n---\n\n# 内容\n");
        Files.writeString(root.resolve("quick.md"), "# Quick\n这是单文件技能说明。\n");

        FilesystemSkillProviderPort provider = new FilesystemSkillProviderPort(List.of(root.toString()));
        var skills = provider.discover(temp.toString());

        assertEquals(2, skills.size());
        assertTrue(skills.stream().anyMatch(s -> s.name().equals("baidu-ai-search")
                && s.description().equals("搜索技能")));
        assertTrue(skills.stream().anyMatch(s -> s.name().equals("quick")
                && s.description().contains("单文件")));
    }
}
