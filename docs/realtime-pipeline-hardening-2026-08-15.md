# LinguaLive 实时字幕全链路加固计划

版本：1.0
日期：2026-08-15
状态：实施中（阶段一完成；阶段二各项已可在代码中定位，等待设备验收证据；阶段三 3.9 与 3.10 的代码已完成，D2 的 Perfetto 对照待做）
代码基线：`2018371 Remove self-hosted remote caption plans`

当前进度（2026-08-15）：

- C1 已使用事件身份加 chunk ordinal 修复分块重试，并覆盖首块失败、重复 failure callback
  和相同内容相邻块。
- B1/B4 已要求完整 SSE 终态，加入 30 秒总 deadline、局部 connection watchdog、纯 Java
  parser 和可注入网络生命周期测试；失败时会撤掉已显示的临时译文。
- B2 已将 Marian 上限固定为 96，结果显式返回 `budget/eosReached/capHit`，截断映射为
  不原样重试的 `OUTPUT_TRUNCATED`。
- 171 项 JVM 测试、debug APK 和 androidTest Java 编译通过。K20 Pro 固定短句、动漫片段及
  43-45 字符长句均为 `cap_hits=0`；日译中长句 P50/P95 为 453/469 ms，阶段一完成。
- 使用 NHK `0815.MP3` 的 02:00-03:00 完成 ReazonSpeech、SenseVoice 和在线 Zipformer
  对照。ReazonSpeech 是该日语新闻样本的最优本地 ASR；翻译解码低于 0.5 秒，主要体验问题
  是短 partial 缺少完整语义，不是翻译 token 速度。
- NHK 专项第二步已完成最小草稿门控：离线 1 秒 partial 只更新原文，离线 4 秒
  `finalCorrection` 才允许提交 draft；在线 Zipformer 的累积 partial 保持原行为；endpoint
  展示事件不再额外提交 draft，只提交随后到达的 stable。详细日志记录
  `draft_translation_ready=true/false`。
- 真机日志确认一个 6.8 秒片段只产生一次 4 秒 draft 和一次 endpoint stable，没有 endpoint
  重复 draft。并发播放时该片段的 4 秒修正 ASR 约 1,499 ms、endpoint ASR 约 2,784 ms，
  Bergamot 翻译约 272 ms。
- 2 秒和 3 秒固定窗补充测试 P95 分别为 242 ms 和 308 ms，但仍频繁在半句处截断；3 秒只
  比 4 秒提前约 1 秒，当前不替换 4 秒默认门控。

当前进度（2026-09-11）：

- 阶段二（3.4-3.7）已能在代码中定位到实现：graceful stop 与幂等 abort、endpoint FIFO、
  35 秒租约上限、`LinkageError` 边界；用户可见变化见 `CHANGELOG.md` 的 0.3.20。设备验收证据
  仍需按第 6 节补齐，本节不把它们标记为已完成。
- 3.10 已完成：新增 `UnicodeText.safePrefix` / `safeSuffix`，`SubtitleOverlayService` 的
  `renderSubtitleText`、`compactClause`、`conciseTranslationError` 以及
  `TranslationRequestQueue` 的草稿尾部裁剪不再按裸 UTF-16 下标截取；回归测试覆盖 emoji、
  扩展汉字（U+20000）和 BMP 文本。185 项 JVM 测试与 debug 构建通过。
- 阶段三剩余 3.9（D1）与 D2。`SubtitleOverlayService.handleRecognitionPartial` 仍对每个
  partial 单独投递主线程，没有 latest-only 槽位和 `#partialDrain` trace；D2 仍缺 Perfetto
  对照证据。

当前进度（2026-09-11，第二次）：

- 3.9（D1）已完成：新增 `LatestOnlySlot`（合并写、最多一个待执行 drain、drain 收尾再检查
  pending）与 `PartialSequenceGate`（按 `(sessionId, sequence)` 复合水位拒绝早于最新稳定
  字幕的草稿）。ASR 草稿和远程翻译增量各用一个槽位；稳定字幕在主线程接受时推进水位，不以
  是否重绘为条件；success/failure/控制器销毁/用户停止等终态按 generation + epoch + requestId
  清除待显示增量，停止或切换 generation 时清空槽位并移除 runnable。`drainRecognitionPartial`
  加入 `LinguaLive#partialDrain` trace section。
- 回归测试：`LatestOnlySlotTest`（含生产者/消费者并发压力测试）、`PartialSequenceGateTest`
  （含 stable 先于 delayed drain 执行时必须丢弃草稿的场景）；197 项 JVM 测试、debug APK 与
  androidTest 编译全部通过。
- 仍未做：D2 的 WMS/reflow 收敛（纯 `setText` 不再显式提交 WMS 更新、缩放 MOVE 期间不调用
  昂贵 helper）。该项需要设备 Perfetto before/after 才能验收，因此没有与 3.9 一起改。
- 设备验收仍待补：主线程阻塞 500 ms 后只显示最新草稿、复合水位拒绝旧草稿、终态清槽后
  pending/runnable 归零。

当前进度（2026-09-12，D1 设备验收）：

- 在 Redmi K20 Pro（Android 11）上用同签名 release 构建实测 60 秒真实日语音频
  （内部音频采集 + ReazonSpeech + OPUS-MT）。证据见
  `artifacts/android-perf/2026-09-11-d1-k20/`。
- 计数器结果：`scope=stop offered=79 coalesced=0 applied=65 stale_rejected=14
  pending=false drain_scheduled=false`。与 ASR 事件逐项自洽（`state=partial` 79 条 =
  offered 79；applied 65 + stale_rejected 14 = 79）。
- `stale_rejected=14`（18%）证实水位在真实链路上生效：产生于最新稳定字幕之前的草稿被丢弃，
  不再回刷覆盖稳定字幕。这正是 3.9 要修的行为。
- 终态清槽已验收：停止摘要 `pending=false drain_scheduled=false`，停止后仅剩主进程，
  `:caption` 已退出。优雅停止的尾句走 STOP endpoint → stable 派发 → 译文
  `event=applied stable=true` 提交完成。
- `coalesced=0` 属预期：ReazonSpeech 约 1.3 partial/秒，远低于 32 ms 合并窗口，本次没有需要
  合并的突发；合并路径的价值在突发或主线程受阻场景，尚未在设备上触发。
- 仍缺证据：主线程阻塞 500 ms 的场景（需要测试版注入 stall）；D2 的 Perfetto 对照——atrace
  在这台 MIUI 上抓不到第三方应用段（三次尝试均为 0 个应用段）。
- 附带发现（与代码无关）：该设备 `adb install` 曾长时间卡死，root 诊断为 `/data` 的 ext4/VFS
  层阻塞（D 状态进程停在 `iterate_dir` / `lookup_slow`，dmesg 有 `fec_decode_bufs` 与
  `ext4_readdir`），重启后恢复；详见同目录 README。

当前进度（2026-09-12，第二轮加固）：

- 3.8（C2）已完成：新增 `TranslationProductionControl`，永久错误（4xx/无效配置）停止
  stable/draft 生产并清空队列与事件 key，配置变更后恢复；一般过载暂停生产直至队列排空。
  ASR 原文显示不受影响。`TranslationProductionControlTest` 5 项覆盖。
- B1 补齐：SSE 解析 `message_delta.stop_reason`，`max_tokens` 截断映射为不可重试的
  `OUTPUT_TRUNCATED`（与 Marian 同一契约）；远程 system prompt 明确 `Previous context:`
  仅供消歧、只输出 `Current subtitle:` 译文。
- P2-4 已完成：zimu_llm.cpp 暴露 `last_generation_budget/last_eos_reached`，
  Qwen `Result` 复用 Marian 的 budget/eos/capHit 契约，cap hit 走 `OUTPUT_TRUNCATED`；
  纯标点/符号译文映射为 `EMPTY_OUTPUT` 有界恢复，不再静默提交后丢弃。
- P1-8 已完成：stable 到达时在途 draft 被标记 superseded 并请求级取消
  （`cancelActiveRequest`，不计失败、不触发熔断），经 `onTranslationSuperseded`
  结算后 stable 零延迟推进；`submit` 携带 stable 标记，在途 stable 不会被抢占。
- P1-10 已闭环：单文件导入链（按钮早已指向目录导入）为不可达死代码，已整体移除；
  目录导入成为唯一入口，"已导入"恒等于"可发现"。
- 验证：209 项 JVM 测试 0 失败，assembleDebug 通过。待补设备证据：远程弱网下
  stable 抢占 draft 的端到端延迟、Qwen cap hit 真机日志（budget/eos/cap_hit 字段）、
  永久错误运行 60 秒队列有界。

## 1. 文档目的

本文把 2026-08-15 的四专项代码审查转化为可以逐项实施和验收的优化计划。范围仅限：

```text
AudioRecord / Playback Capture
  -> 本地 ASR partial / stable / endpoint
  -> 本地或 Anthropic 兼容远程文字翻译
  -> committed / draft 字幕历史
  -> 悬浮窗渲染
```

目标不是重写架构，而是修复源码已经确认的缺陷和条件风险：尾句丢失、截断译文被当成
成功、失败重试掉块、永久积压、模型切换卡死和主线程过时任务堆积。实际发生频率和掉帧
程度仍以固定音频及设备 trace 为准。

本文不恢复自托管服务端、远程音频 ASR 或 WebSocket 字幕协议，也不引入额外断句模型、
LLM 断句、磁盘翻译队列或动态学习调度器。

## 2. 审查结论

| ID | 优先级 | 模块 | 已确认问题 | 用户影响 |
| --- | --- | --- | --- | --- |
| A1 | P0 | ASR 生命周期 | 主动停止直接清队列，没有冲刷活动 PCM/在线流 | 最后一句原文和翻译丢失 |
| A2 | P0 | ASR 异常恢复 | 采集异常后 `close()` 因 `running=false` 提前返回 | 旧推理/租约未清理，新 ASR 可能卡住 |
| A3 | P1 | ASR 背压 | 队列已有 3 个不同 segment 的 endpoint 时，第 4 个会触发 fail-stop | endpoint 短时突发时可能断流 |
| B1 | P0 | 远程翻译 | SSE 未见终止事件也把已有 delta 当成功 | 半截译文永久提交 |
| B2 | P0 | Marian | 32 token 未见 EOS 仍返回成功 | 长译文尾部静默截断 |
| B3 | P1 | 原生初始化 | `LinkageError` 不在控制器异常边界内 | UI 假运行，请求永不执行 |
| B4 | P1 | 远程超时 | 只有 socket 空闲超时，没有请求总时限 | 一个流永久占住翻译线程 |
| C1 | P0 | 翻译重试 | 同一事件的分块共用 key，重试时误判重复 | 首个分块确定性丢失 |
| C2 | P1 | 永久熔断 | 401/403 后仍无限接收 stable 请求 | 队列和 key 集合增长直至 OOM |
| C3 | P1 | ASR 切换 | 新实例等待旧模型租约没有截止时间 | 长期停在“加载模型” |
| D1 | P1 | 流式 UI | 每个 partial 都单独排入主线程并触发 WMS 更新 | 存在过时任务和重复 WMS 更新风险；掉帧待 Perfetto 验证 |
| D2 | P2 | 悬浮窗缩放 | 角缩放一次 MOVE 重排两次文本 | 存在重复重排风险；实际卡顿待 Perfetto 验证 |
| D3 | P2 | 原文裁剪 | 按 UTF-16 下标截长文本可能从低代理项切开 | emoji/补充平面字符可能显示替换符 |

P0 表示会提交错误结果、确定性掉字或阻断核心链路；P1 表示在异常、慢设备或长时间运行
下会断流、卡死或持续增长；P2 是局部性能或边界字符问题。实施阶段还会考虑改动风险，
因此高风险的 graceful stop 放在低风险正确性修复之后，不代表其严重度降低。

## 3. 实施顺序

### 阶段一：先阻止错误结果和确定性掉字

C1、B1 对成功路径影响较低。B2 正常输出遇 EOS 会立即结束，固定上限提高只会增加异常
无 EOS 路径的最坏解码量；仍需通过真实设备固定音频延迟基准再采用。三项应拆成独立提交，
便于分别回滚。

#### 3.1 修复分块失败重试

涉及：

- `TranslationRequestQueue.java`
- `TranslationRequestQueueTest.java`

不能只把 `sameIdentity()` 改成比较 `key + text`：如果同一事件恰好拆出两个内容相同的
块，仍会碰撞。每次接收事件时先建立非空且稳定的 `eventIdentity`：优先使用原始 ASR event
key，没有 key 时使用队列单调 `requestId`。`acceptedKeys` 只记录原始 event identity，
请求的 `requestKey` 使用 `eventIdentity + chunkOrdinal`。合并请求还要保留组成它的原始
`eventKeys`，供 C2 对在途事件进行 pin 和在完成后释放。

```java
String eventIdentity = key.isEmpty() ? nextRequestIdentity() : key;
int chunkOrdinal = 0;
while (start < text.length()) {
    String requestKey = eventIdentity + "#" + chunkOrdinal++;
    offerStableChunk(chunk, nowMs, limit, requestKey, eventIdentity,
            chunkEndpoint, mergeBarrier);
}

return first.requestKey.equals(second.requestKey);
```

验收：50 字以上输入拆为 A、B，A 失败重入后队列顺序仍是 A、B；重复 failure callback
仍不能生成两个 A；两个内容完全相同的相邻块也必须拥有不同身份并分别完成。

#### 3.2 远程 SSE 只接受完整终止的结果

涉及：

- `RemoteTranslationEngine.java`
- `RemoteTranslationEngineTest.java`
- 新增本地假 SSE 服务测试

只有收到 `message_stop` 或兼容端点的 `[DONE]` 才能返回成功。已有 delta 后直接 EOF、
解析失败、错误事件和总超时都必须进入现有失败恢复路径，不能提交 stable 译文。

```java
boolean terminalSeen = false;
// message_stop / [DONE] -> terminalSeen = true; break
if (!terminalSeen) {
    throw new EOFException("远程翻译流在完成事件前断开");
}
```

生产环境先使用 30 秒请求总 deadline。deadline 必须由 watchdog 关闭 response stream 并主动
`disconnect()`，不能只在读取循环中检查时间，否则一个阻塞 read 仍可额外等待 45 秒。

watchdog 必须捕获本次请求的局部 `connection`，并在请求 `finally` 中取消自己的定时任务；
不能在延迟任务中读取共享 `activeConnection`，否则旧 watchdog 可能误断开下一次请求。
引擎关闭时也要关闭自有 scheduler。把 SSE reader/parser 抽成纯 Java 单元，覆盖协议终态；
HTTP 生命周期另行注入 `MonotonicClock`、connection factory 和 watchdog scheduler。若使用
带测试证书的 TLS 假服务，信任配置只能存在于 test factory；不得修改全局
`SSLSocketFactory`/`HostnameVerifier`，生产 factory 继续使用系统默认 TLS 信任和主机名校验，
普通 `http://` 仍必须被拒绝。

验收矩阵：

| 场景 | 预期 |
| --- | --- |
| delta 后直接 EOF | 失败并重试，不提交译文 |
| delta + `message_stop` | 成功一次 |
| delta + `[DONE]` | 成功一次 |
| error 事件 | 失败且不提交；细分类沿用现有策略并在 C2 完善 |
| 持续 ping、无终止事件 | 在 deadline + 1 秒内进入失败路径 |
| 用户停止 | 1 秒内解除阻塞，不触发恢复 |

deadline 和 watchdog scheduler 必须可注入；自动化测试使用 100–500 ms 的测试 deadline，
不能让测试套件真实等待 30 秒。

#### 3.3 Marian 不再静默截断

涉及：

- `MarianTranslationEngine.java`
- `RealtimeTranslationController.java`
- `TranslationBenchmarkProbe.java`

生成上限先固定提高到 96 token，遇 EOS 立即结束，因此正常路径不增加解码步数。达到 96
仍无 EOS 时返回明确的 `OUTPUT_TRUNCATED` 失败，不能把当前文本提交到正式字幕，也不得按
相同输入套用 transient 策略原样重试三次。暂不引入双子请求、译文合并或控制器拆分重试：
现有本地 stable 片段已经限制为 48 字符；若固定语料仍出现 cap-hit，再根据日志调低
`SemanticTranslationBuffer` 的分段上限。

```java
int budget = 96;
boolean eosReached = decodeUntilEos(budget);
if (!eosReached) {
    throw new TranslationTruncatedException();
}
```

`MarianTranslationEngine.Result` 必须返回明确的 `budget/eosReached/capHit`，cap hit 定义为
“达到本次 budget 且未收到 EOS”，
`TranslationBenchmarkProbe` 不再以 `tokens >= 32` 推断 cap hit。验收：固定英译中、
中文译英、日译英长句均在 EOS 后提交；运行统计中的 `generation_cap_hits` 为 0；强制小预算
时不得产生 success callback 或相同输入重试。原本不 cap-hit 的短/中句 P95 不得比基线退化
超过 10%；原 cap-hit 长句若 P95 超过基线 2 倍，应降低 stable 分段上限后重新验证。

### 阶段二：修复停止、异常和切换生命周期

#### 3.4 区分 graceful stop 与 hard abort

涉及：

- `RealtimeRecognitionController.java`
- `StreamingSpeechRecognitionEngine.java`
- `OnlineZipformerEngine.java`
- `SubtitleOverlayService.java`
- `EndpointReason.java`

主动停止流程：

1. 新增 `stopRecognition(StopMode)`，采用 `RUNNING -> DRAINING -> STOPPED` 和任意活动状态
   `-> ABORTED`。只有用户明确停止字幕走 `GRACEFUL`；模型/语言/音源切换、`ACTION_HIDE`、
   权限或采集异常、服务销毁走 `ABORT`，避免配置切换被旧翻译阻塞。
2. 将 `acceptingAudio` 与 `workerAlive/workerDraining` 拆成两个状态：先停止接收新音频并唤醒
   `AudioRecord.read()`，但保持 worker 可消费 STOP 控制消息，不能先把 worker 循环条件设为 false。
3. 活动 PCM 缓冲是采集线程局部状态，STOP 快照和入队必须由采集线程执行；其他线程只发送
   stop 意图并等待有界完成，不能从 `close()` 线程直接读取该缓冲。
4. STOP 是 inference worker 的控制消息。离线 ASR 将活动 PCM 作为 `EndpointReason.STOP`
   入队；在线 ASR 在 native owner 线程执行新增的 `finishInput()`、`inputFinished()` 并取回尾部。
5. 服务等待 `onGracefulStopComplete`：STOP stable 已被主线程接受后才递增识别 generation；
   在此之前不能清语义缓冲或翻译队列。
6. 原文尾句保证提交。以 STOP stable 进入翻译队列为计时起点，翻译固定等待 3 秒做
   best-effort 排空；超时后标记未译、递增翻译 generation 并硬关闭。hard abort 不等待翻译。

错误、权限撤销、进程销毁继续走 hard abort，但 hard abort 必须幂等调用
`engine.cancel()`，不能因 `running` 已经是 false 而提前返回。用独立的
`cleanupStarted.compareAndSet(false, true)` 取得一次性清理所有权，不能简单删除早退后并发
重复释放 native 对象。取消能力按引擎收敛：
`SenseVoiceEngine` 的 ONNX RunOptions 可主动 terminate；`OnlineZipformerEngine.cancel()`
当前无法中止正在执行的 native decode，只能 best-effort 等其返回，并由 3.6 的租约超时保证
新实例不会永久等待。

为 JVM 测试注入 engine factory、audio source 和时钟，制造“采集失败时 fake engine 正在阻塞”
场景，验证 error callback 恰好一次、cancel 至少一次、native close 恰好一次，重复 abort 不会
重复释放。设备验收播放固定音频并分别在说话 300 ms、1 s、3 s、7.9 s 时停止，每次产生一个
STOP endpoint；原文尾句不丢、不重复，STOP 不伪造自然句号；翻译在排空期限内成功则提交，
超时则有明确状态且不阻塞关闭。分别验证可取消离线推理和不可取消在线 native decode。

#### 3.5 将 transient endpoint 突发与真正过载分开

涉及：

- `RealtimeRecognitionController.PendingRecognitionWindows`
- `PendingRecognitionWindowsTest.java`

partial 继续只保留最新一个；不可丢 endpoint 使用独立 FIFO。只有
`endpointCount <= 6 && queuedPcmMs <= 30_000` 时才接受，任一条件超限即明确 overload，
不能覆盖 endpoint，也不能无限积压。调度采用 endpoint FIFO 优先；存在 endpoint backlog 时
partial 仍只覆盖 latest 槽位而不排队，endpoint 排空后只处理水位线之后的最新 partial，避免
回放陈旧草稿，也不让 partial 延迟 final。

验收：连续加入 6 个各 4 秒的 endpoint 保持 FIFO 且不触发断流；第 7 个或累计 PCM 超过
30 秒时返回明确 overload。纯队列规则由 JVM 测试覆盖；可注入 fake engine 在 instrumentation
测试中以 `RTF=2.0`（处理速度为实时的 0.5 倍）运行短句音频，记录接收、排队和处理顺序。

#### 3.6 为模型租约增加有界等待

`ENGINE_LEASE` 保留，用于避免旧 native 推理未退出时发生并发释放；但新实例等待超过
35 秒后必须通过 `onError` 明确失败，不能永久显示“加载模型”。

```java
if (SystemClock.elapsedRealtime() >= deadline) {
    throw new IllegalStateException("上一识别实例未释放模型");
}
```

lease、时钟和 timeout 必须可注入；自动化测试使用 100–500 ms，验证只回调一次错误且不会
打开新模型。超时不能强行释放仍由旧 hung native 持有的 lease；错误提示应要求等待旧 worker
退出或重启字幕进程，后续重试不得假装已经成功回收模型。

#### 3.7 补齐原生初始化错误边界

`RealtimeTranslationController.start()` 增加 `LinkageError` 处理；Marian 构造器初始化
encoder、decoder、tokenizer 时用 `catch (Throwable)` 清理已经创建的原生资源，再按原
类型抛出。`LinkageError` 必须映射为 INIT 阶段、`RUNTIME_UNAVAILABLE`、不可重试，不能进入
自动重建循环。失败后必须满足：`running=false`、引擎为空、worker 关闭、一次 INIT failure。

### 阶段三：让失败积压和 UI 工作量真正有界

#### 3.8 永久错误停止 stable 生产

401/403、无效模型名等不可重试错误进入永久熔断时：

- 停止向翻译队列写入 stable/draft。
- 清空已经不可能由当前配置处理的请求和事件 key。
- ASR 原文继续显示。
- 用户保存新远程配置后重置熔断并恢复翻译。

`acceptedKeys` 和 `consumedRecognitionEvents` 也不能按整场播放无限保留。识别水位必须是
`(activeSessionId, lastSequence)` 复合值：先通过 recognition generation，再按 session 切换
或比较 sequence，新 session 原子重置 sequence，不能用跨会话单一 `lastSequence`。
翻译去重若暂时保留 Set，至少改为 256–512 项的有界 LRU；C1 的 `Request` 分开保存
`requestKey` 与原始 `eventKeys`，队列中、active 和 retry 中的 event key 必须 pin，全部完成后
再释放，不能因 LRU 淘汰而接受重复事件。

一般性能积压不能假装“无损且有界”。若 stable 队列达到硬上限，应明确暂停翻译并提示
用户更换更快模型，而不是无限追赶，也不引入磁盘队列。

#### 3.9 partial 使用 latest-only 主线程槽位

ASR partial 和远程翻译 partial 分别使用一个 latest-only 槽位。后台只覆盖最新状态，
主线程最多保留一个待执行 drain；stable/final 继续按顺序直接提交。

```java
pendingPartial.set(latest);
if (partialPosted.compareAndSet(false, true)) {
    mainHandler.postDelayed(drainLatestPartial, 32L);
}
```

`drainLatestPartial` 必须原子取走 latest、重置 `partialPosted`，再检查一次 pending 并按需重新
投递，覆盖生产者恰在 drain 收尾时写入的竞态。ASR 槽位携带 `sessionId + sequence`；主线程
接受每一个 stable 事件时都更新 `(stableSessionId, stableSequence)` 水位，不以是否实际改变
TextView 为条件。drain 只接受 session 更新，或同 session 且 sequence 更大的 partial；新
generation/session 切换时原子重置复合水位。

远程 success、failure、rejection、恢复销毁、初始化失败和用户取消等所有终态，都按
`generation + epoch + requestId` 条件清除待显示 partial，避免误清新请求；失败还要撤掉同
requestId 已上屏的 `draftTranslationText` 并恢复 committed 译文。停止或切换 generation 时
清空槽位并移除 runnable。并发测试必须覆盖 stable/final 先于 delayed drain 执行的情况。

纯 `TextView.setText()` 不再调用 `WindowManager.updateViewLayout()`；只有窗口位置、尺寸、
flags、alpha 或菜单展开状态变化时才提交 WMS 更新。缩放 MOVE 期间不显式调用
`renderSubtitleText()`、`reflowTranslationPage()` 或自建 `StaticLayout`；每个 MOVE 最多一次
`WindowManager.updateViewLayout()`，`ACTION_UP/CANCEL` 后两个 helper 各调用一次。若 trace
仍显示同一帧多个 WMS 更新，再用 `postOnAnimation` 合并，不预先增加这一层调度。

验收：人工阻塞主线程 500 ms 后只显示最新 partial，不逐条回放旧草稿；stable/final 不被
partial 越过；结束时两个 pending slot 均为空且没有 runnable 残留。拖角时每个 MOVE 最多
一次显式 WMS 更新，MOVE 期间三个昂贵 helper 调用为 0，手势结束两个 reflow helper 各一次。

#### 3.10 原文按 Unicode code point 安全裁剪

`renderSourceSubtitle()` 不能直接以任意 UTF-16 下标截取尾部。截点若落在低代理项，应移动到
完整 code point 边界；增加包含 emoji、扩展汉字和普通 BMP 文本的回归测试。该项只修复
确定性乱码，不与 D1/D2 的性能收益绑定。

## 4. 测试计划

### 4.1 JVM 与可控集成测试

- 分块 A/B 的首块失败、重复失败回调和重试顺序。
- SSE 提前 EOF、终止事件、空增量、错误事件、非 2xx、取消和总超时。
- Marian EOS、生成上限、`budget/eosReached/capHit` 指标和 `OUTPUT_TRUNCATED` 不原样重试。
- native loader 抛 `UnsatisfiedLinkError` 后的状态与资源释放。
- 永久熔断后 stable 队列长度不再增长，保存新配置后可恢复。
- endpoint FIFO 的突发容量、硬上限和 PCM 总时长限制。
- partial 合并期间 final 的顺序、sequence 水位线和 generation 隔离。
- 长时间事件去重结构保持有界，仍在队列/重试的 key 不被误淘汰。
- watchdog 只断开所属连接且 `finally` 取消定时任务；测试注入 100–500 ms deadline。
- engine close 后没有存活 watchdog/scheduler；生产 HTTPS 仍使用系统信任和主机名校验，
  普通 HTTP 仍被拒绝。
- graceful stop 的采集线程快照、worker drain 和全部 `StopMode` 调用点分类。
- latest-only drain 收尾竞态、所有终态清槽、pending/runnable 最终归零。
- 原文裁剪不会拆开 surrogate pair。

每个提交都必须通过：

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

### 4.2 真实设备验证

使用同一设备、同一模型、同一 CPU 核心选择和固定音频，每个场景运行约 60 秒。主要记录：

- ASR 首个 partial、endpoint 延迟和队列等待。
- 本地翻译首 token、总 token/s、是否触发 generation cap。
- 远程翻译 headers、首 delta、完整结束和总耗时。
- stable 翻译队列长度、最老请求等待时间和失败恢复次数。
- 字幕主线程待处理 partial 数与 overwritten/applied 计数。
- D1/D2 必须各抓一段 before/after Perfetto，加入 `LinguaLive#partialDrain`、
  `LinguaLive#translationFitsPage`、`LinguaLive#resizeReflow` trace section，并比较
  FrameTimeline/Jank 和 WMS relayout；没有 trace 时不得宣称已经改善掉帧。

不再把温度、整机 CPU 百分比或 RAM 作为本轮主要成功标准，但仍需确认没有永久增长的
队列和未释放的模型实例。

## 5. 提交与回滚边界

建议按以下顺序形成独立提交：

1. `Fix chunked stable request retry identity`
2. `Reject incomplete and overlong remote translation streams`
3. `Prevent truncated Marian translations`
4. `Flush ASR tail and make abort cleanup idempotent`
5. `Bound ASR endpoint backlog`
6. `Bound recognition model lease waits`
7. `Handle native translation initialization failures`
8. `Bound permanent translation failure state`
9. `Coalesce subtitle UI updates and trim Unicode safely`

每个提交必须包含对应测试。若某阶段在设备上回归，可以单独回滚，不应撤销已经验证的
前序正确性修复。

## 6. 完成定义

只有同时满足以下条件，本文才能改为“已完成”；13 项均要有对应证据，不能只以构建成功
代替行为验收：

- A1：四个停止时间点各产生一次 STOP endpoint，采集线程完成 PCM 快照，原文尾句不丢失。
- A2：异常关闭由一次性 cleanup 门闩执行；离线 ONNX 可终止，在线 native decode 无法取消时
  新实例等待会有界失败，不重复释放原生对象。
- A3：六个各 4 秒 endpoint 短时突发保持 FIFO 且不断流，第 7 个或累计 PCM 超过 30 秒时
  明确 overload；backlog 期间 partial 不积压或越过 final。
- B1：SSE 提前 EOF、解析错误或缺少终止事件均不产生正式字幕。
- B2：Marian 无 EOS 不提交，cap 指标来自 Result，`OUTPUT_TRUNCATED` 不对相同输入原样重试；
  固定语料 P95 满足本节阈值。
- B3：注入 `UnsatisfiedLinkError` 后 `running=false`、原生资源释放、只回调一次 INIT failure，
  且不进入自动重建循环。
- B4：持续 heartbeat 在 `deadline + tolerance` 内失败，旧 watchdog 不误断开后续请求；关闭后
  无存活定时任务；生产 TLS 信任、主机名校验和 HTTP 拒绝行为不弱化。
- C1：分块首块失败、重复 failure callback 和相同文本相邻块均不丢块、不重复。
- C2：永久远程配置错误运行 60 秒后 stable 队列、LRU/水位线和内存占用不持续增长；
  保存有效配置后能够恢复。
- C3：注入短 timeout 后只回调一次租约错误且不打开新模型；旧 native 推理返回后可再次启动。
- D1：500 ms 主线程阻塞后不回放过期 partial；复合水位拒绝旧 partial；所有终态清槽，
  pending/runnable 归零；Perfetto before/after 用于判断实际掉帧收益。
- D2：角缩放每个 MOVE 最多一次显式 WMS 更新且不调用昂贵 helper，手势结束两个 helper
  各一次；若声称改善卡顿，必须提供 Perfetto 或 frame timing 对照。
- D3：原文在 emoji、扩展汉字和 BMP 文本边界裁剪后没有替换符或半个 surrogate。
- 全部 JVM 测试、debug 构建和真实设备固定音频验证通过，README、CHANGELOG 和
  `development-handoff.md` 已同步最终行为。
