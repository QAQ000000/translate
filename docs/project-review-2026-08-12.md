# LinguaLive 项目多代理审查报告

> 审查日期：2026-08-12  
> 审查范围：流式 ASR 与翻译链路、Android 生命周期与悬浮窗、模型目录与下载安全  
> 审查方式：多代理只读代码审查，未修改业务代码  
> 基线提交：`bbb5aa1 feat: improve realtime captions and model management`

> 当前状态（2026-08-15）：本文保留审查时的历史代码位置和结论，不代表当前分支仍存在全部问题。基线之后至 `1bf9183` 已完成语段隔离、endpoint 保留、采集 generation、FGS 类型保护、下载校验、翻译事件幂等、Unicode 分段、稳定前缀翻译和实时诊断日志等修复。当前链路状态见 [`realtime-chain-optimization-plan.md`](realtime-chain-optimization-plan.md)；第 8 节继续作为边界风险清单，而不是未修复问题计数。

## 1. 结论摘要

本轮没有发现 P0（立即造成大范围数据破坏或可直接利用的严重安全漏洞），但确认了 8 个 P1。当前最值得优先处理的不是继续更换模型，而是修正流式音频的语段隔离、队列背压、停止时序，以及 Android 前台服务状态。这些问题会直接造成重复字幕、长句丢失、停止后仍采集、切换模型卡住等用户可感知故障。

建议按以下阶段实施：

| 阶段 | 内容 | 预期收益 | 成本 |
| --- | --- | --- | --- |
| 第一阶段 | 语段独立 PCM、endpoint 不丢、停止时清积压 | 直接改善字幕正确性和重启速度 | 中 |
| 第二阶段 | 开始/停止 generation、保持 FGS capture type | 消除采集竞态，提高 Android 14/15 稳定性 | 中 |
| 第三阶段 | 下载 hash、断点续传身份校验、manifest 上限 | 避免损坏模型和持久性崩溃 | 中 |
| 第四阶段 | 翻译队列上限、序列化去重、模型加载租约 | 控制长时间延迟和切模型峰值 | 中 |
| 第五阶段 | 标点断句与诊断体验 | 改善翻译上下文和可维护性 | 低至中 |

## 2. P1：优先修复

### 2.1 新语音段混入上一段 PCM

- 位置：`app/src/main/java/app/lingualive/caption/RealtimeRecognitionController.java:217`、`:291`
- 触发条件：第一句 endpoint 后很快开始第二句，第二句长度不足 5 秒。
- 原因：`rollingAudio` 在整个采集会话中不重置，新 segment 的 final 仍截取会话最近 5 秒音频。
- 影响：第二段可能识别成“第一句 + 第二句”，导致上一句重复显示、重复翻译并污染上下文。
- 建议：每个 segment 使用独立 PCM 缓冲；仅在语段开始时复制有限 VAD pre-roll；partial/final 都按当前 segment 的明确 `[start, end)` 范围取样。
- 收益/成本：高收益，中等成本。

### 2.2 推理拥塞时会丢失长句开头

- 位置：`app/src/main/java/app/lingualive/caption/RealtimeRecognitionController.java:374`
- 触发条件：ASR 推理慢于实时速度，容量为 3 的队列被 final 工作项占满。
- 原因：无法删除 partial 时直接淘汰最老 final，而每个 final 只覆盖最近约 5 秒音频。
- 影响：例如 12 秒长句在 5、8、11、12 秒形成 final/endpoint 时，句首可能永久丢失，endpoint 也无法恢复。
- 建议：endpoint 永不可淘汰；按 `(segmentId, endpoint)` 管理队列；合并或替换同段非 endpoint final，并维护最早未提交音频位置。
- 收益/成本：高收益，中等成本。

### 2.3 停止后仍处理旧队列，阻塞重新启动

- 位置：`app/src/main/java/app/lingualive/caption/RealtimeRecognitionController.java:399`、`:471`、`:695`
- 触发条件：存在积压工作时停止识别、切换模型、音源或语言。
- 原因：`close()` 只设置 `running=false`，推理循环仍以 `running || !queue.isEmpty()` 为条件继续清空队列；全局引擎租约因此延迟释放。
- 影响：新控制器长时间显示加载中，旧 native 推理继续消耗 CPU，最坏等待约 35 秒。
- 建议：hard stop 时清除未开始工作，只等待当前 native 调用；为工作项增加 generation/cancel token；租约只绑定真实引擎生命周期。
- 收益/成本：高收益，中等成本。

### 2.4 快速“开始→停止”后仍可能启动采集

- 位置：`app/src/main/java/app/lingualive/caption/MainActivity.java:1318`、`:1557`、`:1705`；`SubtitleOverlayService.java:1504`
- 触发条件：首次启动 `:caption` 进程时，用户在服务进程尚未被枚举前快速点击停止。
- 原因：停止逻辑依赖 `getRunningAppProcesses()`；进程尚不可见时不会发送停止命令，但旧的 `recognition_enabled=true` Intent 仍会由服务执行。
- 影响：用户已经点击停止，麦克风或内部音频仍可能开始采集。
- 建议：`stopRecognition()` 无条件发送已有的 `ACTION_STOP_CAPTURE`；开始和停止命令增加单调递增 generation，服务执行前核对最新 desired state。
- 收益/成本：高收益，低至中等成本。

### 2.5 锁定悬浮窗可能覆盖正在使用的前台服务类型

- 位置：`app/src/main/AndroidManifest.xml:32`；`SubtitleOverlayService.java:244`、`:908`、`:1760`、`:1789`
- 触发条件：麦克风或内部音频识别期间锁定/解锁悬浮窗。
- 原因：采集启动时正确使用 `microphone|specialUse` 或 `mediaProjection|specialUse`，但锁定路径再次调用 `startForeground()` 时仅传 `specialUse`。
- 影响：Android 14/15 或部分 OEM 上，采集行为与当前 FGS 类型不一致，可能被限制或中断。
- 建议：刷新锁定通知时使用 `NotificationManager.notify()`；如必须调用 `startForeground()`，应始终保留当前 capture type 位。
- 收益/成本：高收益，低成本。

### 2.6 超大外部 manifest 可造成持久性 OOM

- 位置：`app/src/main/java/app/lingualive/caption/ModelRepository.java:96`、`:174`；`MainActivity.java:2244`
- 触发条件：导入包含数百 MB `manifest.json` 的模型目录，或直接将其放入模型目录。
- 原因：manifest 被无界读入 `ByteArrayOutputStream`，随后再次构造完整 String 和 JSONObject；扫描在 UI 线程发生，`OutOfMemoryError` 也不会被 `catch (Exception)` 捕获。
- 影响：导入后立即崩溃；文件残留时，每次启动或恢复 Activity 都可能再次崩溃，形成持久性故障。
- 建议：为 manifest 设置硬上限，读取前检查文件长度并限量读取；超限或损坏文件应隔离并在模型页显示诊断。
- 收益/成本：高收益，低成本。

### 2.7 已有非空模型文件绕过 SHA-256

- 位置：`app/src/main/java/app/lingualive/caption/MainActivity.java:1803`
- 触发条件：目标目录存在同名非空文件，catalog 更新、文件被截断或用户手工替换。
- 原因：代码只检查 `isFile()` 和 `length() > 0` 就跳过下载与校验，之后仍写入新 manifest；模型发现也只检查文件非空。
- 影响：损坏、错误版本或不可信文件会显示“已就绪”，随后交给 ONNX/GGUF 等 native 解析器。
- 建议：catalog 提供 hash 时，复用现有文件前必须校验；不匹配时隔离并重新下载；所有推荐下载文件都应提供 hash。
- 收益/成本：高收益，低至中等成本。

### 2.8 主源和备用源可能拼接不同对象

- 位置：`app/src/main/java/app/lingualive/caption/ModelDownloader.java:46`、`:59`
- 触发条件：主源下载部分内容后中断，备用源对 Range 返回 206，但文件版本或返回区间不同。
- 原因：两个源复用同一 `.part`；仅凭 HTTP 206 追加，没有验证 `Content-Range` 起点、ETag、Last-Modified 或源身份。
- 影响：两个不同对象可能被拼成正式模型文件；未配置 hash 的 tokenizer、vocab、配置文件无法发现这种损坏。
- 建议：严格验证 `Content-Range`；用 sidecar 记录 URL、ETag 和期望长度；切源或对象身份变化时从零下载；revision 固定到不可变 commit。
- 收益/成本：高收益，中等成本。

## 3. P2：重要可靠性问题

### 3.1 稳定翻译队列无界

- 位置：`TranslationRequestQueue.java:21`、`SubtitleOverlayService.java:1851`
- 影响：翻译速度低于 ASR endpoint 产生速度时，延迟会持续增大，长时间运行后落后数十秒或数分钟。
- 建议：限制请求数、总字符和最大 queue age；合并相邻 stable 项；超预算时明确降级并记录 dropped count。

### 3.2 纯文本去重会吞掉真实重复内容

- 位置：`TranslationRequestQueue.java:50`、`StreamingTranslationHistory.java:21`、`StableSourceBuffer.java:12`
- 影响：“是的。是的。”、“very very”等合法内容可能只显示一次。
- 建议：以 segment ID、sequence ID 和稳定字符/音频区间做幂等，不要仅凭文本相等或 `endsWith()` 去重。

### 3.3 Marian/Bergamot 加载不可取消

- 位置：`RealtimeTranslationController.java:69`、`:278`
- 影响：快速切换模型时，新旧 controller 可能同时加载两份模型，造成峰值内存和严重卡顿。
- 建议：所有翻译引擎共用可取消加载协议和全局 load lease，旧模型释放完成后再加载新模型。

### 3.4 SHA 失败后的 `.part` 无法正常恢复

- 位置：`ModelDownloader.java:85`
- 影响：完整文件 digest 错误后仍保留完整长度 `.part`；下次请求 `Range: bytes=<size>-` 通常返回 HTTP 416，UI 所称“再次点击可继续”不成立。
- 建议：hash 不匹配时删除或隔离 `.part`，下一次从零开始。

### 3.5 SAF 目录导入缺少资源限制和失败回滚

- 位置：`MainActivity.java:1986`、`:2034`、`:2070`
- 影响：极深、极大或异常 DocumentProvider 可造成栈溢出、磁盘耗尽、长时间不可取消；失败会残留半文件和递增目录。
- 建议：导入到 staging 目录；设置深度、文件数、单文件/总字节上限和 visited document ID；失败清理，成功后原子 rename。

### 3.6 下载和导入没有取消机制

- 位置：`MainActivity.java:1795`、`:1828`、`:327`
- 影响：用户无法停止流量和磁盘写入；旋转或关闭 Activity 后后台线程仍持有旧 Activity 和 `ui`。
- 建议：迁移到 application-scoped executor 或前台 WorkManager，提供 cancel token，并只持有 application context 与不可变参数。

### 3.7 权限 pending 状态在 Activity 重建后丢失

- 位置：`MainActivity.java:206`、`:286`、`:1293`、`:1306`、`:1521`
- 影响：系统权限页期间旋转后，即使授权成功也不会继续启动，只能再次点击。
- 建议：使用 Activity Result API，并把待执行动作保存在 saved state 或 ViewModel。

### 3.8 持久化的 Activity 可见性可能过期

- 位置：`MainActivity.java:292`、`:316`、`:1602`；`SubtitleOverlayService.java:971`、`:1133`
- 影响：主进程异常退出而 `:caption` 继续存活时，`app_foreground=true` 可能长期残留，使字幕持续不可见。
- 建议：使用服务绑定、客户端计数或 Binder death 表达 Activity 生命周期；无客户端时默认显示悬浮窗。

## 4. P3：质量与可诊断性

### 4.1 ASCII 句点被无条件视为句界

- 位置：`SemanticTranslationBuffer.java:67`
- 影响：`3.14`、`v2.0`、`Dr. Smith`、域名等会被错误拆分，破坏 NMT 上下文。
- 建议：结合左右字符、空格、大小写和缩写表判断；优先采用 ASR endpoint 或标点模型结果。

### 4.2 manifest 写入不具备原子性

- 位置：`MainActivity.java:1883`
- 影响：写入期间进程终止或存储故障会截断原有 manifest，使模型从列表消失但权重仍占空间。
- 建议：写同目录临时文件，flush/fsync 并验证可解析后原子替换。

### 4.3 外部 catalog 错误完全静默

- 位置：`ModelCatalog.java:90`、`:94`；`MainActivity.java:2152`
- 影响：JSON、schema、路径、hash 或 32 文件上限问题只表现为“模型没有出现”，用户无法诊断。
- 建议：返回 `LoadResult(catalog, diagnostics)`，模型页显示加载、拒绝和超限数量，并将文件级原因写入 logcat。

## 5. 关键测试缺口

1. 慢推理下 5/8/11/12 秒 final 与 endpoint 的队列拥塞不变量测试。
2. 两段短语音之间短暂停顿，验证第二段 PCM 不含第一段。
3. stop/restart、模型切换、旧队列和全局 engine lease 的时序测试。
4. 快速开始后立即停止，断言 AudioRecord 和 MediaProjection 均未启动。
5. API 34/35 采集期间锁定/解锁，验证 FGS 类型位和音频输入持续不变。
6. 翻译持续慢于 ASR 时的最大队列容量、最大延迟和降级策略测试。
7. 连续相同句子、重复词跨 stable delta 的无损测试。
8. 已有正确/错误 hash 文件、主源中断切备用、错误 Content-Range、HTTP 416 恢复测试。
9. 超限 manifest、损坏 manifest、导入 ENOSPC、深层/循环 DocumentProvider 和失败无残留测试。
10. Activity 重建期间权限、下载、导入和旧 Activity 回收测试。

## 6. 推荐实施顺序

### 第一批：字幕正确性和即时稳定性

1. segment-local PCM 缓冲。
2. endpoint 不可丢及 final 合并策略。
3. stop 清理积压和 generation/cancel token。
4. stable 翻译队列延迟预算。

### 第二批：Android 控制链路

1. 无条件发送 `ACTION_STOP_CAPTURE`。
2. 开始/停止 generation 状态机。
3. 锁定通知不覆盖 capture FGS type。
4. 权限 pending 状态恢复。

实施状态（2026-08-13）：已完成。采集目标状态现在持久化为
`desired_capture_enabled`，由 `SettingsProvider` 原子递增
`capture_generation`；START、STOP、HIDE、权限回调和通知停止均携带并校验代次。
运行状态回调不能覆盖更新代次之后的状态，Activity 前台状态改用 Binder death
恢复，不再持久化 `app_foreground`。已在 Redmi K20 Pro 真机验证 generation 连续递增、
停止后保持 stopped，且没有应用崩溃。

### 第三批：模型可靠性

1. manifest 大小上限。
2. 已有文件 hash 校验。
3. 断点续传对象身份与 Content-Range 校验。
4. SHA 失败重置 `.part`。
5. staging 导入、资源预算、取消和失败回滚。

### 第四批：长期质量

1. sequence-based 去重。
2. 翻译模型统一加载租约。
3. language-aware 断句。
4. catalog/manifest 诊断信息与队列指标。

实施状态（2026-08-13）：翻译请求队列已增加事件 key 幂等回归测试；相同文本但不同
事件不会被文本去重，同一事件重放仍只提交一次，容量过载后未接受的 key 可以在释放
容量后重试。ASR 识别事件现在携带 endpoint reason（`SILENCE | MAX_DURATION | MODEL | STOP`），
强制 12 秒切段不再被当作自然句尾。ASR native hard-stop 的 worker 生命周期已完成：
停止时清空未开始窗口、停止录音并请求 cancel；inference worker 自己负责最终关闭 engine
和释放全局 lease。超过 30 秒只记录“释放延后”，不再从其他线程强制 shutdown 或 release
native 资源，避免 sherpa-onnx 不可取消调用发生并发释放。

## 7. 已确认的安全边界

- 应用已禁用明文网络流量，推荐模型初始 URL 使用 HTTPS。
- `SubtitleOverlayService` 和设置 Provider 均未导出，Provider 还校验调用 UID。
- manifest 中的 entry/files 已进行 canonical containment 检查。
- 常规 SAF 导入不会创建 symlink，因此未将需要 root/ADB 预置 symlink 的情形列为普通可利用漏洞。


## 8. 修复方案复核：当前方案还缺什么

本节针对上一节的实施顺序做第二轮交叉审查，重点关注“修了以后是否引入新的错配、阻塞或回滚失败”。

### 8.1 流式 ASR：取消、分段和队列必须使用同一身份

仅增加 `segmentId` 或 `generation` 不能自动解决旧回调问题。每个音频窗口应同时携带 `sessionGeneration`、`segmentId`、单调 `sequence`、音频起止样本位置和 `endpoint` 标志；ASR、翻译和 UI 提交前都核对这组身份。新会话启动时必须清空旧队列和 assembler，旧 native 回调即使晚到也只能被丢弃，不能写入新字幕。

离线/ONNX 引擎可通过 `RunOptions.setTerminate(true)` 取消，但 sherpa-onnx online/offline API 当前没有可靠的硬取消；因此 `close()` 只能保证“不再接收结果”，不能承诺立即停止 native 调用。实现上应把 native 调用放在可观测的单线程 worker，停止时先标记 cancel、停止录音、清空未开始的窗口，再等待当前调用；若超过预算只能放弃旧 controller 的结果，不能阻塞新会话的创建。对无法取消的引擎应单独计数和报告最长释放时间。

语段缓冲不能在 VAD 命中后简单清空重建。当前需要连续两个 100 ms read 才确认语音，直接重建会丢句首。应显式维护 `IDLE -> CANDIDATE -> ACTIVE`：IDLE 仅保留 300 至 500 ms pre-roll，首个有声块进入 candidate，第二个有声块确认后一次性拼入当前 segment，并用绝对 sample offset 防止重复。endpoint 后下一段 pre-roll 只能来自 endpoint 之后的静音。endpoint 工作未完成前，PCM 需要由 immutable snapshot 或引用计数持有，并设置总 pending audio 预算。

### 8.2 Endpoint 不丢与背压不能互相打架

endpoint 工作项不可淘汰，但也不能无限积压。建议为每个 segment 保留“最早未提交音频位置”，同一 segment 的非 endpoint final 只保留最新版本；endpoint 到达时若队列已满，先合并覆盖同 segment 的 final，再为 endpoint 预留一个槽位。超过总预算时应停止接收新的普通 partial、保留 endpoint，并在 UI 显示一次明确的降级状态。

严格说，有限内存、无损 endpoint 和永不阻塞采集三者不能同时保证。更稳妥的结构是 per-segment scheduler：保存 append-only PCM、一个可替换 partial、`desiredFinalEnd` 和 endpoint marker，worker 总是从 `nextUndecodedSample` 处理最早未覆盖范围。只有新窗口完整覆盖旧窗口时才能替换；最近 5 秒的 endpoint 不能覆盖长句句首。若 endpoint 保留预算仍耗尽，必须进入显式 `OVERLOADED` 或 gap 状态，不能静默 `poll()` 最老 endpoint。

### 8.3 翻译结果必须按 segment/sequence 幂等

翻译队列目前只按文本合并，不能区分真实重复句。翻译请求应携带 `sessionGeneration + segmentId + stableSequence + sourceRevision`；结果提交需满足 generation 仍有效、sourceRevision 未被更新、该 stableSequence 尚未提交。翻译慢时要设置最大排队时长，超时的 draft 可以丢弃，但 endpoint stable 不能静默丢失。

新发现：识别停止目前只使识别 generation 失效，没有同步清空 `StableSourceBuffer`、`SemanticTranslationBuffer` 和翻译 pending queue，也没有使 in-flight translation request 失效。stop/start 后旧 stable prefix 可能拼入新段；若新会话再次说出相同文本，旧翻译结果还可能通过“generation + source string”校验。应分离翻译引擎生命周期与翻译请求 epoch：识别每次 stop/start 都递增 request epoch、清空 source-side pending/draft/queue，但无需卸载翻译模型。

`previousFinalClause` 只能在稳定译文成功提交后更新，不能在 dispatch 时更新；否则请求失败、过期或被降级后会污染下一条 prompt。发生 gap 时必须清空上下文。

### 8.4 停止/重启状态机的额外边界

STOP 需要先原子写入 `desired_capture_enabled=false` 并递增 generation，再发送服务命令；START、STOP、CONFIG、SHOW_OVERLAY 应拆成独立 action。权限回调、通知栏停止按钮、Activity 解绑都必须走同一状态机。`app_foreground` 不应作为持久偏好，应用前台应由绑定客户端、客户端计数或 Binder death 表达。升级迁移时若发现旧的 `recognition_enabled=true`，应默认迁移为 stopped，避免升级后自动录音。

hard stop 的线性化点应定义为：先原子切到 STOPPING 并递增 epoch，再清 offline/online 队列、停止 AudioRecord、调用可用的 native cancel、唤醒 worker。每次 native 调用前后和 listener 回调前都校验 epoch。旧 native 未返回前不能并发释放 recognizer 或让新引擎取得同一个全局 lease；UI 主线程也不能同步等待最长 30 秒。

endpoint 还需要携带原因：`SILENCE | MAX_DURATION | MODEL | STOP`。12 秒强制切分不是自然完句，不应无条件加句号或清除跨段语义；hard stop 默认丢弃 mutable tail，若要保留应另做 graceful flush。

### 8.5 模型下载和导入的完整性边界

续传必须记录源 URL、固定 revision、ETag/Last-Modified、期望总长度和已下载 hash；只有 `206` 且 `Content-Range` 起点等于本地 `.part` 长度时才允许追加。切换主/备用源或对象身份变化时从零开始。最终 SHA 不匹配必须删除或隔离 `.part`，否则下一次可能以完整长度请求 Range 并收到 416。已有目标文件只有在 catalog 提供 hash 且校验通过时才可复用。

manifest 和 SAF 导入应使用 staging 目录、硬性深度/文件数/单文件/总字节预算、取消令牌以及失败回滚；manifest 写入采用临时文件 + fsync + 解析验证 + 原子替换。catalog 解析不能静默吞错，应向模型页返回文件级诊断。

## 9. 方案副作用与控制措施

| 方案 | 可能副作用 | 控制措施 |
| --- | --- | --- |
| 丢弃旧窗口/草稿 | 用户看不到低置信度中间文字 | 只丢 partial，不丢 endpoint stable；显示一次“追赶中” |
| native 调用不可取消 | 停止后短时间仍占 CPU | 结果 generation 校验；设置释放预算和诊断计数 |
| 翻译队列限时 | 极慢模型下少量字幕跳过 | endpoint 进入独立保留队列；记录 dropped/expired 指标 |
| strict hash/续传 | 旧 catalog 缺 hash 时重新下载 | 对无 hash 的第三方模型显示“未校验”，不假装完整性已确认 |
| staging 导入 | 需要额外临时磁盘 | 导入前检查可用空间，失败自动清理 staging |

## 10. 修复后必须新增的测试矩阵

- 流式：短停顿两段语音、12 秒长句、队列满时 endpoint、旧 generation 回调、停止时 native 调用仍在运行。
- 翻译：同文本连续重复、stable revision 更新、翻译结果晚到、最大 queue age 和 endpoint 保留。
- Android：快速 start/stop、通知停止、权限页旋转、Activity 解绑、API 34/35 FGS 类型、升级迁移旧开关。
- 模型：主源中断切备用、错误 `Content-Range`、ETag/revision 变化、SHA 失败 `.part` 清理、超限 manifest、SAF 导入 ENOSPC 与取消回滚。

