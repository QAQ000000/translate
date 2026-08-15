# LinguaLive 远程实时字幕扩展

本目录定义 LinguaLive 后续可选的远程音频识别与翻译扩展。它会把实时音频发送到
自托管服务端，不是当前 APK 的运行依赖。

## 与当前远程翻译的边界

当前 APK 已经支持用户配置的 Anthropic Messages 兼容远程翻译：ASR 仍在设备端运行，
客户端通过 HTTPS 发送识别文字，并读取 SSE 增量译文。该功能不使用本目录的
`lingualive.realtime.v1`、WebSocket 音频帧、模型发现接口或断线状态机。

本目录仍是未来设计草案，目标是让远程服务同时承担 ASR 和翻译。实现或评审时不得
把已经上线的“远程文字翻译”和尚未实现的“远程音频字幕服务”视为同一条链路。

## 状态

- 协议名称：`lingualive.realtime.v1`
- 文档状态：设计草案，供 Android 客户端和服务端共同实现
- 传输：WebSocket 文本帧，一帧一个 JSON 事件
- 鉴权：`Authorization: Bearer <API_KEY>`
- 主端点：`WSS /v1/realtime`
- 模型发现：`GET /v1/models`
- 服务能力：`GET /v1/capabilities`
- 健康检查：`GET /healthz`

该协议借鉴 OpenAI Realtime 的连接、鉴权和事件风格，但增加了双轨字幕、
原文修订、翻译代次和音频水位字段。它不是 OpenAI Realtime 的即插即用
替代实现，通用 OpenAI SDK 不会自动理解 `caption.*` 事件。

## 规范文件

- [`realtime-v1.schema.json`](realtime-v1.schema.json)：WebSocket 事件 Schema
- [`models-v1.schema.json`](models-v1.schema.json)：模型列表和服务能力 Schema
- [`errors.md`](errors.md)：稳定错误码、HTTP/WS 映射和重试规则
- [`reconnect-state-machine.md`](reconnect-state-machine.md)：Android 断线、背压和音频中断状态机

Schema 使用 JSON Schema Draft 2020-12。生产者必须通过严格 Schema 校验；
客户端读取时应忽略未知的可选字段，以允许 v1 增加非破坏性信息。

所有字符串必须是合法 UTF-8，字幕文本规范化为 Unicode NFC，禁止 NUL，换行统一
为 `\n`。标识符只允许 Schema 中声明的 ASCII 字符；API Key 不得放入 URL、事件
字段或日志。

## v1 固定音频格式

| 字段 | 值 |
| --- | --- |
| framing | `json_base64` |
| encoding | `pcm_s16le` |
| sample rate | `16000 Hz` |
| channels | `1` |
| chunk | `1600` samples / `3200` bytes / `100 ms` |

每个音频 JSON 包 Base64 后约 4.27 KiB，持续上传约 42.7 KiB/s。v1 不包含
二进制 PCM、Opus、Ogg、WebRTC 或自动编码探测；未来版本只能替换音频承载层，
不能改变字幕段和修订字段的语义。

## 建连流程

1. 客户端连接 `/v1/realtime`，子协议为 `lingualive.realtime.v1`。
2. 服务端发送 `session.created`。
3. 客户端发送一次 `session.update`。
4. 服务端可发送一个或多个 `session.preparing`。
5. 模型加载、后端选择和预热完成后，服务端发送 `session.ready`。
6. 客户端收到 `session.ready` 后才可以发送音频。
7. 第一包音频被接受后，模型、语言、后端、设备和音频格式全部锁定。

修改锁定配置必须关闭当前会话并建立新会话。服务端应尽量预加载常用模型，
避免用户开始播放后长时间等待冷启动。

## 标识和时钟

| 字段 | 语义 |
| --- | --- |
| `session_id` | 一条 WebSocket 会话，由服务端生成 |
| `client_stream_id` | 用户一次字幕启动，由客户端生成，重连时保持不变 |
| `stream_epoch` | 每次重连或音频连续性中断时递增 |
| `audio_seq` | 每个 epoch 从 0 开始严格连续递增 |
| `start_sample` | 整个 client stream 内连续递增的解码后 PCM 时钟 |
| `segment_id` | 服务端生成的全局唯一字幕段 ID |
| `revision` | 同一字幕段、同一轨道的完整文本版本 |
| `source_revision` | 译文所依据的原文 revision |
| `generation_id` | 某次翻译生成；原文改变或翻译重启时更换 |
| `server_seq` | 当前 session 内严格递增的服务端事件序号 |
| `event_id` | 发送方范围内唯一的幂等 ID |

整数不得超过 `9007199254740991`。采样范围使用半开区间
`[audio_start_sample, audio_end_sample)`。`created_at_ms` 仅用于日志，不应通过
比较客户端和服务端墙上时钟计算实时延迟。

## 字幕更新规则

- `caption.transcript.partial` 和 `caption.translation.partial` 都携带完整文本快照。
- 服务端仍可按 token 产生频率发送译文快照，因此不会牺牲逐字显示体验。
- 客户端仅替换相同 `segment_id` 的当前草稿，不能重建或清空整个字幕历史。
- 原文 revision 改变时，翻译必须使用新的 `generation_id`。
- 新一代译文首个非空快照到达前，客户端继续显示上一代草稿，避免闪空。
- 迟到的旧 epoch、旧 revision 或旧 generation 事件必须丢弃。
- 空字符串不能表示删除字幕；v1 不提供删除已完成历史的事件。
- `caption.translation.final` 只能引用同段已经 final 的原文 revision。
- `caption.segment.completed` 是写入不可变字幕历史的权威事件。
- 翻译关闭或失败时，segment 仍然可以完成并保留最终原文。

相较于纯 token delta，完整快照的额外流量远小于 PCM 音频流，却能让客户端在
跳过过期事件或恢复 UI 时直接得到权威文本。若未来提供纯文本兼容接口，
`POST /v1/chat/completions` 可以独立使用标准 SSE delta，不与字幕主链路混用。

## 模型和服务能力

`GET /v1/models` 使用 OpenAI 风格的 `{ "object": "list", "data": [...] }`
外壳。LinguaLive 字段全部放入 `x_lingualive`，其中 `role` 只允许 `asr` 或
`translation`。模型 ID 必须稳定且不含本地路径；权重变化通过 `revision` 表达。

以下概念不得合并成一个 `available` 布尔值：

- `engine`：执行模型的软件，例如 `llama.cpp`、`onnxruntime`、`sherpa-onnx`。
- `backend`：计算后端，只允许 `cpu`、`cuda`、`rocm`、`vulkan`。
- `device`：当前主机上的实际设备，例如 `cpu`、`cuda:0`、`vulkan:0`。
- `supported_backends`：模型和引擎理论上支持的后端。
- `available_backends`：当前服务包、驱动和硬件实际可用的后端。
- `state.load`：模型当前是 unloaded、loading、loaded、unloading 还是 failed。

`available_backends` 中的 backend 必须同时存在于 `supported_backends`。
`GET /v1/capabilities` 返回主机设备和限制；其中显存、内存空闲值只是观测快照，
不是资源承诺。v1 只在创建会话时隐式加载模型，不提供远程下载、删除、强制卸载
或任意文件路径加载接口。

## 顺序和幂等约束

JSON Schema 只能验证单个事件，以下规则必须由客户端和服务端状态机测试覆盖：

1. `(stream_epoch, audio_seq)` 唯一标识一个音频包。
2. 相同音频编号对应不同内容是协议冲突。
3. 同 epoch 内 `audio_seq` 和 `start_sample` 必须连续。
4. `server_seq` 在 session 内严格递增。
5. revision 只在对应轨道文本改变时递增。
6. 相同 revision 的 final 事件可以把状态从 partial 提升为 final。
7. `source_revision` 必须引用同段已经发布的原文 revision。
8. completed 段落不可再次修改。
9. 客户端按 `audio_start_sample` 排序最终段，不能按翻译完成先后排序。
10. 服务端必须对 `event_id` 和音频编号做幂等去重。

`input_audio_buffer.discontinuity` 是唯一允许打断上述连续性的事件。它在旧 epoch
中声明丢失范围和 `next_stream_epoch`，下一包音频必须使用该新 epoch、
`audio_seq: 0` 和真实的 `next_start_sample`。

## v1 明确不做

- 精确断线续传和服务端事件重放
- 会话中途切换模型、语言、编码或音频来源
- 远程下载、删除、加载任意文件路径中的模型
- 二进制 PCM、Opus、WebRTC
- 多 GPU 分片、动态批处理和多租户计费
- 声称完整兼容 OpenAI Realtime

断线重连会创建新的 `session_id` 和 `stream_epoch`，但保留
`client_stream_id` 及 Android 已显示的字幕历史。详细行为见
[`reconnect-state-machine.md`](reconnect-state-machine.md)。
