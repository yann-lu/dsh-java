package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 远端端点凭据注册表：只存内存引用，不写日志、不返回明文；重启即丢。
 */
@Component
public class RemoteEndpointCredentialRegistry {

    private final Map<String, String> tokenByHumanId = new ConcurrentHashMap<>();

    public void remember(String digitalHumanId, String token) {
        if (digitalHumanId != null && token != null && !token.isBlank()) {
            tokenByHumanId.put(digitalHumanId, token.trim());
        }
    }

    public String tokenFor(String digitalHumanId) {
        return digitalHumanId == null ? null : tokenByHumanId.get(digitalHumanId);
    }

    public void forget(String digitalHumanId) {
        if (digitalHumanId != null) {
            tokenByHumanId.remove(digitalHumanId);
        }
    }
}
