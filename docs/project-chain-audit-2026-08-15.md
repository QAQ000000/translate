# LinguaLive 项目与实时字幕链路审查

日期：2026-08-15

代码基线：`663b583 Harden realtime translation and gate unstable drafts`

范围：音频采集、VAD、流式/滑窗 ASR、稳定化与断句、翻译调度、本地/远程翻译、悬浮窗、模型下载、多语言和测试体系。

## 1. 总结

当前项目已经具备可用产品的主体，不需要重写。模型发现、ASR/翻译目录隔离、下载校验、
远程 SSE 完整性、Marian 截断检测、字幕草稿/正式结果区分和真机诊断都已经形成明确边界。

剩余问题主要不在模型 token 速度，而在四个工程边界：

1. 停止、异常和模型切换时，采集线程、推理线程和主线程之间没有完整的 drain/abort 协议。
2. endpoint 与 stable 翻译被声明为“不可丢”，但现有队列要么过早停止整条链路，要么实际无限增长。
3. catalog 和 HY-MT 声明了几十种语言，UI 和远程 prompt 却只允许少数固定语言。
4. 高频 partial 每次都投递主线程并触发测量/布局，尚未做到 latest-only；风险明确，但实际掉帧仍需 Perfetto 证明。

建议先修正确性和有界性，再扩语言，最后才做类拆分和 APK 模块化。不要继续优先优化翻译 token/s；
NHK 真机数据已经表明本地翻译通常低于 0.5 秒，首译延迟主要来自 ASR 上下文窗和 endpoint。

## 2. 当前链路

```text
Microphone / Playback Capture
  -> 16 kHz mono PCM
  -> Silero VAD (失败时 AdaptiveEnergyVad)
  -> offline 1 s partial + 4 s correction + full endpoint
     或 online Zipformer cumulative partial + model endpoint
  -> StreamingTranscriptAssembler
  -> RecognitionEvent(sessionId, sequence, stable, endpoint, reason,
                      draftTranslationReady)
  -> StableSourceBuffer + SubtitlePunctuation
  -> SemanticTranslationBuffer
  -> TranslationRequestQueue(stable FIFO + latest draft)
  -> RealtimeTranslationController(latest request)
  -> Qwen / Marian / Bergamot / Anthropic SSE
  -> committedTranslationText + draftTranslationText
  -> overlay TextView / WindowManager
```

链路中“草稿可覆盖、stable 保序”这一方向正确。`663b583` 后，离线 1 秒 partial 只更新原文，
4 秒 correction 才能翻译 draft，endpoint 不再重复提交 draft，随后只提交 stable。

## 3. 已确认的优点

- ASR 和翻译模型分别存放在 `models/asr`、`models/translation`；不会因同名文件互相覆盖。
- `ModelCatalog` 支持内置 catalog 加外部 JSON 覆盖，路径、仓库名、revision、HTTPS URL 和
  catalog 大小都有边界检查。
- 推荐模型必须具备完整下载元数据；核心 ONNX/GGUF 文件已有 SHA-256。下载支持断点续传、
  ETag/Content-Range 校验、临时文件和原子替换。辅助文件的校验缺口见 P1-7。
- `RemoteTranslationEngine` 强制 HTTPS，要求 Anthropic SSE 出现 `message_stop` 或 `[DONE]`，
  delta 后 EOF 不再被当成成功；30 秒总 deadline 的 watchdog 捕获本次 connection 并在
  `finally` 取消。
- Marian 现在使用 96 token 上限并显式返回 `generationBudget/eosReached/capHit`；未见 EOS 的
  输出不会作为成功字幕提交，也不会原样重试。
- `TranslationRequestQueue` 已修复分块重试身份，首块失败、重复 failure callback、相同内容相邻
  chunk 都有 JVM 测试。
- 真机基准覆盖 ReazonSpeech、SenseVoice、在线 Zipformer、Marian 和 Bergamot，详细日志能分离
  ASR、翻译和调度耗时。

## 4. 发现与建议

### P0-1 主动停止必然丢失活动尾句

证据：

- `SubtitleOverlayService.stopRecognition()` 先递增 generation，再清空翻译、语义和 stable source
  缓冲，然后调用 controller `close()`。
- controller 的活动离线 PCM 只存在 `captureLoop()` 的局部 `activeSegmentAudio`。
- `close()` 立即把 `running=false`，清空离线/在线队列，没有 STOP endpoint；在线引擎也没有
  `finishInput()` 控制消息。

影响：用户说话中停止、隐藏悬浮窗或切换模型时，最后一句原文和翻译都会丢失。

建议：新增明确的 `GRACEFUL` 与 `ABORT`。只有用户主动停止走
`RUNNING -> DRAINING -> STOPPED`；模型/语言/音源切换、权限错误、服务销毁走 hard abort。
离线 STOP PCM 必须由采集线程快照并送入 inference worker，在线 STOP 必须在 native owner
线程 `finishInput()`。主线程接收 STOP final 后才能失效 generation；翻译以 3 秒为固定
best-effort drain，超时允许放弃译文，但原文尾句必须提交。

成本/收益：中高成本，最高收益。需要少量可测试的 engine/audio factory，而不是重写 ASR。

### P0-2 采集异常后可能无法取消正在执行的 native 推理

`captureLoop()` 的 `finally` 先把 `running=false`。服务收到异步错误后调用 `close()`，而
`close()` 在 `running` 已为 false 时直接返回，因此 `activeEngine.cancel()` 不会执行。
SenseVoice 可通过 ONNX RunOptions terminate；旧推理若继续占用全局 engine lease，新实例会卡住。

建议：用独立、幂等的 `cleanupStarted`/`abortStarted` 取得清理所有权。所有异常和 close 都执行
停止采集、清队列、cancel、唤醒 worker；native close 仍只由 inference worker 执行，避免并发释放。

### P1-1 ASR 租约可能永久等待

`acquireEngineLease()` 每 100 ms 重试，只要新 controller 的 `running=true` 就没有截止时间。
旧 sherpa decode 没有取消 API；30 秒 shutdown 等待只写日志，不会释放仍由旧 worker 持有的租约。

建议：租约等待增加 35 秒 deadline，超时只报告明确错误，不能强行释放旧 native。lease、时钟和
timeout 应可注入，单测使用 100-500 ms。

### P1-2 离线 ASR 暂时拥塞会直接断流

`PendingRecognitionWindows` 总容量只有 3。队列里都是 final correction/endpoint 时，新 endpoint
无法移除普通 partial，就返回 `OVERLOADED`；调用者直接停止录音。

建议：把 latest partial 与 endpoint FIFO 分开。接受条件明确为
`endpointCount <= 6 && queuedPcmMs <= 30_000`，非 endpoint correction 可替换；超过硬上限才停止。
这能处理影视快速对白的短时突发，又不会伪装成无限无损队列。

### P1-3 stable 翻译队列和去重集合没有真正上限

`TranslationRequestQueue` 达到 24 项或 2400 字符后只设置 `overloaded=true`，随后仍然把 stable
请求加入队列；单测还明确要求容量后保留 30 项。永久配置错误会把 circuit 设为
`Long.MAX_VALUE`，但 ASR 仍继续向 stable 队列写入。`acceptedKeys` 和服务的
`consumedRecognitionEvents` 也按整场播放增长。

影响：长视频、慢模型或无效远程 Key 下，队列和 Set 可持续增长，最终不是“追赶”，而是越来越旧的
字幕或 OOM。

建议：

- 永久错误时停止翻译 stable/draft 生产并清队列，ASR 原文继续显示；保存有效配置后重置。
- 一般性能过载达到硬上限时明确暂停翻译，提示更换更快模型，不做磁盘队列。
- 事件去重改为 `(sessionId,lastSequence)` 水位；翻译 key 使用 256-512 项 LRU，但队列、active、
  retry 中的 key 必须 pin 到完成。

### P1-4 native `LinkageError` 不在错误边界内

识别 `captureLoop()` 只捕获 `Exception`；翻译 controller 初始化只捕获 `Exception` 和
`OutOfMemoryError`。ABI 不匹配、缺失 symbol 或 native loader 失败会抛 `UnsatisfiedLinkError`，
UI 可能保持“加载模型”，字幕进程也可能退出。

建议：两条链路分别捕获 `LinkageError`，映射为 INIT / `RUNTIME_UNAVAILABLE` / 不可重试，清理已创建
资源并只回调一次。不要笼统吞掉全部 `Throwable`。

### P1-5 catalog 多语言能力没有贯通到 UI 和远程翻译

HY-MT catalog 声明 30 多种语言，SenseVoice 也声明阿拉伯语、俄语、泰语、越南语等；但
`MainActivity` 的输入语言固定为 `auto/zh/yue/en/ja/ko`，目标语言固定为
`zh-CN/en/ja/ko`。服务的输入语言归一化和远程 `languageName()` 同样只识别这几个值。

影响：外部模型即使在 manifest 声明法语、西班牙语、俄语等能力，用户也无法选择；远程模型的
通用能力也被 UI 限制。这是当前“动态模型”和“多语言”之间最大的契约断层。

建议：从已选 ASR/翻译模型的 manifest capabilities 动态生成 BCP-47 语言选项；远程模型提供常用
语言列表加自定义语言代码。内部始终保存规范化代码，显示名称放资源表。第一版只需覆盖 catalog
已经声明的语言，不需要引入完整 Locale 数据库。

### P1-6 高频 partial 没有 latest-only 主线程槽位

每个 ASR partial 和每个远程 SSE partial 都各自 `mainHandler.post()`。远程回调最快约每 40 ms 一次，
每次都会更新 translation、构建 `StaticLayout` 并走 overlay layout；主线程繁忙时会排队回放过期文本。

建议：ASR 与翻译各一个 latest-only slot，后台只覆盖最新状态，主线程最多一个 32 ms drain。
stable/final 继续按顺序直接提交，并以 `(sessionId,sequence)`、
`(generation,epoch,requestId)` 水位拒绝旧 partial。只有尺寸/位置/flags 改变才调用
`WindowManager.updateViewLayout()`。

注意：这是源码确认的工作量和顺序风险，不应在没有 Perfetto 前宣称已经造成掉帧。实现前后各抓一段
远程 SSE 和拖角 trace，比较 FrameTimeline、WMS relayout、overwritten/applied partial。

### P1-7 推荐模型的部分辅助文件没有完整性校验

推荐 catalog 中仍有 8 个远程文件没有 SHA-256：SenseVoice 的 `am.mvn/config.yaml/`
`configuration.json/tokens.json`，以及 OPUS-MT-en-zh 的 `config.json/source.spm/target.spm/`
`vocab.json`。`ModelDownloader` 在文件没有 SHA 时，读到 EOF 就直接 rename；即使响应声明了
Content-Length，也没有验证最终下载字节数等于 total。

影响：TLS 能保护传输通道，却不能识别 CDN/代理中途正常 EOF、上游文件漂移或缓存污染。损坏的词表、
tokenizer 和配置可能直到模型加载或翻译时才暴露，并且 `isVerified()` 只检查文件非空。

建议：推荐模型的每个非 inline 文件都强制 SHA-256；无论是否有 SHA，都在落盘前验证已下载字节数与
可信 `Content-Length/Content-Range total` 一致。外部自定义 catalog 可以允许省略哈希，但 UI 应标记
“未校验来源”，不能把它显示成已验证推荐模型。

### P2-1 原文裁剪可能拆开 UTF-16 surrogate pair

`renderSubtitleText()` 使用任意 UTF-16 下标截取尾部。截点落在 emoji 或扩展汉字代理对中间时，
会显示替换字符。项目已有 `UnicodeText.safeEnd()`，但缺少尾部裁剪的 `safeStart()`。

建议：增加 code point 安全的 tail helper，并覆盖 emoji、扩展汉字和普通 BMP 文本。这是小成本的
确定性正确性修复。

### P2-2 在线背压可能先在 AudioRecord 层丢 PCM

在线队列满后，采集线程在 `offer()` 中最多等待 1.2 秒，此时不再调用 `AudioRecord.read()`；录音缓冲
可能先覆盖未读音频。当前代码不能证明这种等待是无损背压。

建议：队列满即明确过载，或者把 AudioRecord 缓冲扩到超过最大阻塞窗口并用带序号 PCM 做真机连续性
验证。不要仅凭 Java 队列没有丢对象就宣称音频没有丢帧。

### P2-3 发布体积和敏感数据边界

- 当前 debug APK 为 74.72 MiB，release unsigned APK 为 66.60 MiB。主要来自 ORT、sherpa、Bergamot
  和 llama.cpp 四套 native runtime；模型本身不打包在 APK。
- 诊断日志按用户开关写到 `Download/LinguaLive/logs`，其中包含完整识别、prompt 和译文；这是产品需要，
  但应在分享入口继续明确隐私提示，并提供一键清理。
- 远程 API Key 存于私有 SharedPreferences，且应用禁止 backup。对于普通本地工具目前可接受；若以后
  发布给更广泛用户，再迁移到 Android Keystore 包装的加密存储，不必阻塞当前链路修复。

APK 动态 feature 或按 runtime 拆包可以节省初装体积，但会显著提高安装、兼容和测试复杂度。当前四套
runtime 都有真实功能，不建议在核心稳定前模块化。

## 5. 测试与可维护性

当前 JVM 套件有 173 项、28 个 suite，零失败；debug lint 构建成功并报告 47 个 warning、零 error；
release 构建成功。覆盖较好的部分是纯 Java buffer、标点、模型 catalog、下载解压、SSE parser、
恢复策略和字幕历史。

最大的覆盖缺口是 controller/service 生命周期。现有 5 个 instrumentation 类主要是模型探针和 benchmark，
不能证明以下行为：

- 说话中停止时尾句 drain；
- AudioRecord 异常与 native 推理同时发生时 cancel/close 次数；
- 租约超时；
- 永久翻译错误运行 60 秒后队列保持有界；
- stable/final 先于 delayed partial 时不会被旧文本覆盖；
- overlay resize 每个 MOVE 的 WMS/reflow 次数。

建议只为这些边界增加三个小型注入点：`RecognitionEngineFactory`、`AudioSourceFactory`、
`MonotonicClock/Scheduler`。这不是通用架构重写，而是让确定性并发场景可测试。

`MainActivity` 约 4549 行、`SubtitleOverlayService` 约 2939 行，确实增加修改成本；但现在立刻改成多模块、
Clean Architecture 或 Compose 会扩大回归面。先把 controller 生命周期和 UI partial slot 抽成可测试类，
等行为稳定后再按“设置页/模型页/运行状态”和“overlay/recognition/translation coordinator”逐步拆分。

## 6. 分阶段实施建议

| 阶段 | 内容 | 预计成本 | 主要收益 | 风险 |
| --- | --- | ---: | --- | --- |
| A | graceful stop、异常幂等 cleanup、LinkageError、租约 deadline | 3-5 天 | 消除尾句丢失和模型切换卡死 | 中高，需真机停止点测试 |
| B | endpoint FIFO 双限、stable 队列硬上限、永久错误停产、LRU/水位、下载完整性 | 2-4 天 | 长视频和慢模型下保持有界，避免损坏模型被安装 | 中 |
| C | ASR/远程 partial latest-only、resize reflow 收敛、Unicode tail | 2-3 天 | 不回放过期字幕，降低主线程工作量 | 中低，需 Perfetto |
| D | manifest 驱动语言选项、远程自定义 BCP-47 | 2-3 天 | 真正兑现动态模型和多语言能力 | 中，需兼容旧设置 |
| E | 类拆分、资源字符串整理、可选 native runtime 模块化 | 视范围 | 可维护性、国际化、安装体积 | 低优先级且易过度设计 |

## 7. 下一步验收顺序

1. 先实现 A，并用固定音频在 0.3/1/3/7.9 秒停止，证明 STOP endpoint、原文尾句和清理协议。
2. 再实现 B，用可控慢 engine 和无效远程配置跑 60 秒，证明 endpoint 顺序和所有集合/队列有界。
3. 实现 C 后做 before/after Perfetto；没有 trace 时只声称顺序正确，不声称已改善掉帧。
4. 最后实现 D，用 catalog 中至少 `fr/ru/ar/th/vi` 验证选择、兼容检查和远程 prompt。

不建议下一步继续换模型、调整 token 数、增加 LLM 断句器、磁盘翻译队列或服务端音频协议。现有证据显示，
这些都不是当前最高收益点。
