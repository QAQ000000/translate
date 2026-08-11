# Android 断线与背压状态机

本文定义可选远程字幕模式的客户端状态。状态机由前台 `:caption` 服务持有，
Activity 进入后台不能结束远程会话；用户关闭字幕时必须停止采集并释放连接。

## 状态图

```mermaid
stateDiagram-v2
    [*] --> STOPPED
    STOPPED --> CONNECTING: 用户启动远程字幕
    CONNECTING --> PREPARING: WebSocket 已连接
    PREPARING --> STREAMING: session.ready
    CONNECTING --> RECONNECT_WAIT: 可重试的建连错误
    PREPARING --> RECONNECT_WAIT: 可重试的准备错误
    STREAMING --> BACKPRESSURED: 发送或 ACK 水位落后
    BACKPRESSURED --> STREAMING: 水位恢复
    BACKPRESSURED --> RECONNECT_WAIT: 积压超过上限
    STREAMING --> RECONNECT_WAIT: 网络或服务端暂时错误
    STREAMING --> PAUSED_AUDIO: 音频来源失效
    PAUSED_AUDIO --> STREAMING: 音频来源恢复
    RECONNECT_WAIT --> CONNECTING: 退避结束或网络恢复
    CONNECTING --> FATAL_ERROR: 鉴权 TLS 或协议错误
    PREPARING --> FATAL_ERROR: 模型语言或后端配置错误
    STREAMING --> FATAL_ERROR: 不可恢复错误
    FATAL_ERROR --> CONNECTING: 用户修正配置后重试
    CONNECTING --> STOPPING: 用户停止
    PREPARING --> STOPPING: 用户停止
    STREAMING --> STOPPING: 用户停止
    RECONNECT_WAIT --> STOPPING: 用户停止
    PAUSED_AUDIO --> STOPPING: 用户停止
    STOPPING --> STOPPED: 资源释放完成
```

## 状态职责

| 状态 | 音频采集 | WebSocket | 字幕显示 |
| --- | --- | --- | --- |
| `STOPPED` | 停止 | 关闭 | 保留最后结果，直到用户再次启动或手动清除 |
| `CONNECTING` | 默认不采集 | 建连中 | 保留历史和当前草稿 |
| `PREPARING` | 默认不采集 | 等待模型和预热 | 显示准备状态，不清字幕 |
| `STREAMING` | 持续 | 正常收发 | 正常更新双轨字幕 |
| `BACKPRESSURED` | 持续但绝不阻塞 | 监控水位 | 保留最近结果并提示处理较慢 |
| `RECONNECT_WAIT` | 停止或丢弃输入 | 已关闭 | 保留历史，当前 partial 标记 interrupted |
| `PAUSED_AUDIO` | 不可用 | 可保持 | 保留字幕并提示音频来源问题 |
| `STOPPING` | 停止 | 最多等待 1 秒关闭 | 不再接受新事件 |
| `FATAL_ERROR` | 停止 | 关闭 | 保留字幕并显示可操作错误 |

连接状态变化不得调用清空翻译历史的方法。新的远程 reducer 应分别保存
completed history、当前 transcript draft 和当前 translation draft。

## 建连和准备超时

| 阶段 | 超时 |
| --- | ---: |
| TCP/TLS/WebSocket 建连 | 10 秒 |
| 等待 `session.created` | 3 秒 |
| 等待首个 `session.preparing` 或 `session.ready` | 5 秒 |
| 模型加载和预热总时长 | 默认 120 秒，可由服务端限制缩短 |
| preparing 心跳间隔 | 最长 5 秒 |
| WebSocket ping 间隔 | 15 秒 |
| 无 pong 判定断线 | 30 秒 |
| 用户停止后的 flush | 最多 1 秒 |

模型冷启动可能明显超过 5 秒，因此 5 秒只要求服务端反馈 preparing，不要求
模型已经 ready。客户端收到 `session.ready` 后才启动 AudioRecord 或 Playback Capture，
避免把几十秒旧音频排入实时通道。

## 重连规则

v1 不做精确断线续传，也不重放旧音频：

1. 一次用户启动生成一个 `client_stream_id`。
2. 网络重连保持 `client_stream_id`，创建新 `session_id`。
3. 每次重连将 `stream_epoch` 加一，`audio_seq` 从 0 重新开始。
4. `start_sample` 继续递增，不因重连归零。
5. 旧 socket 返回的事件因 session 或 epoch 不匹配而丢弃。
6. 已 completed 的历史永远保留。
7. 断线时的 partial 保留显示并标记 interrupted，不提交为 final。
8. 新 epoch 的首个非空草稿到达后，才替换 interrupted 草稿。

用户手动停止、切换本地/远程模式、修改模型、语言或音频来源时，生成新的
`client_stream_id`。仅网络恢复或同一音频来源的运行时重建才保持原 ID。

## 退避策略

自动重试延迟依次为：

```text
0.5 s, 1 s, 2 s, 4 s, 8 s, 10 s, 10 s ...
```

每次加入约 `±20%` 随机抖动。若 Android 的 ConnectivityManager 报告网络恢复，
可以立即取消剩余退避并重试。服务端提供 `retry_after_ms` 时取它和本地退避中的
较大值，最大自动等待 60 秒。

连续失败达到 60 秒后停止音频采集并留在可恢复错误 UI；不在后台无限频繁唤醒。
鉴权、TLS、协议、模型、语言和设备配置错误直接进入 `FATAL_ERROR`。

## 音频线程和队列

- 采集线程只负责写入有界应用队列，绝不能等待网络线程。
- 每帧固定 100 ms，应用队列最多 10 帧，即 1 秒。
- `session.ready` 前不向该队列持续积压音频。
- WebSocket 每 500 ms 至少返回一次累计 ACK。
- ACK 包含最高连续接收序号，并可包含已处理序号和服务端 `queue_ms`。
- ACK 表示服务端已接收，不表示字幕已经生成。

队列满时丢弃最旧未发送帧，合并连续丢失范围并执行一次 discontinuity：

1. 在当前 epoch 发送 `input_audio_buffer.discontinuity`，声明丢失范围和 `next_stream_epoch`。
2. 将 `stream_epoch` 加一。
3. 新 epoch 的 `audio_seq` 从 0 开始。
4. `start_sample` 跳到最新可用音频的真实位置，不伪造连续采样。

若 WebSocket 库内部待发送数据超过约 128 KiB，应用无法安全撤回旧音频，必须
主动关闭连接并进入 `RECONNECT_WAIT`。目标是尽快恢复直播位置，而不是把十几秒
以前的音频继续翻译出来。

## 延迟和背压判断

| 条件 | 行为 |
| --- | --- |
| 1 秒没有新的 ACK | 进入 `BACKPRESSURED`，继续观察 |
| 2 秒没有新的 ACK | 主动重连，避免发送队列继续增长 |
| 服务端 `queue_ms > 3000` | UI 提示服务器处理较慢 |
| 服务端 `queue_ms > 8000` | 服务端应丢弃过时的翻译草稿或返回过载错误 |
| 字幕 `audio_end_sample` 落后当前音频超过 3 秒 | 记录处理延迟指标 |

服务端可以丢弃已经被新 revision 取代的翻译 partial，但不能静默丢弃最终原文、
最终译文或音频。无法继续处理音频时必须返回结构化错误。

## 字幕事件过滤

Android 接收事件时依次检查：

1. `session_id` 是否为当前连接。
2. `client_stream_id` 是否为当前用户启动。
3. `stream_epoch` 是否为当前音频 epoch。
4. `server_seq` 是否大于已处理值。
5. `segment_id` 是否存在或可创建。
6. revision 是否比当前轨道更新，或是否为相同 revision 的 final 提升。
7. 译文的 `source_revision` 和 `generation_id` 是否仍然有效。

任何检查失败都只丢弃该事件，不能清空字幕。译文比对应原文先到时可暂存最多
2 秒；原文仍未出现则丢弃译文并记录协议错误。

## 音频来源中断

- `AudioRecord.ERROR_DEAD_OBJECT`：同一来源最多重建两次，间隔 200/500 ms。
- RECORD_AUDIO 权限被撤销：进入 `FATAL_ERROR`。
- MediaProjection `onStop()`：进入 `PAUSED_AUDIO`，等待 Activity 重新授权。
- 连续 5 秒近零能量：只提示未检测到可捕获音频，不视为网络或服务器故障。
- 音频来源成功重建：增加 epoch，并通过 discontinuity 明确中断。

DRM 或目标应用禁止 Playback Capture 时通常表现为静音，客户端不能通过重连
服务端来解决该问题。

## 必测场景

- Wi-Fi 断开后恢复，历史字幕不消失
- Wi-Fi 和移动网络切换，旧 socket 事件不覆盖新字幕
- 服务端冷启动 60 秒，客户端不积压 60 秒音频
- 服务端暂停读取导致发送队列超过阈值
- ASR revision 更新时，只替换当前段
- 旧 translation generation 迟到时被忽略
- translation 失败但 transcript 继续工作
- MediaProjection 被系统撤销后不自动重新请求授权
- 用户停止后 1 秒内释放 AudioRecord 和 WebSocket
