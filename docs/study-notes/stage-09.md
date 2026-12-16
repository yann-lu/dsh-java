# 第 09 站 · Web 控制台基线（测试台）

> 状态：**已实现并验收通过**（2026-12-16）  前置：第 08 站（tag `stage-08`）
> 计划调整：原第 14 站拆出控制台前移至此；后续每站把新接口接进同一页面。

---

## 一、这一站解决什么

01–08 站的能力此前只能靠 curl 验收。本站把已有接口收成一个**浏览器里能持续测试的控制台 v1**：

- 对话（SSE 流式 + 工具卡片）
- 审批（运行期审批 + 提交期任务审批）
- 任务提交
- 会话回放

按 README 新金规则 6：**从本站起，每站新接口都必须接进这个页面并在浏览器验收**；页面按面板分区，
后续只加不改。

## 二、文件与结构

| 文件 | 内容 |
| --- | --- |
| `app/.../static/index.html` | 单页骨架：顶栏（agentId/cwd/approvalMode）+ 左对话 + 右三个 Tab 面板 |
| `app/.../static/app.css` | 样式（无框架、无 CDN） |
| `app/.../static/app.js` | 四个功能区，全部原生 JS；所有服务端文本用 `textContent` 写入（先避免 XSS，Markdown 渲染留给第 15 站） |

旧的 `sse.html` / `debug.html`（03 站留下的单点测试页）保留不动，常用来对比最小 SSE 实现。

## 三、四个功能区怎么接

| 区 | 接口 | 关键处理 |
| --- | --- | --- |
| 对话 | `POST /api/agent/stream` | `fetch` + `ReadableStream` 解析 SSE（`EventSource` 不支持 POST）；按 `event:` 分派 `meta/chunk/reasoning/step_break/tool_result/finish/done/error`；工具卡片按 `callId` 合并「调用中 → 等待审批 → 成功/失败」 |
| 审批 | 运行期：`GET /api/harness/approvals/pending` + `POST .../{approvalId}/resolve`；提交期：`GET /api/harness/tasks/pending` + `POST /api/harness/approvals/{sessionId}/approve` | 2.5s 轮询 + Tab 角标；两个审批面分两个子 Tab，避免混淆 |
| 任务 | `POST /api/harness/tasks/submit` | 表单收集 profileCode/prompt/workspaceId/tools；结果直接显示状态徽标；`PENDING_APPROVAL` 提示去审批页 |
| 会话 | `GET /api/harness/console/sessions` + `/{id}/messages` + `/{id}/events?afterSeq=` | 点会话加载消息气泡和原始事件表；「用此会话继续对话」回填顶栏 |

### 几个实现细节

1. **SSE 帧解析**：服务端一帧是 `event:xxx\ndata:{json}\n\n`，浏览器端按 `\n\n` 切片、`event:` 取名字、`data:` 取载荷（多行 data 拼接），空行忽略。
2. **`step_break` 会到两次**（同 `callId`）：`running` → `requires_approval`，卡片按 key 合并更新；`tool_result` 再更新一次结果。
3. **流式阻塞时页面不假死**：审批挂起时消息流停住，但审批面板是独立轮询的，点完裁决流继续。
4. **无外部依赖**：本地/内网直接打开 `/` 就能用；Markdown 渲染、停止按钮留到 Wait（第 15 站）。

## 四、验收记录（2026-12-16，Chrome headless 实际点击）

```
1) 打开 http://127.0.0.1:8091/ → 标题显示「DSH 控制台 · 测试台」
2) 普通对话：发「你好」→ 出现 user/assistant 气泡，状态「完成 · sessionId=... · 消息 2 条」
3) 工具 + 审批：发「用 shell 执行 pwd」
   → 工具卡片状态「等待审批」，审批 Tab 角标 1，运行期列表出现 shell_execute / pwd
   → 点「放行一次」→ 卡片变绿「成功」，结果 exitCode=0 + 输出，状态「完成」
4) 任务：提交 web + 无 tools → COMPLETED + 回复正文
   勾选 shell_execute 再提交 → PENDING_APPROVAL
   到「审批 → 提交期审批」点「通过并执行」→ 待办清空，结果 COMPLETED
5) 会话：Tab「会话」列出 7 条历史会话 → 点第一条 → 显示消息气泡 + 原始事件（31 条）
```

## 五、踩坑笔记

1. **页面测试里找按钮要精确**：`放行一次` 与 `本会话放行` 都带 `.btn-allow`（页面代码没问题，是测试选择器歧义）——测试用文本或 `nth=0`。
2. **`EventSource` 只能 GET**：流式接口是 POST，必须 `fetch + ReadableStream` 手动解析。
3. **`ReadableStream` 解码可能把 `\r\n` 拆在两个 chunk 之间**：示例里对 append 后的 buffer 做 `\r\n → \n` 归一（简单场景够用，第 15 站做看门狗时可更严谨）。
4. **不要用 `innerHTML` 拼服务端文本**：全部 `textContent` / `createElement`，Markdown 渲染和 `DOMPurify` 留到第 15 站。

## 六、自测题

1. 为什么 SSE 客户端不用 `EventSource`？浏览器端怎么手写解析？
2. `step_break` 为什么会收到两次？前端卡片怎么处理才不会出现两张卡片？
3. 运行期审批和提交期审批在页面里为什么要分开两个 Tab？各点的端点是什么？
4. 如果页面在流式过程中刷新，已经写进库里的事件还能从哪里拿回来？（提示：第 07 站控制台查询接口）
