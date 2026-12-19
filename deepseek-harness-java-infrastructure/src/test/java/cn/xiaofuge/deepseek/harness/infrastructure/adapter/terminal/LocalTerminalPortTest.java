package cn.xiaofuge.deepseek.harness.infrastructure.adapter.terminal;

import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSendResultVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionSnapshotVO;
import cn.xiaofuge.deepseek.harness.domain.terminal.model.valobj.TerminalSessionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalTerminalPortTest {

    @Test
    void runsCommandsAndKeepsShellStateAcrossSends(@TempDir Path cwd) {
        LocalTerminalPort port = new LocalTerminalPort(cwd.toString());
        try {
            TerminalSessionSnapshotVO opened = port.open("test-terminal", cwd.toString());
            assertEquals(TerminalSessionStatus.RUNNING, opened.status());
            assertTrue(opened.cwd().endsWith(cwd.getFileName().toString()));

            TerminalSendResultVO pwd = port.send(opened.sessionId(), "pwd", 5_000);
            assertTrue(pwd.completed());
            assertTrue(pwd.output().contains(cwd.getFileName().toString()), pwd.output());

            TerminalSendResultVO exported = port.send(opened.sessionId(), "export DSH_FLAG=kept", 5_000);
            assertTrue(exported.completed());
            TerminalSendResultVO echo = port.send(opened.sessionId(), "echo $DSH_FLAG", 5_000);
            assertTrue(echo.completed());
            assertEquals("kept", echo.output().trim());

            String read = port.read(opened.sessionId(), 8_000).content();
            assertTrue(read.contains("kept"));

            TerminalSessionSnapshotVO closed = port.close(opened.sessionId());
            assertEquals(TerminalSessionStatus.CLOSED, closed.status());
            assertThrows(IllegalStateException.class,
                    () -> port.send(opened.sessionId(), "echo again", 2_000));
        } finally {
            for (TerminalSessionSnapshotVO session : port.list()) {
                if (session.status() == TerminalSessionStatus.RUNNING) {
                    port.close(session.sessionId());
                }
            }
        }
    }

    @Test
    void rejectsMissingSessionAndMissingDirectory(@TempDir Path cwd) {
        LocalTerminalPort port = new LocalTerminalPort(cwd.toString());
        assertThrows(IllegalArgumentException.class, () -> port.read("not-exist", 100));
        assertThrows(IllegalArgumentException.class,
                () -> port.open("bad", cwd.resolve("does-not-exist").toString()));
    }
}
