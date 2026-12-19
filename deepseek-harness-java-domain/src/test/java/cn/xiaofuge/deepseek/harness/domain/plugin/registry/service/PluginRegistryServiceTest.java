package cn.xiaofuge.deepseek.harness.domain.plugin.registry.service;

import cn.xiaofuge.deepseek.harness.domain.plugin.registry.adapter.port.IPluginRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.plugin.registry.model.valobj.PluginInstallStatusEnumVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginRegistryServiceTest {

    @Test
    void fullLifecycleInstallActivateDisableEnableUninstall(@TempDir Path temp) throws Exception {
        Path jar = temp.resolve("sample.jar");
        Files.writeString(jar, "fake");
        FakeRuntime runtime = new FakeRuntime();
        PluginRegistryService service = new PluginRegistryService(runtime);

        var installed = service.install("sample-tools", "Sample", "1.0.0", "JAVA_NATIVE", jar.toString(), null);
        assertEquals(PluginInstallStatusEnumVO.REGISTERED, installed.status());
        assertThrows(IllegalArgumentException.class,
                () -> service.install("sample-tools", "again", "1", "JAVA_NATIVE", jar.toString(), null));

        var active = service.activate("sample-tools");
        assertEquals(PluginInstallStatusEnumVO.ACTIVE, active.status());
        assertEquals(List.of("plugin__sample-tools__weather_query"), service.toolsOf("sample-tools"));
        assertEquals(1, runtime.activations);

        // 再次 activate = 热重载：先 deactivate 再重新加载
        service.activate("sample-tools");
        assertEquals(2, runtime.activations);
        assertEquals(1, runtime.deactivations);

        var disabled = service.disable("sample-tools");
        assertEquals(PluginInstallStatusEnumVO.DISABLED, disabled.status());
        assertTrue(service.toolsOf("sample-tools").isEmpty());
        assertThrows(IllegalStateException.class, () -> service.run("sample-tools"));

        var enabled = service.enable("sample-tools");
        assertEquals(PluginInstallStatusEnumVO.ACTIVE, enabled.status());
        assertEquals("running", service.run("sample-tools"));

        var uninstalled = service.uninstall("sample-tools");
        assertEquals(PluginInstallStatusEnumVO.UNINSTALLED, uninstalled.status());
        assertTrue(service.status("sample-tools").isEmpty());
    }

    @Test
    void failedActivationMarksPluginFailed(@TempDir Path temp) throws Exception {
        Path jar = temp.resolve("broken.jar");
        Files.writeString(jar, "fake");
        FakeRuntime runtime = new FakeRuntime();
        runtime.fail = true;
        PluginRegistryService service = new PluginRegistryService(runtime);
        service.install("broken", "Broken", "1", "JAVA_NATIVE", jar.toString(), null);
        assertThrows(IllegalStateException.class, () -> service.activate("broken"));
        assertEquals(PluginInstallStatusEnumVO.FAILED, service.status("broken").orElseThrow().status());
    }

    private static final class FakeRuntime implements IPluginRuntimePort {
        int activations;
        int deactivations;
        boolean fail;

        @Override
        public ActivationResult activate(String pluginId, String runtimeType, String sourcePath, String entrypoint) {
            activations++;
            if (fail) {
                return new ActivationResult(false, "boom", List.of());
            }
            return new ActivationResult(true, "ok", List.of("plugin__" + pluginId + "__weather_query"));
        }

        @Override
        public void deactivate(String pluginId) {
            deactivations++;
        }

        @Override
        public String run(String pluginId) {
            return "running";
        }

        @Override
        public List<String> providedTools(String pluginId) {
            return activations > deactivations ? List.of("plugin__" + pluginId + "__weather_query") : new ArrayList<>();
        }
    }
}
