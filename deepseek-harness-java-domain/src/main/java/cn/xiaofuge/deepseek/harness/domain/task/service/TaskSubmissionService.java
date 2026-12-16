package cn.xiaofuge.deepseek.harness.domain.task.service;

import cn.xiaofuge.deepseek.harness.domain.task.adapter.repository.ITaskRepository;
import cn.xiaofuge.deepseek.harness.domain.task.model.entity.HarnessTask;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.HarnessStatus;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.SubmitTaskCommand;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.task.model.valobj.TaskSubmissionResult;
import cn.xiaofuge.deepseek.harness.domain.tool.service.PermissionMatrix;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 任务提交：校验 → 决定启用的工具 → 提交期审批判定 → 落库 → 免审批的直接执行。
 *
 * <p>提交动作只有四步，不值得为它搭一套策略树 + 三个过滤器接口（原版的
 * 5 节点 + 3 Filter）。规则本身一条不少：</p>
 * <ul>
 *   <li>prompt / profileCode 必填（PromptNotBlankFilter / ProfileCodeFilter 的语义）；</li>
 *   <li>tools 为空用安全默认集 {@code fs_read}，非空则必须是已知内置工具（ToolSelectionFilter）；</li>
 *   <li>启用的工具命中权限矩阵（需审批）→ 状态停在 PENDING_APPROVAL，不进执行；</li>
 *   <li>否则 QUEUED 并立刻执行（本机同步模型，没有真正的后台队列）。</li>
 * </ul>
 *
 * <p><b>事务边界</b>：{@code repository.save} 内部是「任务行 + 会话行」的一个小事务；
 * 执行发生在这之后、事务外（见 {@link HarnessExecutionService} 的注释）。</p>
 *
 * @author luyan
 */
public class TaskSubmissionService {

    /** 内置工具名（与 AgentToolCatalog 注册的三个一致）。 */
    public static final List<String> BUILTIN_TOOLS = List.of("fs_read", "fs_write", "shell_execute");

    /** 不指定工具时的默认值：只给只读工具，绝不包含需审批的高危工具。 */
    public static final List<String> DEFAULT_TOOLS = List.of("fs_read");

    private final ITaskRepository repository;
    private final PermissionMatrix permissionMatrix;
    private final HarnessExecutionService executionService;

    public TaskSubmissionService(ITaskRepository repository,
                                 PermissionMatrix permissionMatrix,
                                 HarnessExecutionService executionService) {
        this.repository = repository;
        this.permissionMatrix = permissionMatrix;
        this.executionService = executionService;
    }

    public TaskSubmissionResult submit(SubmitTaskCommand command) {
        validate(command);
        List<String> tools = resolveTools(command.tools());
        String workspaceId = command.workspaceId() == null || command.workspaceId().isBlank()
                ? "default" : command.workspaceId().trim();

        // 提交期审批：启用的工具里有需审批的 → 整件事先停下等人批
        boolean needsApproval = tools.stream().anyMatch(permissionMatrix::requires);
        HarnessStatus initial = needsApproval ? HarnessStatus.PENDING_APPROVAL : HarnessStatus.QUEUED;

        HarnessTask task = new HarnessTask(
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                command.prompt(),
                tools,
                initial,
                Instant.now(),
                command.profileCode().trim(),
                workspaceId);
        repository.save(task);

        if (initial == HarnessStatus.PENDING_APPROVAL) {
            return new TaskSubmissionResult(task.taskId(), task.sessionId(), initial, tools, null, null);
        }

        // 免审批：直接入队执行（同步完成，返回时已是 COMPLETED / FAILED）
        TaskExecutionResult executed = executionService.executeSession(task.sessionId());
        return new TaskSubmissionResult(task.taskId(), task.sessionId(), executed.status(), tools,
                executed.content(), executed.error());
    }

    private static void validate(SubmitTaskCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("提交请求不能为空");
        }
        if (command.prompt() == null || command.prompt().isBlank()) {
            throw new IllegalArgumentException("prompt 不能为空");
        }
        if (command.profileCode() == null || command.profileCode().isBlank()) {
            throw new IllegalArgumentException("profileCode 不能为空");
        }
    }

    private static List<String> resolveTools(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return DEFAULT_TOOLS;
        }
        return requested.stream()
                .map(name -> name == null ? "" : name.trim())
                .peek(name -> {
                    if (!BUILTIN_TOOLS.contains(name)) {
                        throw new IllegalArgumentException(
                                "未知工具: " + name + "，可选: " + BUILTIN_TOOLS);
                    }
                })
                .distinct()
                .toList();
    }
}
