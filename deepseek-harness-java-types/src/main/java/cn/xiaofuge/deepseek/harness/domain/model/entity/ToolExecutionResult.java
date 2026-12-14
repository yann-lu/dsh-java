package cn.xiaofuge.deepseek.harness.domain.model.entity;

import cn.xiaofuge.deepseek.harness.domain.model.valobj.ContentBlock;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;

import java.util.List;

/**
 * 一次工具执行的判别结果：成功还是失败 + 要回填给模型的内容。
 *
 * <p>原版是 sealed interface（Success / Failure 各带 meta、additionalContexts、
 * concludesTurn 等扩展位），本站压成一个 record：error + 错误码 + 内容块。
 * 失败时 error=true，回填给模型的仍然是一段普通文本，模型下一轮据此调整。
 *
 * @param error   是否失败
 * @param code    失败时的错误码，成功为 null
 * @param content 回填给模型的内容块
 *
 * @author luyan
 */
public record ToolExecutionResult(boolean error, String code, List<ContentBlock> content) {

    public ToolExecutionResult {
        content = content == null ? List.of() : List.copyOf(content);
    }

    public static ToolExecutionResult ok(String text) {
        return new ToolExecutionResult(false, null, List.of(new TextBlock(text)));
    }

    public static ToolExecutionResult fail(String text, String code) {
        return new ToolExecutionResult(true, code, List.of(new TextBlock(text)));
    }
}
