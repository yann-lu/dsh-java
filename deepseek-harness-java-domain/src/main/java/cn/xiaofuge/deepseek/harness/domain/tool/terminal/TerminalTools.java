package cn.xiaofuge.deepseek.harness.domain.tool.terminal;

import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolDefinition;
import cn.xiaofuge.deepseek.harness.domain.model.entity.ToolExecutionResult;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 持久终端会话工具组：terminal_open / send / read / close / list。
 * <p>
 * 与一次性 {@code shell_execute} 的差别：终端会话跨工具调用保持进程与环境
 * （cd、export 等持久生效），适合交互式、多步命令。
 *
 * @author luyan
 */
public final class TerminalTools {

    private TerminalTools() {
    }

    private abstract static class Base implements ToolDefinition {

        protected final ITerminalPort port;

        protected Base(ITerminalPort port) {
            this.port = port;
        }

        @SuppressWarnings("unchecked")
        protected static Map<String, Object> argMap(Object args) {
            return args instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        }

        protected static String stringVal(Map<String, Object> args, String key) {
            Object value = args.get(key);
            return value == null ? "" : String.valueOf(value).trim();
        }

        protected static long longVal(Map<String, Object> args, String key, long defaultValue) {
            Object value = args.get(key);
            if (value instanceof Number number) {
                return number.longValue();
            }
            if (value != null && !String.valueOf(value).isBlank()) {
                try {
                    return Long.parseLong(String.valueOf(value).trim());
                } catch (NumberFormatException ignored) {
                    return defaultValue;
                }
            }
            return defaultValue;
        }

        protected static String snapshotLine(TerminalSessionSnapshotVO s) {
            return "- " + s.sessionId() + " [" + s.status() + "] " + s.name()
                    + " cwd=" + s.cwd() + " outputChars=" + s.outputChars();
        }

        protected static Path realPath(Path path) {
            try {
                return path.toRealPath();
            } catch (IOException e) {
                return path.toAbsolutePath().normalize();
            }
        }
    }

    /** terminal_open：开启持久终端会话。 */
    public static final class Open extends Base {

        private final Path allowedRoot;

        public Open(ITerminalPort port) {
            this(port, null);
        }

        public Open(ITerminalPort port, Path allowedRoot) {
            super(port);
            this.allowedRoot = allowedRoot == null ? null : allowedRoot.toAbsolutePath().normalize();
        }

        @Override
        public String name() {
            return "terminal_open";
        }

        @Override
        public String description() {
            return "打开一个持久终端会话（交互式 shell）。cd、export 等状态在后续 terminal_send 中持续生效。"
                    + "返回 session_id 供 terminal_send/read/close 使用。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "name", Map.of("type", "string", "description", "可选会话名称"),
                            "cwd", Map.of("type", "string", "description", "可选工作目录")));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> argMap = argMap(args);
            String name = stringVal(argMap, "name");
            String cwd = stringVal(argMap, "cwd");
            String effectiveCwd = null;
            if (allowedRoot != null) {
                Path target = cwd.isEmpty()
                        ? allowedRoot
                        : (Path.of(cwd).isAbsolute() ? Path.of(cwd) : allowedRoot.resolve(cwd)).normalize();
                if (!realPath(target).startsWith(realPath(allowedRoot))) {
                    return ToolExecutionResult.fail(
                            "cwd 越界：终端工作目录必须位于会话工作目录 " + allowedRoot + " 内", "SANDBOX_DENIED");
                }
                effectiveCwd = target.toString();
            } else if (!cwd.isEmpty()) {
                effectiveCwd = cwd;
            }
            try {
                TerminalSessionSnapshotVO snapshot = port.open(name, effectiveCwd);
                return ToolExecutionResult.ok("已打开终端会话 " + snapshot.sessionId()
                        + " [" + snapshot.status() + "] cwd=" + snapshot.cwd()
                        + "\n用 terminal_send(session_id=\"" + snapshot.sessionId() + "\", command=...) 执行命令。");
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("terminal_open 失败: " + e.getMessage(), "TERMINAL_OPEN_FAILED");
            }
        }
    }

    /** terminal_send：向会话发送命令并等待输出。 */
    public static final class Send extends Base {

        public Send(ITerminalPort port) {
            super(port);
        }

        @Override
        public String name() {
            return "terminal_send";
        }

        @Override
        public String description() {
            return "向指定终端会话发送一条命令并等待输出（或超时）。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "session_id", Map.of("type", "string", "description", "终端会话 id"),
                            "command", Map.of("type", "string", "description", "要执行的命令"),
                            "timeout_ms", Map.of("type", "integer", "description", "可选等待超时，默认 120s")),
                    "required", List.of("session_id", "command"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> argMap = argMap(args);
            String sessionId = stringVal(argMap, "session_id");
            String command = stringVal(argMap, "command");
            if (sessionId.isEmpty() || command.isEmpty()) {
                return ToolExecutionResult.fail("session_id 和 command 必填", "MISSING_PARAM");
            }
            long timeoutMs = longVal(argMap, "timeout_ms", 0);
            try {
                TerminalSendResultVO result = port.send(sessionId, command, timeoutMs);
                String header = "session " + result.sessionId() + " [" + result.status() + "]"
                        + " completed=" + result.completed()
                        + " durationMs=" + result.durationMs()
                        + (result.exitCode() != null ? " exitCode=" + result.exitCode() : "");
                return ToolExecutionResult.ok(header + "\n" + result.output());
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("terminal_send 失败: " + e.getMessage(), "TERMINAL_SEND_FAILED");
            }
        }
    }

    /** terminal_read：读取会话尾部输出。 */
    public static final class Read extends Base {

        public Read(ITerminalPort port) {
            super(port);
        }

        @Override
        public String name() {
            return "terminal_read";
        }

        @Override
        public String description() {
            return "读取终端会话的最新输出（不发命令）。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "session_id", Map.of("type", "string", "description", "终端会话 id"),
                            "max_chars", Map.of("type", "integer", "description", "最多读取字符数，默认 8000")),
                    "required", List.of("session_id"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> argMap = argMap(args);
            String sessionId = stringVal(argMap, "session_id");
            if (sessionId.isEmpty()) {
                return ToolExecutionResult.fail("session_id 必填", "MISSING_PARAM");
            }
            int maxChars = (int) longVal(argMap, "max_chars", 8_000);
            try {
                TerminalReadResultVO result = port.read(sessionId, maxChars);
                return ToolExecutionResult.ok("session " + result.sessionId() + " [" + result.status() + "]"
                        + " truncated=" + result.truncated() + "\n" + result.content());
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("terminal_read 失败: " + e.getMessage(), "TERMINAL_READ_FAILED");
            }
        }
    }

    /** terminal_close：关闭会话并终止进程。 */
    public static final class Close extends Base {

        public Close(ITerminalPort port) {
            super(port);
        }

        @Override
        public String name() {
            return "terminal_close";
        }

        @Override
        public String description() {
            return "关闭一个终端会话并终止其进程。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false,
                    "properties", Map.of(
                            "session_id", Map.of("type", "string", "description", "终端会话 id")),
                    "required", List.of("session_id"));
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            Map<String, Object> argMap = argMap(args);
            String sessionId = stringVal(argMap, "session_id");
            if (sessionId.isEmpty()) {
                return ToolExecutionResult.fail("session_id 必填", "MISSING_PARAM");
            }
            try {
                TerminalSessionSnapshotVO snapshot = port.close(sessionId);
                return ToolExecutionResult.ok("已关闭终端会话 " + snapshotLine(snapshot));
            } catch (RuntimeException e) {
                return ToolExecutionResult.fail("terminal_close 失败: " + e.getMessage(), "TERMINAL_CLOSE_FAILED");
            }
        }
    }

    /** terminal_list：列出全部终端会话。 */
    public static final class ListSessions extends Base {

        public ListSessions(ITerminalPort port) {
            super(port);
        }

        @Override
        public String name() {
            return "terminal_list";
        }

        @Override
        public String description() {
            return "列出当前所有终端会话及其状态。";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
        }

        @Override
        public ToolExecutionResult execute(Map<String, Object> args) {
            List<TerminalSessionSnapshotVO> sessions = port.list();
            if (sessions.isEmpty()) {
                return ToolExecutionResult.ok("没有终端会话。");
            }
            StringBuilder sb = new StringBuilder();
            for (TerminalSessionSnapshotVO session : sessions) {
                sb.append(snapshotLine(session)).append('\n');
            }
            return ToolExecutionResult.ok(sb.toString().trim());
        }
    }
}
