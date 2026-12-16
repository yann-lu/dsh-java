# 第 09 站 · Web 控制台基线（测试台）

> 阶段：P1 平台化 · 体量：M（1–2 天） · 前置：08
> **计划调整**：原第 14 站的「Web 控制台」拆出来提前到本站——先有界面，后面每一站再把新增接口接进页面（配合第 09 站约定「每站增量接线」）；原第 14 站的认证 / 部署 / 生产化部分顺延为第 15 站。

## 这一站完成什么

把 01–08 站已经做出来的后端能力，收成一个**在浏览器里能持续测试每一站能力的控制台 v1（测试台）**：

- 对话：流式正文、思考过程、工具卡片（`step_break` / `tool_result`）、收尾
- 审批两个面：运行期审批（工具调用挂起）与提交期任务审批（任务待审批）
- 任务：提交表单 → 看状态流转（`COMPLETED` / `PENDING_APPROVAL` / `FAILED`）
- 会话：会话列表 → 消息回放 → 原始事件

它是之后所有站的「验收面板」：从第 10 站起，每站加的能力都要在这个页面里点得到。

## 前置检查

- 08 站的任务接口、06 站的运行期审批接口、07 站的控制台查询接口都可用
- 原生 HTML / CSS / JS，不引入前端构建工具（本阶段不做打包链）

## 任务清单

1. 静态资源：`app/.../resources/static/index.html`、`app.js`、`app.css`（本地文件，不引 CDN）
2. **对话区**
   - 输入 `agentId` / `cwd` / `approvalMode` + 消息，`POST /api/agent/stream` 用 `fetch + ReadableStream` 解析 SSE（`EventSource` 不支持 POST）
   - 按帧渲染：`meta` / `chunk` / `reasoning` / `step_break`（`running` / `requires_approval`）/ `tool_result` / `finish` / `done` / `error`
   - 工具卡片：调用中 → 等审批 → 结果，不同状态不同颜色
3. **审批面板（两个 Tab）**
   - 运行期审批：轮询 `GET /api/harness/approvals/pending`，列表展示工具名/摘要/参数，按钮 `ALLOW_ONCE` / `ALLOW_SESSION` / `DENY` / `CANCEL` → `POST /api/harness/approvals/{id}/resolve`
   - 提交期任务审批：轮询 `GET /api/harness/tasks/pending`，按钮「通过」→ `POST /api/harness/approvals/{sessionId}/approve`
4. **任务面板**
   - 表单：`profileCode` / `prompt` / `workspaceId` / `tools`（可勾选 `fs_read`、`fs_write`、`shell_execute`）
   - `POST /api/harness/tasks/submit` → 显示 `taskId`、`sessionId`、`status`、`enabledTools`、`content` / `error`
5. **会话回放面板**
   - `GET /api/harness/console/sessions` 列表 → 选中后 `GET .../{sessionId}/messages` 渲染气泡，`GET .../{sessionId}/events?afterSeq=` 渲染事件表
   - 支持按 `sessionId` 或 `agentId` 过滤
6. **「每站增量接线」约定**（写进 README 金规则）
   - 从第 10 站起，每站新接口必须在控制台有对应控件/面板，并在浏览器里走一遍
   - 控制台保持「面板化」：每个后续站加一个 panel 模块/区块，不推倒重写
7. 预留（留给后续站）
   - 停止/取消按钮：等 `/api/agent/{agentId}/cancel` 接口（第 11 站或第 15 站补）
   - Markdown 渲染与 XSS 防护：第 15 站本地化 `marked` + `DOMPurify`；本站先用纯文本/换行展示

## 关键接口（本站对接）

| 功能 | 接口 |
| --- | --- |
| 流式对话 | `POST /api/agent/stream` |
| 运行期审批待办/裁决 | `GET /api/harness/approvals/pending`、`POST /api/harness/approvals/{id}/resolve` |
| 任务提交 | `POST /api/harness/tasks/submit` |
| 任务待审批列表/通过 | `GET /api/harness/tasks/pending`、`POST /api/harness/approvals/{sessionId}/approve` |
| 会话列表/消息/事件 | `GET /api/harness/console/sessions`、`.../{id}/messages`、`.../{id}/events` |

## 最小实现 vs 正式实现

- **最小实现**：单页 + 四个面板（对话 / 审批 / 任务 / 会话），全局轮询刷新待办；原生 JS，无框架。
- **正式实现**：工作区侧栏、多会话历史、模型设置页、插件管理页、全量 SSE 对账、本地化 Markdown 渲染库、主题（由后续站逐个补齐）。

## 验收

启动后浏览器打开 `http://localhost:8090/`：

1. **对话**：发一句普通文本 → 看到流式 `chunk`、`finish`、`done`；发一条会触发 `shell_execute` 的消息 → 出现工具卡片，状态先 `running` 再 `requires_approval`
2. **运行期审批**：审批面板出现待办 → 点 `ALLOW_ONCE` → 对话继续出 `tool_result` 并完成；点 `DENY` → 工具卡片变红色错误
3. **任务**：
   - `profileCode=web`、无 tools 提交 → 返回 `COMPLETED` 与回复正文
   - tools 勾选 `shell_execute` 提交 → 返回 `PENDING_APPROVAL`；提交期审批 Tab 出现待办 → 点通过 → 状态 `COMPLETED`
4. **会话回放**：会话列表能看到上述会话 → 点进去能看到消息与事件

## 对照源码

- `deepseek-harness-java-app/src/main/resources/static/`（原版 `index.html` / `app.js` / `app.css` 是 207KB 的完整控制台；本站只借鉴布局与接口用法，**不复制**，从零写最小版）
- `deepseek-harness-java-trigger/src/main/java/cn/xiaofuge/deepseek/harness/trigger/service/stream/AgentStreamApi.java`
- `deepseek-harness-java-trigger/src/main/java/cn/xiaofuge/deepseek/harness/trigger/http/`

## 常见坑

- **`EventSource` 只能 GET**：流式接口是 POST，必须用 `fetch` + `ReadableStream` 手动解析 `event:` / `data:` 帧（第 03 站留下的 `static/sse.html` 有最小参考）。
- **流式阻塞时页面不能假死**：审批挂起时消息流停住，审批面板要靠轮询独立工作。
- **不引 CDN**：本地/内网/离线环境要能直接打开。
- **两个审批面别混**：运行期审批是「这一次工具调用」，提交期审批是「这条任务能不能开始」，分两个 Tab 展示。
- **别写内联巨型 JS**：按面板拆函数/区块，方便后续每站追加。

## 完成标志

- [ ] 浏览器能完成流式对话并看到工具卡片
- [ ] 运行期审批、提交期审批都能在页面上处理
- [ ] 任务提交与状态展示可用
- [ ] 会话列表 / 消息 / 事件查询可用
- [ ] 打 tag：`stage-09`
