package cn.xiaofuge.deepseek.harness.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * API Key 认证配置：{@code harness.auth.api-keys} 为空时本地放行。
 */
@ConfigurationProperties(prefix = "harness.auth")
public class AuthSettings {

    private List<String> apiKeys = new ArrayList<>();

    public List<String> getApiKeys() {
        return apiKeys;
    }

    public void setApiKeys(List<String> apiKeys) {
        this.apiKeys = apiKeys == null ? new ArrayList<>() : apiKeys;
    }
}
