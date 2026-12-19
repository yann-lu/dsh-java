package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.StartWorkflowRequestDTO;
import cn.xiaofuge.deepseek.harness.api.dto.WorkflowEventResponseDTO;
import cn.xiaofuge.deepseek.harness.api.dto.WorkflowStartResponseDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.workflow.IWorkflowService;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowRun;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowMeta;
import cn.xiaofuge.deepseek.harness.domain.workflow.service.WorkflowEventPolicy;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Optional;

/**
 * 工作流接口（第 12 站）：启动、SSE 流式终态事件、取消。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/workflow")
public class WorkflowController {

    private final IWorkflowService workflowService;

    public WorkflowController(IWorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping("/start")
    public Response<WorkflowStartResponseDTO> start(@RequestBody StartWorkflowRequestDTO request) {
        try {
            WorkflowRun run = workflowService.start(toStartRequest(request));
            return Response.success(new WorkflowStartResponseDTO(run.id(), "RUNNING"));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody StartWorkflowRequestDTO request) {
        SseEmitter emitter = new SseEmitter(0L);
        WorkflowRun run;
        try {
            run = workflowService.start(toStartRequest(request));
        } catch (IllegalArgumentException e) {
            emitter.completeWithError(e);
            return emitter;
        }
        try {
            emitter.send(SseEmitter.event().name("workflow_start")
                    .data(new WorkflowStartResponseDTO(run.id(), "RUNNING")));
        } catch (Exception ignored) {
            // 客户端提前断开时仍继续等待结果，发送失败由 complete 收尾
        }
        run.result().whenComplete((result, error) -> {
            WorkflowEventPolicy policy = WorkflowEventPolicy.completed(run.id(), result, error);
            try {
                emitter.send(SseEmitter.event().name("workflow_done")
                        .data(new WorkflowEventResponseDTO(
                                policy.runId(), policy.kind().name(), policy.status(),
                                policy.output(), policy.error())));
            } catch (Exception ignored) {
                // 连接已断开
            }
            emitter.complete();
        });
        return emitter;
    }

    @PostMapping("/{runId}/cancel")
    public Response<Void> cancel(@PathVariable("runId") String runId,
                                 @RequestParam(value = "reason", required = false) String reason) {
        try {
            workflowService.cancel(runId, reason);
            return Response.success(null);
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    private static WorkflowStartRequest toStartRequest(StartWorkflowRequestDTO request) {
        if (request == null) {
            throw new IllegalArgumentException("请求不能为空");
        }
        String prompt = request.prompt() != null && !request.prompt().isBlank()
                ? request.prompt() : request.script();
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("prompt 或 script 不能为空");
        }
        WorkflowMeta meta = new WorkflowMeta(
                request.name() == null || request.name().isBlank() ? "adhoc-workflow" : request.name(),
                "Ad-hoc prompt workflow",
                Optional.of("一次性提示词工作流"),
                List.of());
        return new WorkflowStartRequest(
                prompt, meta, Optional.ofNullable(request.args()),
                Optional.empty(), Optional.empty(), null, request.parentCwd());
    }
}
