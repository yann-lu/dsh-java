package cn.xiaofuge.deepseek.harness.domain.tool.sandbox;

/**
 * 沙箱三档模式，由宽到严。
 *
 * <p>取值对齐原版（前端/配置里都这么写），语义只有一句：</p>
 * <ul>
 *   <li>{@link #READ_ONLY}：只读。写文件一律拒绝，shell 一律拒绝（shell 必然可能有副作用）；</li>
 *   <li>{@link #WORKSPACE_WRITE}：工作区内可写可跑，越界拒绝；</li>
 *   <li>{@link #DANGER_FULL_ACCESS}：不限制（本机开发/受信自动化时才用）。</li>
 * </ul>
 *
 * @author luyan
 */
public enum SandboxMode {

    READ_ONLY,
    WORKSPACE_WRITE,
    DANGER_FULL_ACCESS;

    /** 容错解析；不认识的值按最严的 READ_ONLY 处理（配置错不该变成放开权限）。 */
    public static SandboxMode from(String value) {
        if (value == null || value.isBlank()) {
            return WORKSPACE_WRITE;
        }
        try {
            return valueOf(value.trim().toUpperCase().replace('-', '_'));
        } catch (IllegalArgumentException ignored) {
            return READ_ONLY;
        }
    }
}
