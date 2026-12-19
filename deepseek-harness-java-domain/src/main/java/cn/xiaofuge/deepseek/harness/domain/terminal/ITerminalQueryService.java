package cn.xiaofuge.deepseek.harness.domain.terminal;

import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalReadResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;

import java.util.List;

/**
 * 终端查询服务接口。
 *
 * @author luyan
 */
public interface ITerminalQueryService {

    TerminalReadResultVO read(String sessionId, int maxChars);

    List<TerminalSessionSnapshotVO> list();
}
