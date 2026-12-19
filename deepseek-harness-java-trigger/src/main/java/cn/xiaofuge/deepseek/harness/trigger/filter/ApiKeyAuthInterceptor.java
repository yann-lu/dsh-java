package cn.xiaofuge.deepseek.harness.trigger.filter;

import cn.xiaofuge.deepseek.harness.api.response.Response;
import cn.xiaofuge.deepseek.harness.infrastructure.config.AuthSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * API Key 认证拦截器：支持 X-API-Key 或 Authorization: Bearer；keys 为空时本地放行。
 */
@Component
public class ApiKeyAuthInterceptor implements HandlerInterceptor {

    private final AuthSettings authSettings;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthInterceptor(AuthSettings authSettings, ObjectMapper objectMapper) {
        this.authSettings = authSettings;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        List<String> keys = authSettings.getApiKeys().stream()
                .filter(k -> k != null && !k.isBlank()).toList();
        if (keys.isEmpty()) {
            return true;
        }
        String presented = extractKey(request);
        if (presented != null && keys.stream().anyMatch(key -> constantEquals(key, presented))) {
            return true;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(
                Response.fail("40100", "未授权：请通过 X-API-Key 或 Authorization: Bearer 提供有效的 API Key")));
        return false;
    }

    private static String extractKey(HttpServletRequest request) {
        String apiKey = request.getHeader("X-API-Key");
        if (apiKey != null && !apiKey.isBlank()) {
            return apiKey.trim();
        }
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authorization.substring(7).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    private static boolean constantEquals(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
