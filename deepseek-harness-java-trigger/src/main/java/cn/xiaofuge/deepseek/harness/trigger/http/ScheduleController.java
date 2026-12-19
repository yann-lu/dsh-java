package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.dto.ScheduleCreateRequestDTO;
import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.schedule.IScheduleService;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleView;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 调度提醒接口（第 12 站，内存实现，无真实后台调度器；重启即丢）。
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/schedules")
public class ScheduleController {

    private final IScheduleService scheduleService;

    public ScheduleController(IScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    @GetMapping
    public Response<List<ScheduleView>> list(@RequestParam("sessionId") String sessionId) {
        try {
            return Response.success(scheduleService.list(sessionId));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PostMapping
    public Response<ScheduleRecord> create(@RequestBody ScheduleCreateRequestDTO request) {
        try {
            if (request == null) {
                throw new IllegalArgumentException("请求不能为空");
            }
            ScheduleRecord record;
            if (request.everySeconds() != null) {
                record = scheduleService.createEvery(request.sessionId(), request.prompt(),
                        Duration.ofSeconds(request.everySeconds()));
            } else if (request.at() != null && !request.at().isBlank()) {
                record = scheduleService.createAt(request.sessionId(), request.prompt(),
                        Instant.parse(request.at().trim()));
            } else if (request.afterSeconds() != null) {
                record = scheduleService.createAfter(request.sessionId(), request.prompt(),
                        Duration.ofSeconds(request.afterSeconds()));
            } else {
                throw new IllegalArgumentException("afterSeconds / at / everySeconds 必须提供一个");
            }
            return Response.success(record);
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @DeleteMapping("/{sessionId}/{id}")
    public Response<Map<String, Object>> delete(@PathVariable("sessionId") String sessionId,
                                                @PathVariable("id") String id) {
        try {
            boolean removed = scheduleService.delete(sessionId, id);
            if (!removed) {
                return Response.invalidArgument("提醒不存在: " + id);
            }
            return Response.success(Map.of("deleted", true, "id", id));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }
}
