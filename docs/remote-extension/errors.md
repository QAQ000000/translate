# LinguaLive 远程扩展错误规范

本文定义 `lingualive.realtime.v1` 的稳定错误码。客户端逻辑只能依赖 `code`，
不得匹配可本地化的 `message`。

## 错误信封

WebSocket 错误使用 `type: "error"` 事件，具体结构由
[`realtime-v1.schema.json`](realtime-v1.schema.json) 定义：

```json
{
  "type": "error",
  "event_id": "evt_s_41",
  "session_id": "sess_01",
  "server_seq": 41,
  "created_at_ms": 1786286801900,
  "error": {
    "type": "resource_error",
    "code": "insufficient_vram",
    "message": "The selected model cannot be loaded on the device.",
    "param": "session.translation.device",
    "scope": "session",
    "retryable": false,
    "retry_after_ms": null,
    "failed_event_id": "evt_c_8",
    "request_id": "req_31"
  }
}
```

HTTP 接口使用相同的 `error` 对象，但不包含外层 WebSocket 事件字段：

```json
{
  "error": {
    "type": "authentication_error",
    "code": "invalid_api_key",
    "message": "The API key is invalid.",
    "scope": "server",
    "retryable": false,
    "request_id": "req_12"
  }
}
```

## 字段规则

| 字段 | 规则 |
| --- | --- |
| `type` | 粗粒度分类，不用于精确分支 |
| `code` | 稳定机器码，v1 内不得改变语义 |
| `message` | 面向日志和 UI，可本地化，不保证稳定 |
| `param` | 出错的配置路径；不适用时为 `null` 或省略 |
| `scope` | `event`、`audio`、`segment`、`session` 或 `server` |
| `retryable` | 服务端建议；Android 必须再应用本地安全规则 |
| `retry_after_ms` | 建议等待时间；只对可重试错误有意义 |
| `failed_event_id` | 触发错误的客户端事件 ID |
| `request_id` | 服务端日志关联 ID，不得包含密钥或本地路径 |

服务端不得向客户端返回堆栈、模型绝对路径、启动命令、API Key、原始驱动日志
或其他主机敏感信息。详细诊断只写服务端本地日志，并通过 `request_id` 关联。

## 稳定错误码

| 类别 | code | 默认 HTTP | 自动重试 |
| --- | --- | ---: | --- |
| 鉴权 | `authentication_required` | 401 | 否 |
| 鉴权 | `invalid_api_key` | 401 | 否 |
| 鉴权 | `permission_denied` | 403 | 否 |
| 协议 | `invalid_json` | 400 | 否 |
| 协议 | `unsupported_protocol_version` | 400 | 否 |
| 协议 | `unsupported_event_type` | 400 | 否 |
| 协议 | `invalid_request` | 400 | 否 |
| 协议 | `message_too_large` | 413 | 否 |
| 音频 | `audio_format_unsupported` | 400 | 否 |
| 音频 | `audio_sequence_gap` | 409 | 新 epoch |
| 音频 | `audio_rate_exceeded` | 429 | 是 |
| 会话 | `session_not_ready` | 409 | 否 |
| 会话 | `session_config_locked` | 409 | 新会话 |
| 模型 | `model_not_found` | 404 | 否 |
| 模型 | `model_role_mismatch` | 400 | 否 |
| 模型 | `model_revision_unavailable` | 409 | 否 |
| 模型 | `language_pair_unsupported` | 400 | 否 |
| 后端 | `backend_unsupported` | 400 | 否 |
| 后端 | `device_not_found` | 404 | 否 |
| 后端 | `backend_runtime_missing` | 503 | 否 |
| 后端 | `driver_incompatible` | 503 | 否 |
| 后端 | `unsupported_operator` | 503 | 否 |
| 文件 | `model_files_missing` | 503 | 否 |
| 文件 | `model_manifest_invalid` | 503 | 否 |
| 文件 | `model_checksum_mismatch` | 503 | 否 |
| 加载 | `model_load_failed` | 503 | 有条件 |
| 加载 | `model_warmup_failed` | 503 | 有条件 |
| 资源 | `insufficient_system_memory` | 503 | 否 |
| 资源 | `insufficient_vram` | 503 | 否 |
| 资源 | `session_limit_exceeded` | 429 | 是 |
| 资源 | `model_queue_full` | 429 | 是 |
| 资源 | `server_overloaded` | 503 | 是 |
| 资源 | `load_timeout` | 503 | 是 |
| 推理 | `asr_failed` | 503 | 新会话 |
| 推理 | `translation_failed` | 503 | 当前段可降级 |
| 推理 | `inference_timeout` | 503 | 新会话 |
| Worker | `worker_crashed` | 503 | 是 |
| Worker | `worker_restarting` | 503 | 是 |
| 内部 | `internal_error` | 500 | 有条件 |

“有条件”表示只有服务端显式返回 `retryable: true` 时才重试。“新 epoch”或
“新会话”表示不能原样重发失败事件，必须重建对应状态。

## Android 本地覆盖规则

即使服务端错误地返回 `retryable: true`，以下情况也禁止自动重试：

- 401、403
- TLS 证书固定失败、主机名不匹配或用户未允许的不安全 HTTP
- `unsupported_protocol_version`
- 所有明确的模型、语言、后端和设备配置错误
- 连续收到相同的 `invalid_request`

以下情况可以自动重试：

- 网络断开和 WebSocket 1006
- HTTP 429、503
- WebSocket 1011、1012、1013
- `server_overloaded`、`worker_crashed`、`worker_restarting`

429、503 和资源错误必须优先遵守 `retry_after_ms`，但客户端仍应加入抖动并设置
最大等待时间。`translation_failed` 不应终止 ASR：保留原文、标记当前段译文失败，
然后继续处理后续音频。

## WebSocket 关闭码

| 关闭码 | 用途 |
| ---: | --- |
| 1000 | 正常停止 |
| 1008 | 鉴权、权限或不可恢复的策略错误 |
| 1009 | 事件帧超过 64 KiB |
| 1011 | 未处理的服务端内部错误 |
| 1012 | 服务重启或 Worker 切换 |
| 1013 | 临时过载，稍后重试 |

能够建立 WebSocket 时，服务端应先发送结构化 `error`，再发送 close frame。
close reason 最多只放简短 code，权威信息始终来自 `error` 事件。

## HTTP 映射

- `400`：事件、参数、音频格式或语言方向无效
- `401`：缺少或无效 API Key
- `403`：API Key 无权使用目标资源
- `404`：模型或设备不存在
- `409`：会话状态、模型 revision 或音频序列冲突
- `413`：请求或音频包过大
- `429`：会话、音频速率或模型队列达到限制
- `500`：未分类内部错误
- `503`：模型运行时、硬件资源、Worker 或服务负载暂时不可用

同一 `code` 在 HTTP 和 WebSocket 中必须保持相同语义。
