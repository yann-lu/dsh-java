package cn.xiaofuge.deepseek.harness.domain.workflow.service;

import cn.xiaofuge.deepseek.harness.domain.workflow.adapter.port.IWorkflowEnginePort;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowRun;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.entity.WorkflowStartRequest;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowMeta;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowResult;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowStopReason;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkflowServiceTest {

    @Test
    void cancelCompletesRunWithCancelledResult() {
        CompletableFuture<WorkflowResult> future = new CompletableFuture<>();
        IWorkflowEnginePort engine = request -> new WorkflowRun(
                "wf_1", new WorkflowMeta("test", "desc", Optional.empty(), List.of()), future);
        WorkflowService service = new WorkflowService(engine);
        WorkflowStartRequest request = WorkflowStartPolicy.adhoc("hello", "/tmp", null);

        WorkflowRun run = service.start(request);
        assertEquals("wf_1", run.id());
        service.cancel("wf_1", "user cancelled");

        assertTrue(run.isCancelled());
        assertEquals(WorkflowStopReason.CANCELLED, future.join().stopReason());
    }

    @Test
    void completedPolicyMapsSuccessAndError() {
        WorkflowResult result = WorkflowResult.completed("done", 1);
        WorkflowEventPolicy ok = WorkflowEventPolicy.completed("wf_1", result, null);
        assertEquals(WorkflowEventPolicy.Kind.DONE, ok.kind());
        assertEquals("COMPLETED", ok.status());
        assertEquals("done", ok.output());

        WorkflowEventPolicy failed = WorkflowEventPolicy.completed("wf_1", result, new IllegalStateException("boom"));
        assertEquals(WorkflowEventPolicy.Kind.ERROR, failed.kind());
        assertEquals("boom", failed.error());
    }
}
