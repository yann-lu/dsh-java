package cn.xiaofuge.deepseek.harness.domain.tool.service;

import cn.xiaofuge.deepseek.harness.domain.tool.adapter.CompositeToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.fs.FsReadTool;
import cn.xiaofuge.deepseek.harness.domain.tool.fs.FsWriteTool;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxMode;
import cn.xiaofuge.deepseek.harness.domain.tool.sandbox.SandboxPolicy;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.DangerousCommandGuard;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.LocalShellRunner;
import cn.xiaofuge.deepseek.harness.domain.tool.shell.ShellExecuteTool;

import java.nio.file.Path;

/**
 * 为一个会话装配内置工具集。
 *
 * <p>为什么是「每个会话一份」：这些工具绑定了会话的 cwd 和沙箱策略，
 * 天生带状态，不能全局共用一个实例（见 {@link CompositeToolRegistry} 的注释）。</p>
 *
 * <p>第 06 站起，沙箱模式由这里注入工具：工具实例一旦建好就带着自己的策略，
 * 和 cwd 一样属于「会话环境」的一部分。换模式 = 重建工具，不是改一个字段。</p>
 *
 * <p>简化说明：原版这里会装配 20+ 个工具（fs/web/job/goal/schedule/skill/subagent…），
 * 本站只装最小三件套。</p>
 *
 * @author luyan
 */
public class AgentToolCatalog {

    /**
     * 建一个会话级工具目录：local 装内置工具，shared 是全局共享工具（可空）。
     */
    public ToolRegistry createRegistry(Path cwd, ToolRegistry sharedRegistry) {
        return createRegistry(cwd, sharedRegistry, SandboxMode.WORKSPACE_WRITE);
    }

    public ToolRegistry createRegistry(Path cwd, ToolRegistry sharedRegistry, SandboxMode sandboxMode) {
        SandboxPolicy sandbox = SandboxPolicy.of(cwd, sandboxMode);

        InMemoryToolRegistry local = new InMemoryToolRegistry();
        local.register(new FsReadTool(cwd));
        local.register(new FsWriteTool(cwd, sandbox));
        local.register(new ShellExecuteTool(cwd, sandbox, new LocalShellRunner(), new DangerousCommandGuard()));

        if (sharedRegistry == null) {
            return local;
        }
        return new CompositeToolRegistry(local, sharedRegistry);
    }
}
