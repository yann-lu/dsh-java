# 项目说明

本仓库是 DeepSeek Harness Java 的从零实现练习仓库。架构、阶段和开发规则见 [README.md](README.md)、[AGENTS.md](AGENTS.md) 和 [docs/technical-architecture.md](docs/technical-architecture.md)。

`/api/harness/intent-probe` 保留为独立分类测试接口。Agent 主链路的阻塞与流式请求共用 Intent 节点：明确规则直接分类；含否定的表达、动作和问答冲突，以及依赖历史的短追问由无工具模型请求分类。分类请求在 system 和 user 消息中都要求只返回枚举，输出上限为 256 tokens，不继承默认推理强度。只接受四个完整枚举值，模型失败或输出无效时主链路回退为 `CLARIFICATION`，探针则返回错误供诊断。分类只影响提示词，不决定工具权限。详细契约和调用示例见 README。

主链路每轮 `[Intent]` 日志的 `source` 字段标记 `RULE`、`MODEL` 或 `MODEL_FAILED_FALLBACK`，保留意图与工具偏好等原有信息。
