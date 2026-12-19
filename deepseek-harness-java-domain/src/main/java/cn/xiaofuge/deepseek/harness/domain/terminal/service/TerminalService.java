package cn.xiaofuge.deepseek.harness.domain.terminal.service;

import cn.xiaofuge.deepseek.harness.domain.terminal.ITerminalCommandService;
import cn.xiaofuge.deepseek.harness.domain.terminal.ITerminalQueryService;
import cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port.ITerminalPort;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;

import java.util.List;

/**
 * 终端领域服务：入口校验后委托 {@link ITerminalPort}。
 *
 * @author luyan
 */
public class TerminalService implements ITerminalCommandService, ITerminalQueryService {

    private static final long DEFAULT_TIMEOUT_MS = 120_000L;
    private static final int DEFAULT_READ_CHARS = 8_000;

    private final ITerminalPort terminalPort;

    public TerminalService(ITerminalPort terminalPort) {
        this.terminalPort = terminalPort;
    }

    @Override
    public TerminalSessionSnapshotVO open(String name, String cwd) {
        return terminalPort.open(name, cwd);
    }

    @Override
    public TerminalSendResultVO send(String sessionId, String command, long timeoutMs) {
        validateSessionId(sessionId);
        validateCommand(command);
        long effectiveTimeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        return terminalPort.send(sessionId, command, effectiveTimeout);
    }

    @Override
    public TerminalSessionSnapshotVO close(String sessionId) {
        validateSessionId(sessionId);
        return terminalPort.close(sessionId);
    }

    @Override
    public TerminalReadResultVO read(String sessionId, int maxChars) {
        validateSessionId(sessionId);
        int limit = maxChars > 0 ? maxChars : DEFAULT_READ_CHARS;
        return terminalPort.read(sessionId, limit);
    }

    @Override
    public List<TerminalSessionSnapshotVO> list() {
        return terminalPort.list();
    }

    private static void validateSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId 不能为空");
        }
    }

    private static void validateCommand(String command) {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("command 不能为空");
        }
    }
}
