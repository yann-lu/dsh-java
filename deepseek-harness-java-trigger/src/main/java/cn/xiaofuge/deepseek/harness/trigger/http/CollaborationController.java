package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman.CollaborationService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cn.xiaofuge.deepseek.harness.api.response.Response;

import java.util.List;
import java.util.Map;

/**
 * 协作房间接口（第 16 站）：房间、参与者、消息派发、任务取消与房间事件。
 */
@RestController
@RequestMapping({"/api/collaboration", "/api/harness/collaboration"})
public class CollaborationController {

    private final CollaborationService collaborationService;

    public CollaborationController(CollaborationService collaborationService) {
        this.collaborationService = collaborationService;
    }

    @GetMapping("/rooms")
    public Response<List<Map<String, Object>>> listRooms() {
        try {
            return Response.success(collaborationService.listRooms());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/rooms")
    public Response<Map<String, Object>> createRoom(@RequestBody Map<String, Object> body) {
        try {
            return Response.success(collaborationService.createRoom(
                    text(body.get("workspaceId")), text(body.get("title")),
                    text(body.get("objective")), text(body.get("orchestrationMode"))));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @GetMapping("/rooms/{roomId}")
    public Response<Map<String, Object>> roomDetail(@PathVariable("roomId") String roomId) {
        try {
            return Response.success(collaborationService.roomDetail(roomId));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @PostMapping("/rooms/{roomId}/participants")
    public Response<Map<String, Object>> joinRoom(@PathVariable("roomId") String roomId,
                                                  @RequestBody Map<String, Object> body) {
        try {
            return Response.success(collaborationService.joinRoom(
                    roomId, text(body.get("digitalHumanId")), text(body.get("roomRole"))));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @DeleteMapping("/rooms/{roomId}/participants/{digitalHumanId}")
    public Response<Map<String, Object>> leaveRoom(@PathVariable("roomId") String roomId,
                                                   @PathVariable("digitalHumanId") String digitalHumanId) {
        try {
            return Response.success(collaborationService.leaveRoom(roomId, digitalHumanId));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @PostMapping("/rooms/{roomId}/messages")
    @SuppressWarnings("unchecked")
    public Response<Map<String, Object>> postMessage(@PathVariable("roomId") String roomId,
                                                     @RequestBody Map<String, Object> body) {
        try {
            List<String> mentions = body.get("mentions") instanceof List<?> list
                    ? list.stream().filter(String.class::isInstance).map(String.class::cast).toList()
                    : List.of();
            return Response.success(collaborationService.postMessage(
                    roomId, text(body.get("content")), mentions,
                    text(body.get("channelCode")), text(body.get("approvalMode")), text(body.get("cwd"))));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping("/tasks/{taskId}/cancel")
    public Response<Map<String, Object>> cancelTask(@PathVariable("taskId") String taskId,
                                                    @RequestBody(required = false) Map<String, Object> body) {
        try {
            String roomId = body != null && body.get("roomId") instanceof String value ? value : "";
            return Response.success(collaborationService.cancelTask(roomId, taskId));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @GetMapping("/rooms/{roomId}/events")
    public Response<List<Map<String, Object>>> listEvents(@PathVariable("roomId") String roomId,
                                                          @RequestParam(value = "afterSeq", defaultValue = "0") long afterSeq) {
        try {
            return Response.success(collaborationService.listEvents(roomId, afterSeq));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    private String text(Object value) {
        return value instanceof String string && !string.isBlank() ? string.trim() : null;
    }
}
