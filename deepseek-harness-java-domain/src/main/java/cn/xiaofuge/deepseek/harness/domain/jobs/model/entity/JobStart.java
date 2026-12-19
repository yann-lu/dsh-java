package cn.xiaofuge.deepseek.harness.domain.jobs.model.entity;

import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobKind;
import cn.xiaofuge.deepseek.harness.domain.jobs.model.valobj.JobOutcome;

import java.util.concurrent.Callable;

/**
 * 交给 Job 注册表的启动声明：任务由调用方提供一段可执行工作。
 *
 * @author luyan
 */
public record JobStart(
        JobKind kind,
        String label,
        String ownerSessionId,
        Callable<JobOutcome> work
) {
}
