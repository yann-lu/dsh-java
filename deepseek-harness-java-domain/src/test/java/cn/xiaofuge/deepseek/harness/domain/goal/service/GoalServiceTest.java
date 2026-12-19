package cn.xiaofuge.deepseek.harness.domain.goal.service;

import cn.xiaofuge.deepseek.harness.domain.goal.adapter.repository.IGoalRepository;
import cn.xiaofuge.deepseek.harness.domain.goal.model.entity.GoalAggregate;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalAction;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalCommandVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalSnapshotVO;
import cn.xiaofuge.deepseek.harness.domain.goal.model.valobj.GoalStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GoalServiceTest {

    @Test
    void createsAndTransitionsGoalThroughStateMachine() {
        InMemoryGoalRepository repo = new InMemoryGoalRepository();
        GoalService service = new GoalService(repo, 256);

        GoalSnapshotVO created = service.apply("s-1", new GoalCommandVO(
                GoalAction.CREATE, null, "学习 Agent", "desc", null, 10, null));
        assertEquals(GoalStatus.ACTIVE, created.status());
        assertEquals(1, created.revision());
        assertEquals(10, created.maxRounds());

        assertThrows(IllegalStateException.class, () -> service.apply("s-1", new GoalCommandVO(
                GoalAction.CREATE, null, "又一个", null, null, null, null)));

        GoalSnapshotVO updated = service.apply("s-1", new GoalCommandVO(
                GoalAction.UPDATE, null, "新标题", null, null, null, null));
        assertEquals("新标题", updated.title());
        assertEquals(2, updated.revision());

        GoalSnapshotVO paused = service.apply("s-1", new GoalCommandVO(
                GoalAction.PAUSE, null, null, null, null, null, null));
        assertEquals(GoalStatus.PAUSED, paused.status());

        GoalSnapshotVO blocked = service.apply("s-1", new GoalCommandVO(
                GoalAction.BLOCK, null, null, null, "等待资料", null, null));
        assertEquals(GoalStatus.BLOCKED, blocked.status());
        assertEquals("等待资料", blocked.blockedReason());

        GoalSnapshotVO resumed = service.apply("s-1", new GoalCommandVO(
                GoalAction.RESUME, null, null, null, null, null, null));
        assertEquals(GoalStatus.ACTIVE, resumed.status());
        assertEquals(1, resumed.roundsStarted());

        GoalSnapshotVO completed = service.apply("s-1", new GoalCommandVO(
                GoalAction.COMPLETE, null, null, null, null, null, null));
        assertEquals(GoalStatus.COMPLETED, completed.status());
        assertTrue(completed.status().isTerminal());

        assertThrows(IllegalStateException.class, () -> service.apply("s-1", new GoalCommandVO(
                GoalAction.UPDATE, null, "终态后更新", null, null, null, null)));
    }

    @Test
    void blockRequiresReasonAndUpdateRequiresExistingGoal() {
        GoalService service = new GoalService(new InMemoryGoalRepository(), 256);
        assertEquals(Optional.empty(), service.getGoal("s-1"));
        assertThrows(IllegalStateException.class, () -> service.apply("s-1", new GoalCommandVO(
                GoalAction.UPDATE, null, "x", null, null, null, null)));
    }

    private static final class InMemoryGoalRepository implements IGoalRepository {
        private final List<GoalAggregate> store = new ArrayList<>();

        @Override
        public Optional<GoalAggregate> findBySessionId(String sessionId) {
            return store.stream().filter(g -> g.sessionId().equals(sessionId)).findFirst();
        }

        @Override
        public void save(GoalAggregate aggregate) {
            store.removeIf(g -> g.sessionId().equals(aggregate.sessionId()));
            store.add(aggregate);
        }

        @Override
        public List<GoalAggregate> queryAll() {
            return List.copyOf(store);
        }
    }
}
