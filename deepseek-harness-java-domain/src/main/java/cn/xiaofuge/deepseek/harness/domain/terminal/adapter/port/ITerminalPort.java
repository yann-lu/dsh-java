package cn.xiaofuge.deepseek.harness.domain.terminal.adapter.port;

import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;

import java.util.List;

/**
 * 终端会话端口：领域服务面向「一个有状态的交互式 shell 会话」的抽象。
 * <p>本机实现见基础设施层 {@code LocalTerminalPort}；将来接远程终端只需要换实现。</p>
 *
 * @author luyan
 */
public interface ITerminalPort {

    /** 打开一个终端会话。 */
    TerminalSessionSnapshotVO open(String name, String cwd);

    /** 向会话发送一条命令并等待输出（或超时）。 */
    TerminalSendResultVO send(String sessionId, String command, long timeoutMs);

    /** 读取会话最新输出（尾部 maxChars）。 */
    TerminalReadResultVO read(String sessionId, int maxChars);

    /** 关闭一个会话并终止底层进程。 */
    TerminalSessionSnapshotVO close(String sessionId);

    /** 列出当前会话。 */
    List<TerminalSessionSnapshotVO> list();
}
