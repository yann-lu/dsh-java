package cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj;

import java.util.Optional;

/**
 * 工作流阶段定义。
 *
 * @author luyan
 */
public record WorkflowPhase(
        String title,
        Optional<String> detail,
        Optional<String> provider,
        Optional<String> model
) {
}
