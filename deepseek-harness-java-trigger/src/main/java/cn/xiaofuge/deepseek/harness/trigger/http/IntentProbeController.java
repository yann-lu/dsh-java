package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 独立的意图分类测试入口，不进入 Agent 会话或工具链。
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/intent-probe")
public class IntentProbeController {
    private final IntentProbeService service;

    public IntentProbeController(IntentProbeService service) {
        this.service = service;
    }

    @PostMapping
    public Response<IntentProbeResp> classify(@RequestBody IntentProbeReq request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            return Response.invalidArgument("message 不能为空");
        }
        try {
            return Response.success(service.classify(request));
        } catch (RuntimeException e) {
            return Response.internalError("意图分类模型调用失败：" + e.getMessage());
        }
    }
}
