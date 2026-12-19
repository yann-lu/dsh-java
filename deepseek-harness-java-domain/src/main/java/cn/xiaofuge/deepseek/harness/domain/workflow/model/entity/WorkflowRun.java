package cn.xiaofuge.deepseek.harness.domain.workflow.model.entity;

import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowMeta;
import cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj.WorkflowResult;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 工作流运行句柄：查询结果、取消与资源释放。
 *
 * @author luyan
 */
public class WorkflowRun {

    private final String id;
    private final WorkflowMeta meta;
    private final CompletableFuture<WorkflowResult> result;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public WorkflowRun(String id, WorkflowMeta meta, CompletableFuture<WorkflowResult> result) {
        this.id = id;
        this.meta = meta;
        this.result = result;
    }

    public String id() {
        return id;
    }

    public WorkflowMeta meta() {
        return meta;
    }

    public CompletableFuture<WorkflowResult> result() {
        return result;
    }

    public void cancel(String reason) {
        if (cancelled.compareAndSet(false, true)) {
            result.complete(WorkflowResult.cancelled(0));
        }
    }

    public CompletableFuture<Void> dispose() {
        cancel("disposed");
        return result.thenRun(() -> {
        });
    }

    public boolean isCancelled() {
        return cancelled.get();
    }
}
