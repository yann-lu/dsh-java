# 生产化与运行边界（第 15 站）

## 认证

- 配置 `harness.auth.api-keys`（列表）后，所有 `/api/**` 请求必须携带 `X-API-Key` 或 `Authorization: Bearer <key>`。
- 列表为空时本地开发放行；`/actuator/**` 与静态资源不拦截。
- 生效配置查询 `GET /api/harness/config/effective` 对所有 Key/Password/Secret/Token/API Key 字段做脱敏（返回 `***`）。

```bash
# 启动时启用 API Key
java -jar app.jar --harness.auth.api-keys=your-key

curl -s http://localhost:8090/api/harness/console/sessions                  # 401
curl -s -H 'X-API-Key: your-key' http://localhost:8090/api/harness/console/sessions  # 200
```

## 两种启动方式

- **默认（MySQL）**：`mvn -pl deepseek-harness-java-app -am spring-boot:run` 或 `java -jar ...`，连本机 `deepseek_harness_java` 库，`schema.sql` 幂等初始化。
- **standalone（H2）**：`java -jar ... --spring.profiles.active=standalone`（`application-standalone.yml`，数据文件在 `./data/deepseek-harness-java`）。

## Docker Compose

```bash
export LLM_API_KEY='your-key'
docker compose up --build -d
curl -s http://localhost:8090/actuator/health
```

`docker-compose.yml` 同时起 MySQL 8 与 app；`LLM_BASE_URL` 默认指向宿主机网关 `host.docker.internal:3425/v1`，可覆盖。

## 本地分发包

```bash
scripts/package-local.sh --zip
cd dist/deepseek-harness-java-local
./start.sh                       # 默认 standalone（H2），可追加 --server.port=8092
```

## 可观测性

- `GET /actuator/health`、`GET /actuator/info`
- `GET /api/harness/config/effective`：脱敏后的生效配置（端口、profile、模型、沙箱、审批、扩展文件路径）
- 启动日志打印：`port` / `profile` / `model`（provider/model）/ `plugins` / 脱敏数据源地址
- SSE 15s `:keepalive` 心跳；控制台前端有空闲看门狗与停止按钮（`POST /api/agent/{agentId}/cancel`）

## 单实例边界（重要）

当前实现里以下状态都在**进程内存**中，只适合单实例本地/单机部署，多实例前必须先外置：

- `AgentRunRegistry` 的活跃 Agent 实例、会话锁与单轮执行线程
- `RuntimeApprovalBroker` 的待审批表
- `InMemoryJobRegistryRepository` / `JobRegistryService` 后台任务与线程池
- `InMemoryScheduleRepository` 调度提醒（且当前没有后台调度器驱动 `drive()`，只做 CRUD）
- `InMemoryPluginConfigStore`、`PluginRegistryService` 插件安装态、MCP/Node sidecar 进程
- 终端会话（`LocalTerminalPort` 常驻 shell 进程）
- `PluginToolRegistry` 里的插件/MCP 工具注册表

多实例部署还需解决：会话事件写锁与 seq 分配、任务状态 CAS 与执行队列、审批/取消信号跨实例投递、SSE 连接粘性（或消息总线广播）。
