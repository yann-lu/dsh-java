package cn.xiaofuge.deepseek.harness.domain.terminal;

import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;

/**
 * 终端命令服务接口。
 *
 * @author luyan
 */
public interface ITerminalCommandService {

    TerminalSessionSnapshotVO open(String name, String cwd);

    TerminalSendResultVO send(String sessionId, String command, long timeoutMs);

    TerminalSessionSnapshotVO close(String sessionId);
}
