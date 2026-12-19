package cn.xiaofuge.deepseek.harness.domain.workflow.model.valobj;

import java.util.List;
import java.util.Optional;

/**
 * 工作流元信息。
 *
 * @author luyan
 */
public record WorkflowMeta(String name, String description, Optional<String> whenToUse, List<WorkflowPhase> phases) {
    public WorkflowMeta {
        whenToUse = whenToUse == null ? Optional.empty() : whenToUse;
        phases = phases == null ? List.of() : List.copyOf(phases);
    }
}
