# 第 15 站 · 生产化与可观测性

> 阶段：P3 扩展与交付 · 体量：M（1–2 天） · 前置：09–14
> **计划调整**：原第 14 站拆成两半——控制台基线已前移到第 09 站；这里保留原来的认证 / 部署 / 可观测性 / 安全收口，以及控制台的最后打磨。

## 这一站完成什么

把已经能用的系统变成「能交付、能运维」的系统：

- API Key 认证（`X-API-Key` / `Authorization: Bearer`）
- standalone（H2）/ MySQL 两种启动方式 + Docker Compose
- 健康检查与基础可观测性（`/actuator/health`、`/actuator/info`、脱敏的生效配置）
- 本地分发（`package-local.sh --zip`）
- 控制台收尾：本地化 Markdown 渲染 + XSS 防护、停止运行按钮、SSE 空闲看门狗

## 前置检查

- 第 09 站控制台基线可用，且第 10–14 站的新接口都已接进控制台
- 08 站任务/审批、各站业务接口稳定
- 了解原生 JS、SSE、Docker

## 任务清单

1. 认证：
   - `ApiKeyAuthInterceptor`：`X-API-Key` 或 `Authorization: Bearer`
   - `WebMvcConfig` 注册拦截器
   - 静态资源与 `/actuator` 放行
   - `harness.auth.api-keys` 为空时本地放行
2. 部署：
   - 默认 MySQL profile
   - `standalone` H2 profile
   - `Dockerfile` + `docker-compose.yml`
   - `scripts/package-local.sh --zip`
3. 可观测性：
   - `/actuator/health`、`/actuator/info`
   - `GET /api/harness/config/effective`（Key/Password/Secret/Token 脱敏）
   - 启动日志打印端口、profile、模型、插件
4. 控制台收尾：
   - 本地化 `marked`、`DOMPurify`、`highlight.js`，Markdown 渲染必须过 DOMPurify
   - 停止按钮 → `POST /api/agent/{agentId}/cancel`（若前面站未补此接口，本站补上）
   - SSE 断流/空闲看门狗与 REST 对账
5. 安全与性能边界：
   - XSS：Markdown 必须过 DOMPurify
   - API Key 不回显（日志、错误响应、生效配置都要脱敏）
   - SSE 心跳与超时
   - 高并发边界：`AgentRunRegistry` 内存状态与单实例限制写进文档

## 关键接口 / 类

| 类 / 文件 | 职责 |
| --- | --- |
| `ApiKeyAuthInterceptor` | API Key 认证 |
| `WebMvcConfig` | 拦截器注册 |
| `Dockerfile` / `docker-compose.yml` | 部署 |
| `scripts/package-local.sh` | 本地分发包 |
| `static/app.js`（Markdown 渲染、停止按钮） | 控制台收尾 |

## 最小实现 vs 正式实现

- **最小实现**：API Key 拦截 + H2/MySQL 两套 profile + Dockerfile + 脱敏配置查询 + 控制台 Markdown 本地化。
- **正式实现**：zip 分发包、完整可观测性、多实例部署文档。

## 验收

### 1. 认证

```bash
# 配置 harness.auth.api-keys 后
curl -s http://localhost:8090/api/harness/console/sessions
# 401

curl -s -H 'X-API-Key: your-key' http://localhost:8090/api/harness/console/sessions
# 200
```

### 2. Docker

```bash
export LLM_API_KEY='your-key'
docker compose up --build -d
curl -s http://localhost:8090/actuator/health
```

### 3. 本地分发包

```bash
scripts/package-local.sh --zip
cd dist/deepseek-harness-java-local
./start.sh
```

### 4. 控制台收尾

浏览器里 Markdown 正常渲染、停止按钮能取消本轮、断流后页面能恢复。

## 对照源码

- `deepseek-harness-java-app/src/main/resources/static/`
- `deepseek-harness-java-trigger/src/main/java/cn/xiaofuge/deepseek/harness/trigger/filter/`
- `deepseek-harness-java-trigger/src/main/java/cn/xiaofuge/deepseek/harness/trigger/service/stream/`
- `Dockerfile`、`docker-compose.yml`
- `scripts/package-local.sh`
- `docs/dev-ops/`

## 常见坑

- **SSE 空闲断流**：15s 心跳必须有；前端也要有看门狗。
- **Markdown XSS**：`marked` 输出必须过 `DOMPurify`。
- **API Key 泄漏**：日志、错误响应、配置查询都要脱敏。
- **H2 与 MySQL 差异**：`schema.sql` 尽量标准 SQL；H2 用 `MODE=MySQL`。
- **单实例边界**：控制台功能完整不等于可水平扩展；多实例要先解决 Agent 内存状态与任务锁。

## 完成标志

- [ ] API Key 认证生效且脱敏正确
- [ ] Docker Compose 能启动
- [ ] `package-local.sh --zip` 能产出可运行包
- [ ] 控制台 Markdown 渲染安全、停止按钮可用
- [ ] 打 tag：`stage-15`
