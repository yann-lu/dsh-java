package cn.xiaofuge.deepseek.harness.trigger.http;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.domain.session.conversation.ConversationQueryService;
import cn.xiaofuge.deepseek.harness.domain.session.conversation.ConversationQueryService.EventView;
import cn.xiaofuge.deepseek.harness.domain.session.conversation.ConversationQueryService.SessionSummary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 控制台只读查询：会话列表、某会话的消息、某会话的原始事件（第 07 站）。
 *
 * <p>只读、不做鉴权（本机单用户阶段）；第 14 站的控制台会在此基础上加鉴权与分页。</p>
 *
 * @author luyan
 */
@RestController
@RequestMapping("/api/harness/console")
public class HarnessConsoleController {

    private final ConversationQueryService queryService;

    public HarnessConsoleController(ConversationQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/sessions")
    public Response<List<SessionSummary>> sessions(
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Response.success(queryService.listSessions(limit));
    }

    @GetMapping("/sessions/{sessionId}/messages")
    public Response<List<Map<String, Object>>> messages(@PathVariable("sessionId") String sessionId) {
        return Response.success(queryService.messages(sessionId));
    }

    @GetMapping("/sessions/{sessionId}/events")
    public Response<List<EventView>> events(
            @PathVariable("sessionId") String sessionId,
            @RequestParam(value = "afterSeq", defaultValue = "0") long afterSeq) {
        return Response.success(queryService.events(sessionId, afterSeq));
    }
}
