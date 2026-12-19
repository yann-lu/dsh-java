package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman.DigitalHumanService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 数字人目录接口（第 16 站）：身份 + 端点管理、Agent Card 探测、健康检查。
 */
@RestController
@RequestMapping({"/api/digital-humans", "/api/harness/digital-humans"})
public class DigitalHumanController {

    private final DigitalHumanService digitalHumanService;

    public DigitalHumanController(DigitalHumanService digitalHumanService) {
        this.digitalHumanService = digitalHumanService;
    }

    @GetMapping
    public Response<List<Map<String, Object>>> list() {
        return Response.success(digitalHumanService.list());
    }

    @GetMapping("/{id}")
    public Response<Map<String, Object>> get(@PathVariable("id") String id) {
        try {
            return Response.success(digitalHumanService.get(id));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @PostMapping
    public Response<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        try {
            return Response.success(digitalHumanService.create(body));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        } catch (RuntimeException e) {
            return Response.internalError(e.getMessage());
        }
    }

    @PutMapping("/{id}")
    public Response<Map<String, Object>> update(@PathVariable("id") String id,
                                                @RequestBody Map<String, Object> body) {
        try {
            return Response.success(digitalHumanService.update(id, body));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    public Response<Void> delete(@PathVariable("id") String id) {
        digitalHumanService.delete(id);
        return Response.success(null);
    }

    @PostMapping("/discover")
    public Response<Map<String, Object>> discover(@RequestBody Map<String, Object> body) {
        return Response.success(digitalHumanService.discover(body));
    }

    @PostMapping("/{id}/health-check")
    public Response<Map<String, Object>> healthCheck(@PathVariable("id") String id,
                                                     @RequestBody(required = false) Map<String, Object> body) {
        try {
            String token = body != null && body.get("token") instanceof String value ? value : null;
            return Response.success(digitalHumanService.healthCheck(id, token));
        } catch (IllegalArgumentException e) {
            return Response.invalidArgument(e.getMessage());
        }
    }
}
