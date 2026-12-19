package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import cn.xiaofuge.deepseek.harness.domain.agent.model.entity.AgentOptions;
import cn.xiaofuge.deepseek.harness.domain.agent.service.run.ReactLoopAgent;
import cn.xiaofuge.deepseek.harness.domain.llm.adapter.port.ILlmRuntimePort;
import cn.xiaofuge.deepseek.harness.domain.llm.model.valobj.GenerateOptions;
import cn.xiaofuge.deepseek.harness.domain.model.entity.Message;
import cn.xiaofuge.deepseek.harness.domain.model.entity.MessageSource;
import cn.xiaofuge.deepseek.harness.domain.model.valobj.TextBlock;
import cn.xiaofuge.deepseek.harness.domain.runtime.setting.service.AgentModelSettingResolver;
import cn.xiaofuge.deepseek.harness.domain.session.event.model.entity.SessionLog;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.InMemoryToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.adapter.ToolRegistry;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolCallExecutor;
import cn.xiaofuge.deepseek.harness.domain.tool.service.ToolLifecycleListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 协作房间服务（第 16 站，内存实现）：房间/参与者/任务/产物/房间事件。
 * <p>房间消息会指派给房间内数字人并在后台复用 ReactLoopAgent 执行，
 * 输出落成文本产物与房间事件；事件按房间内 seq 单调递增。</p>
 */
@Service
public class CollaborationService {

    private static final Logger log = LoggerFactory.getLogger(CollaborationService.class);

    private final DigitalHumanService digitalHumanService;
    private final ILlmRuntimePort llmRuntimePort;
    private final AgentModelSettingResolver modelSettingResolver;
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "collab-worker");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, Map<String, Object>> rooms = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Map<String, Object>>> participants = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> tasks = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> artifacts = new ConcurrentHashMap<>();
    private final Map<String, List<Map<String, Object>>> events = new ConcurrentHashMap<>();
    private final Map<String, Long> eventSeq = new ConcurrentHashMap<>();
    private final Map<String, Future<?>> runningFutures = new ConcurrentHashMap<>();

    public CollaborationService(DigitalHumanService digitalHumanService,
                                ILlmRuntimePort llmRuntimePort,
                                AgentModelSettingResolver modelSettingResolver) {
        this.digitalHumanService = digitalHumanService;
        this.llmRuntimePort = llmRuntimePort;
        this.modelSettingResolver = modelSettingResolver;
    }

    public Map<String, Object> createRoom(String workspaceId, String title, String objective, String orchestrationMode) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("房间标题不能为空");
        }
        String id = "room_" + shortId();
        Map<String, Object> room = new LinkedHashMap<>();
        room.put("id", id);
        room.put("workspaceId", workspaceId == null || workspaceId.isBlank() ? "default" : workspaceId);
        room.put("title", title.trim());
        room.put("objective", objective);
        room.put("orchestrationMode", orchestrationMode == null || orchestrationMode.isBlank()
                ? "MANUAL" : orchestrationMode);
        room.put("runState", "idle");
        room.put("createdAt", Instant.now().toString());
        rooms.put(id, room);
        participants.put(id, new ConcurrentHashMap<>());
        events.put(id, new CopyOnWriteArrayList<>());
        eventSeq.put(id, 0L);
        appendEvent(id, "room_created", null, null, null, Map.of("title", room.get("title")));
        return roomDetail(id);
    }

    public List<Map<String, Object>> listRooms() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> room : rooms.values()) {
            Map<String, Object> summary = new LinkedHashMap<>(room);
            summary.put("participantCount", participants.getOrDefault(String.valueOf(room.get("id")), Map.of()).size());
            list.add(summary);
        }
        list.sort((a, b) -> String.valueOf(b.get("createdAt")).compareTo(String.valueOf(a.get("createdAt"))));
        return list;
    }

    public Map<String, Object> roomDetail(String roomId) {
        Map<String, Object> room = requireRoom(roomId);
        Map<String, Object> view = new LinkedHashMap<>(room);
        List<Map<String, Object>> participantViews = new ArrayList<>();
        for (Map<String, Object> participant : participants.getOrDefault(roomId, Map.of()).values()) {
            participantViews.add(participantView(participant));
        }
        view.put("participants", participantViews);
        List<Map<String, Object>> taskViews = new ArrayList<>();
        for (Map<String, Object> task : tasks.values()) {
            if (roomId.equals(task.get("roomId"))) {
                taskViews.add(taskView(task));
            }
        }
        view.put("tasks", taskViews);
        List<Map<String, Object>> artifactViews = new ArrayList<>();
        for (Map<String, Object> artifact : artifacts.values()) {
            if (roomId.equals(artifact.get("roomId"))) {
                artifactViews.add(artifactView(artifact));
            }
        }
        view.put("artifacts", artifactViews);
        return view;
    }

    public Map<String, Object> joinRoom(String roomId, String digitalHumanId, String roomRole) {
        requireRoom(roomId);
        if (digitalHumanId == null || digitalHumanId.isBlank()) {
            throw new IllegalArgumentException("digitalHumanId 不能为空");
        }
        Map<String, Object> human = digitalHumanService.get(digitalHumanId);
        Map<String, Object> participant = new LinkedHashMap<>();
        participant.put("participantId", "part_" + shortId());
        participant.put("digitalHumanId", digitalHumanId);
        participant.put("roomRole", roomRole == null || roomRole.isBlank() ? "member" : roomRole);
        participant.put("presence", "idle");
        participant.put("activeTaskLabel", null);
        participant.put("joinedAt", Instant.now().toString());
        participant.put("displayName", human.get("displayName"));
        participant.put("avatarRef", human.get("avatarRef"));
        participants.computeIfAbsent(roomId, id -> new ConcurrentHashMap<>()).put(digitalHumanId, participant);
        appendEvent(roomId, "participant_joined", null, digitalHumanId, null,
                Map.of("displayName", String.valueOf(human.get("displayName"))));
        return roomDetail(roomId);
    }

    public Map<String, Object> leaveRoom(String roomId, String digitalHumanId) {
        requireRoom(roomId);
        participants.getOrDefault(roomId, Map.of()).remove(digitalHumanId);
        appendEvent(roomId, "participant_left", null, digitalHumanId, null, Map.of());
        return roomDetail(roomId);
    }

    public Map<String, Object> postMessage(String roomId, String content, List<String> mentions,
                                           String channelCode, String approvalMode, String cwd) {
        Map<String, Object> room = requireRoom(roomId);
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("消息内容不能为空");
        }
        Map<String, Map<String, Object>> roomParticipants = participants.getOrDefault(roomId, Map.of());
        if (roomParticipants.isEmpty()) {
            throw new IllegalArgumentException("房间还没有数字人，请先加入");
        }
        String targetHumanId;
        if (mentions != null && !mentions.isEmpty()) {
            targetHumanId = mentions.get(0);
            if (!roomParticipants.containsKey(targetHumanId)) {
                throw new IllegalArgumentException("@ 的数字人不在当前房间: " + targetHumanId);
            }
        } else {
            targetHumanId = roomParticipants.keySet().iterator().next();
        }
        Map<String, Object> human = digitalHumanService.get(targetHumanId);
        String now = Instant.now().toString();
        String taskId = "task_" + shortId();
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", taskId);
        task.put("roomId", roomId);
        task.put("parentTaskId", null);
        task.put("title", content.length() > 40 ? content.substring(0, 40) : content);
        task.put("instruction", content.trim());
        task.put("assignedTo", targetHumanId);
        task.put("requestedBy", "user");
        task.put("state", "READY");
        task.put("dependsOn", List.of());
        task.put("inputArtifacts", List.of());
        task.put("outputArtifacts", List.of());
        task.put("remoteSessionId", null);
        task.put("traceId", "trace_" + shortId());
        task.put("errorSummary", null);
        task.put("createdAt", now);
        task.put("updatedAt", now);
        tasks.put(taskId, task);

        appendEvent(roomId, "user_message", taskId, targetHumanId, null, Map.of("content", content));
        appendEvent(roomId, "task_created", taskId, targetHumanId, null,
                Map.of("title", task.get("title"), "assignedTo", targetHumanId));
        room.put("runState", "running");

        Future<?> future = executor.submit(() -> runTask(room, task, human, content, channelCode, approvalMode, cwd));
        runningFutures.put(taskId, future);
        return Map.of("accepted", true, "mode", "MANUAL", "tasks", List.of(taskView(task)));
    }

    private void runTask(Map<String, Object> room, Map<String, Object> task, Map<String, Object> human,
                         String content, String channelCode, String approvalMode, String cwd) {
        String roomId = String.valueOf(room.get("id"));
        String taskId = String.valueOf(task.get("id"));
        String humanId = String.valueOf(human.get("id"));
        try {
            task.put("state", "RUNNING");
            task.put("updatedAt", Instant.now().toString());
            appendEvent(roomId, "task_started", taskId, humanId, null, Map.of());
            String output = executeAgent(human, room, content, channelCode, cwd);
            if ("CANCELED".equals(task.get("state"))) {
                return;
            }
            String artifactId = "art_" + shortId();
            Map<String, Object> artifact = new LinkedHashMap<>();
            artifact.put("id", artifactId);
            artifact.put("roomId", roomId);
            artifact.put("taskId", taskId);
            artifact.put("producerId", humanId);
            artifact.put("kind", "text");
            artifact.put("title", "数字人回复");
            artifact.put("version", 1);
            artifact.put("content", output);
            artifact.put("traceId", task.get("traceId"));
            artifact.put("createdAt", Instant.now().toString());
            artifacts.put(artifactId, artifact);

            task.put("state", "COMPLETED");
            task.put("outputArtifacts", List.of(artifactId));
            task.put("updatedAt", Instant.now().toString());
            appendEvent(roomId, "assistant_message", taskId, humanId, null,
                    Map.of("content", output, "digitalHumanName", human.get("displayName")));
            appendEvent(roomId, "artifact_created", taskId, humanId, null,
                    Map.of("artifactId", artifactId, "title", artifact.get("title")));
            appendEvent(roomId, "task_completed", taskId, humanId, null, Map.of());
            room.put("runState", "idle");
        } catch (Exception e) {
            if (!"CANCELED".equals(task.get("state"))) {
                task.put("state", "FAILED");
                task.put("errorSummary", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                task.put("updatedAt", Instant.now().toString());
                appendEvent(roomId, "task_failed", taskId, humanId, null,
                        Map.of("error", String.valueOf(task.get("errorSummary"))));
                room.put("runState", "idle");
            }
        } finally {
            runningFutures.remove(taskId);
        }
    }

    private String executeAgent(Map<String, Object> human, Map<String, Object> room,
                                String content, String channelCode, String cwd) {
        AgentOptions options = modelSettingResolver.resolve(channelCode, null);
        String systemPrompt = "你是数字人「" + human.get("displayName") + "」。" + human.get("purpose")
                + "\n房间目标：" + room.get("objective");
        String sessionId = "collab-" + shortId();
        GenerateOptions template = new GenerateOptions(
                options.provider(), options.model(), "medium", List.of(), systemPrompt,
                null, 0.3, options.maxTokens(), null, sessionId, "collaboration",
                options.baseUrl(), options.apiKey(), options.protocol());
        SessionLog session = new SessionLog(sessionId);
        ToolRegistry registry = new InMemoryToolRegistry();
        ToolCallExecutor executor = new ToolCallExecutor(registry, session, 120_000L);
        StringBuilder output = new StringBuilder();
        ReactLoopAgent.TurnResult result = new ReactLoopAgent(llmRuntimePort).run(
                template, systemPrompt,
                List.of(Message.createUser(List.of(new TextBlock(content)), new MessageSource.UserResources())),
                session, registry, executor, output::append, text -> {
                }, ToolLifecycleListener.NOOP);
        if (result.error() != null) {
            throw new IllegalStateException(result.error());
        }
        return output.toString();
    }

    public Map<String, Object> cancelTask(String roomId, String taskId) {
        Map<String, Object> task = tasks.get(taskId);
        if (task == null) {
            throw new IllegalArgumentException("任务不存在: " + taskId);
        }
        if (List.of("COMPLETED", "FAILED", "CANCELED").contains(String.valueOf(task.get("state")))) {
            return taskView(task);
        }
        task.put("state", "CANCELED");
        task.put("updatedAt", Instant.now().toString());
        Future<?> future = runningFutures.remove(taskId);
        if (future != null) {
            future.cancel(true);
        }
        String actualRoomId = roomId == null || roomId.isBlank()
                ? String.valueOf(task.get("roomId")) : roomId;
        appendEvent(actualRoomId, "task_canceled", taskId, String.valueOf(task.get("assignedTo")), null, Map.of());
        Map<String, Object> room = rooms.get(actualRoomId);
        if (room != null) {
            room.put("runState", "idle");
        }
        return taskView(task);
    }

    public List<Map<String, Object>> listEvents(String roomId, long afterSeq) {
        requireRoom(roomId);
        List<Map<String, Object>> result = new ArrayList<>();
        long last = afterSeq;
        for (Map<String, Object> event : events.getOrDefault(roomId, List.of())) {
            long seq = ((Number) event.get("seq")).longValue();
            if (seq > last) {
                result.add(event);
            }
        }
        return result;
    }

    private void appendEvent(String roomId, String eventType, String taskId, String digitalHumanId,
                             String participantId, Map<String, Object> payload) {
        List<Map<String, Object>> list = events.computeIfAbsent(roomId, id -> new CopyOnWriteArrayList<>());
        long seq;
        synchronized (list) {
            seq = eventSeq.merge(roomId, 1L, Long::sum);
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("id", "evt_" + shortId());
            event.put("roomId", roomId);
            event.put("seq", seq);
            event.put("taskId", taskId);
            event.put("participantId", participantId);
            event.put("digitalHumanId", digitalHumanId);
            event.put("eventType", eventType);
            event.put("occurredAt", Instant.now().toString());
            event.put("visibility", "room");
            event.put("payload", payload == null ? Map.of() : payload);
            list.add(event);
        }
    }

    private Map<String, Object> requireRoom(String roomId) {
        Map<String, Object> room = rooms.get(roomId);
        if (room == null) {
            throw new IllegalArgumentException("房间不存在: " + roomId);
        }
        return room;
    }

    private Map<String, Object> participantView(Map<String, Object> participant) {
        return new LinkedHashMap<>(participant);
    }

    private Map<String, Object> taskView(Map<String, Object> task) {
        return new LinkedHashMap<>(task);
    }

    private Map<String, Object> artifactView(Map<String, Object> artifact) {
        return new LinkedHashMap<>(artifact);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
