package cn.xiaofuge.deepseek.harness.trigger.service.workspace;

import cn.xiaofuge.deepseek.harness.api.dto.CreateWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.RenameWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.ReorderWorkspaceRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.WorkspaceEntryResponseDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceRegistryServiceTest {

    @Test
    void createsListsRenamesReordersAndDeletesWorkspaces(@TempDir Path temp) throws Exception {
        Path root = temp.resolve("workspaces");
        WorkspaceRegistryService service = new WorkspaceRegistryService("", root.toString());

        Path custom = temp.resolve("learn-10");
        service.createWorkspace(new CreateWorkspaceRequestDTO("learn-10", custom.toString()));
        service.createWorkspace(new CreateWorkspaceRequestDTO("beta", null));

        List<WorkspaceEntryResponseDTO> list = service.listWorkspaces();
        assertEquals(List.of("learn-10", "beta"), list.stream().map(WorkspaceEntryResponseDTO::name).toList());
        assertTrue(Files.isDirectory(custom));
        assertTrue(Files.isDirectory(root.resolve("beta")));

        service.reorderWorkspaces(new ReorderWorkspaceRequestDTO(List.of("beta", "learn-10")));
        assertEquals(List.of("beta", "learn-10"),
                service.listWorkspaces().stream().map(WorkspaceEntryResponseDTO::name).toList());

        service.renameWorkspace("beta", new RenameWorkspaceRequestDTO("beta2"));
        assertTrue(Files.isDirectory(root.resolve("beta2")));
        assertFalse(Files.exists(root.resolve("beta")));

        service.deleteWorkspace("learn-10");
        assertFalse(Files.exists(custom));
        assertEquals(List.of("beta2"),
                service.listWorkspaces().stream().map(WorkspaceEntryResponseDTO::name).toList());
    }

    @Test
    void validateCwdAllowsWorkspaceAndRejectsOutsideOrSymlinkEscape(@TempDir Path temp) throws Exception {
        Path root = temp.resolve("workspaces");
        Path workspace = temp.resolve("learn-10");
        Path outside = temp.resolve("outside");
        Files.createDirectories(outside);
        WorkspaceRegistryService service = new WorkspaceRegistryService("", root.toString());
        service.createWorkspace(new CreateWorkspaceRequestDTO("learn-10", workspace.toString()));

        assertEquals(workspace.toRealPath().toString(),
                service.validateCwd(workspace.resolve(".").toString()));

        IllegalArgumentException escape = assertThrows(IllegalArgumentException.class,
                () -> service.validateCwd(outside.toString()));
        assertTrue(escape.getMessage().contains("越界"));

        Path link = workspace.resolve("link-outside");
        Files.createSymbolicLink(link, outside);
        assertThrows(IllegalArgumentException.class, () -> service.validateCwd(link.toString()));

        assertThrows(IllegalArgumentException.class,
                () -> service.validateCwd(workspace.resolve("missing").toString()));
        assertThrows(IllegalArgumentException.class,
                () -> service.createWorkspace(new CreateWorkspaceRequestDTO(" ", null)));
    }

    @Test
    void configuredWorkspacesAreListedUnderRoot(@TempDir Path temp) throws Exception {
        Path root = temp.resolve("root");
        WorkspaceRegistryService service = new WorkspaceRegistryService("alpha, beta", root.toString());
        List<WorkspaceEntryResponseDTO> list = service.listWorkspaces();
        assertTrue(list.stream().anyMatch(entry -> entry.name().equals("alpha")));
        assertTrue(list.stream().anyMatch(entry -> entry.name().equals("beta")));
    }
}
