# LinguaLive 开发交接

本文是新开发会话的首要入口，描述当前实现而不是历史设想。文档已经同步到
`0.3.33 (48)` 发布基线；如果当前 `HEAD` 已经包含后续提交，先检查该版本之后的差异，
再更新本文中的状态。

`0.3.33 (48)` 包含 `v0.3.32` 之后的全部本轮变化：`ce97d2a` 的链路修复与职责提取、
`3e03826` 的卡片界面及字幕调度调整，以及后续 6 项回归修复。
逐项变化及验证见本文最近验证基线和 `CHANGELOG.md`。

## 1. 新会话先做什么

签名约定：所有版本（含 Debug、临时测试、androidTest）一律使用现有正式签名，
不得因签名冲突卸载用户应用。见根目录 `AGENTS.md` 和 README 构建说明。
Gradle 会读取完整的 `ANDROID_SIGNING_*` 环境变量，或本机用户目录的
`.android/lingualive-release-signing.txt`，并在打包前验证正式证书。

在修改代码前依次执行：

```powershell
git status --short --branch
git log -5 --oneline --decorate
git diff --stat
.\gradlew.bat :app:testDebugUnitTest
```

然后阅读：

1. 本文：当前链路、模块边界和待办。
2. 根目录 `README.md`：用户功能、模型目录和构建入口。
3. 根目录 `CHANGELOG.md`：当前版本的用户可见变化。
4. 与任务直接相关的历史方案；不要把历史方案中的“待实施”直接当成当前事实。
5. `realtime-pipeline-hardening-2026-08-15.md`：当前全链路审查结论和实施顺序。

工作区可能包含用户尚未提交的修改。不得为了得到干净状态而运行
`git reset --hard`、`git checkout --` 或删除未确认文件。

## 2. 当前基线

| 项目 | 当前值 |
| --- | --- |
| 应用 ID | `app.lingualive.caption` |
| 版本 | `0.3.33 (48)` |
| 最低 Android | API 29 |
| 目标 Android | API 35 |
| 编译 SDK | API 36 |
| Java | 17 |
| 发布 ABI | `arm64-v8a`（GitHub Actions 按 ABI 独立构建） |
| NDK | `28.2.13676358` |
| CMake | `3.22.1` |
| 主进程 | 设置、模型管理和页面 UI |
| `:caption` 进程 | 音频、ASR、翻译、诊断和悬浮字幕 |

本地 ASR 和本地翻译模型不打包进 APK。模型位于应用外部文件目录的
`models/asr` 和 `models/translation`，目录元数据独立放在 `models/catalog`。

## 3. 当前实时链路

```text
麦克风 / Playback Capture
  -> 16 kHz 单声道 PCM 与 VAD
  -> ASR partial / stable / endpoint
  -> StreamingTranscriptAssembler 与 StableSourceBuffer
  -> 断句、标点和语义翻译缓冲
  -> 本地翻译引擎或 Anthropic Messages / OpenAI Responses 远程翻译
  -> committed/draft 双缓冲
  -> 可拖动、缩放和锁定穿透的悬浮字幕
```

### 识别

- SenseVoice 是滑窗离线识别：1 秒 partial 窗口、600 ms partial 间隔、4 秒校正窗口、
  500 ms 静音 endpoint、8 秒强制物理分段。
- SenseVoice 中非 endpoint 的 final 只用于校正草稿；endpoint final 是该段的权威稳定
  结果，避免中间 stable 与最终识别互相重复或覆盖。
- `MAX_DURATION` 是技术边界，不是自然句尾，不应无条件补标点或清空跨段语义。
- 离线 8 秒切段保留活动语音的滞回状态和待确认静音计数；下一物理段不重放旧 PCM，
  已确认连续语音的短尾段可在停止时提交。在线 12 秒硬切单独发送 `MAX_DURATION`，
  native 静音端点仍发送 `MODEL`；硬切和停止先补 660 ms 静音排空模型尾部上下文。
- SenseVoice 的 RunOptions 发布、取消和摘除释放使用独立短锁，取消状态在特征提取后、
  native 推理前再次检查，避免关闭后调用及发布前漏取消。
- Streaming Zipformer 使用状态化在线解码；当前 ReazonSpeech 接入使用
  `OfflineRecognizer`，走与 SenseVoice 相同的滑窗调度。模型能力、语言和文件结构
  以实际引擎接入与 `app/src/main/assets/model-catalog.json` 为准。
- 离线推理窗口队列有界且 endpoint 优先，避免慢设备无限积压旧字幕。
  同一语段的旧 correction 会被替换；队列满时优先淘汰 partial、再淘汰 correction，
  correction 本身不会触发会话终止。仅当队列被 endpoint 占满时等待腾出空间，
  等待预算为 `max(0, 3000ms - 最老 endpoint 排队时长)`；仍无空间则淘汰最旧任务，
  尝试加入当前窗口并继续采集。worker 在还有后续任务时跳过排队超过 15 秒的窗口，
  以追赶当前音频；持续性能不足时可能漏掉旧片段。停止会唤醒等待并禁止重新入队。
- 在线识别在当前段积累至少 2 秒音频后才将 partial 标为可翻译草稿，识别文字仍可先行显示。
- 离线和在线采集共用 `PcmFrameReader`：把 `READ_NON_BLOCKING` 短读拼成
  1600 样本（100 ms）帧，VAD 连续次数、静音间隔和在线队列容量以完整帧为单位。
  graceful stop 的不足一帧尾音按实际样本数送入离线 STOP endpoint 或在线队列，
  不填充成完整的 VAD 静音区间。
- `vad_sensitivity` 保存低／标准／高档人声检测，分别采用 Silero 启动/维持阈值
  0.70/0.54、0.58/0.42、0.46/0.32；能量回退的门限同步调整。标准档维持原行为，
  在线 Zipformer 不使用此设置。控制器以 volatile 枚举快照逐帧读取，切换不重载模型，
  500 ms 静音及 8 秒物理分段规则保持不变。新档位尚未进行真实噪音片源标定。

### 权限与启停

- Activity 保存 `PendingCaptureStart` 的待授权阶段和采集代次，覆盖麦克风、内部音频
  和悬浮窗授权。恢复后仅继续当前 desired/generation 对应的请求，已打开的内部音频授权
  页面不会在 `onResume()` 中重复启动；不保存或重用 MediaProjection 授权 token。
- graceful stop 保留已有的 ASR 与翻译排空流程；`CaptureStopGuard` 将停止代次贯穿两阶段。
  新启动先取消旧排空、关闭旧控制器及投屏资源，再创建新会话；配置更新不能复用正在排空的控制器。
  停止完成回调使用捕获的停止代次，并在执行清理前检查当前代次。
- 音频类型前台服务启动前检查 `RECORD_AUDIO` 权限；内部音频需要当前投屏对象或新的
  系统授权结果，先提升前台服务类型再创建 MediaProjection。系统拒绝启动时仍走错误状态。
- 重建识别器先清理旧识别状态，再提升新会话前台类型，后续显示窗口时继续使用该类型。
  识别配置拒绝统一关闭识别、翻译和投屏；停止排空完成后按当前窗口是否显示决定保留服务，
  因此 HIDE 后到达的 SHOW 不会被旧回调再次隐藏。
- 设置页显示电池优化豁免与后台活动限制状态，提供系统电池管理和应用详情入口；
  不申请直接电池优化豁免权限，不硬编码厂商私有 Activity。

### 翻译

- 本地引擎：Marian/OPUS-MT ONNX、Bergamot、llama.cpp GGUF/HY-MT1.5。
  Marian 的 RunOptions 发布、取消与释放使用独立短锁，推理期间不持有该锁；
  控制器的请求取消状态在开始、分词后和解码循环检查，防止取消早于句柄创建时漏掉。
  草稿翻译仅对远程和 Marian 启用，Bergamot/GGUF 只提交稳定文本。
- 远程引擎在翻译模型列表中有两个独立模型项：Anthropic Messages 项配置完整 HTTPS
  端点，OpenAI Responses 项配置 Base URL；两项使用不同的偏好键保存地址、模型名和
  API Key。OpenAI 项默认 Base URL 为 `https://api.deepseek.com`、默认模型为
  `deepseek-flash`，请求时自动在 Base URL 后补 `/responses`。应用不附带密钥。
- 远程翻译只发送识别文字和必要上下文，不发送音频；SSE 增量译文会更新当前 draft，
  最终结果再提交为正式字幕。译文按当前字幕单元替换显示，草稿不与旧正式译文拼接。
  新字幕单元的草稿另行保留上一条 committed 译文，
  请求失败或稳定请求抢占草稿时回退到该完整译文，直到新稳定结果替换它。
- Responses 请求使用 `instructions`、字符串 `input`、`stream:true`、
  `max_output_tokens:512` 和 `store:false`；只累积 `response.output_text.delta`，
  `response.output_text.done` 仅在没有 delta 时兜底，`response.completed` 才算成功完成。
  仅收到 `[DONE]` 也按缺少完成事件的 EOF 处理。
- `response.incomplete`、`response.failed` 和 `error` 不会提交已累积的半截译文；其中
  `incomplete_details.reason=max_output_tokens` 归类为输出截断。
- 远程 stable/draft 单次输入上限分别为 120/64 字符；本地语义模型仍使用较短的
  100/64 字符阈值，优先切分位置从 36 调整为 60；句末仍可立即提交待译尾部。
- 远程草稿要求至少 12 个 CJK 字符或 5 词；包含软分隔或句末边界时，要求降为
  6 个 CJK 字符或 3 词。在线识别的 2 秒草稿门槛与该内容门槛分别检查。
- stable 请求优先且可重试，draft 可替换；旧代次和旧请求的结果不得覆盖新字幕。
- stable 请求按识别事件 key 去重，不按当前在途请求的文字去重，连续重复的独立句子均可入队。
- `StableSourceBuffer.append()` 接收已去重的稳定增量，直接追加以保留实际重复词；
  翻译配置变化不清理识别前缀，新翻译语义缓冲会从当前前缀恢复，避免只翻译后半句。
- 每个翻译配置使用独立的远程缓存实例；旧 worker 迟到回填不能影响新语言或新模型。
- 远程控制器的本地模型匹配返回 false，远程转本地时正常重建控制器。
- 纯标点请求不会送入翻译模型。
- 日语短 endpoint 默认等待 450 ms，未完结助词/动词尾部等待 1200 ms，以
  `ShortEndpointTranslationPolicy` 为准。

### 模型安装与诊断分享

- 下载使用按目录项内容区分的隐藏暂存目录，校验完成后发布到新的独立模型目录；
  更新不原位替换已安装版本。导入使用一次性隐藏暂存目录，失败只清理本次复制。
- 选择偏好保存具体目录身份，兼容旧版只保存 ID 的设置。包内保留安全原名，
  不再静默改名中文、空格文件或冲突文件；复制还会检查文档提供者声明的文件长度。
- 续传同时核对对象验证信息、Content-Range 和最终长度；无摘要且无强 ETag 时从零下载。
  无效区间最多清空后重试一次，再交给备用来源，完整性失败不发布 part。
- `DiagnosticLogSession` 索引本会话所有分卷；分享在文件锁内 flush 并生成独立 ZIP。
  share-only 服务启动不创建新记录会话，停止后分享仍使用原会话索引。

### 渲染

- `TranslationPageMeasureCache` 在主线程缓存最多 32 个文本的行数；文字宽度、
  `TextView.getTextMetricsParams()` 或字体内边距改变时清空。可见行数在每次调用时重新判断，
  不缓存分页是否容纳的布尔值，保证菜单展开、字号调整和窗口缩放后结果有效。
- 原文与译文分别按字幕单元标识判断换句，同一单元的文字重写保持原地更新。
  相同原文或译文不重复调用 `TextView.setText()`，但仍更新单元标识和版本。
  取消换句动画时将最新文字立即写回 TextView。性能改进的自动化证据是减少重复测量，
  尚无本轮设备帧耗时数据。
- 原文后缀按实际 StaticLayout 容量截取；首条非空译文按即将显示时的行数分页，
  重新排版时保留最新正式译文尾页。独立 stable 译文不按文字后缀去重。
- 设置页与悬浮窗共享 18–42 sp 字号边界，保存的有效大字号不被设置页截小。
- 默认字号为 18 sp，深色半透明圆角背景下突出译文，原文采用辅助字号。
  横屏默认宽度为安全区域的约 76%；旋转时根据安全区域及锁定状态重新适配窗口。
  不同字幕单元的上滑动画采用 600 ms 冷却，同一单元改写不等待冷却。
- 菜单和色条的可点击区域不参与缩放命中；外观应用使用独立 action，未采集时可更新预览，
  采集中只更新外观。窗口重建的四个几何键统一通过 SettingsBridge 读取。

项目边界固定为设备端 ASR 加本地或远程文字翻译。当前不规划远程音频识别、
WebSocket 字幕协议或自托管服务端。

## 4. 核心模块

| 文件 | 职责 |
| --- | --- |
| `MainActivity.java` | 页面、权限、偏好、模型选择与操作入口、CPU 核心及远程翻译配置 |
| `ModelManager.java` | 模型目录与发现、下载、导入、校验发布和引擎健康检查 |
| `ModelManagementController.java` | 后台模型任务调度、互斥、进度、失败结算及完成结果消费 |
| `SubtitleOverlayService.java` | 前台服务生命周期、识别翻译编排、稳定/草稿字幕和翻译队列 |
| `OverlayWindow.java` | 窗口 View、位置尺寸、菜单、触控、锁定、外观及文本容量测量/渲染 |
| `RealtimeRecognitionController.java` | AudioRecord、VAD、离线窗口调度、在线 ASR 输入与 endpoint |
| `StreamingTranscriptAssembler.java` | partial/final/endpoint 的段内修订和稳定文本装配 |
| `StableSourceBuffer.java` | 已提交原文与可变尾部，防止修订清空历史 |
| `SemanticTranslationBuffer.java` | 跨 ASR 段积累翻译语义并控制提交边界 |
| `RealtimeTranslationController.java` | 本地/远程引擎生命周期、请求合并、流式回调和失败分类 |
| `RemoteTranslationEngine.java` | Anthropic Messages / OpenAI Responses SSE 客户端与网络阶段指标 |
| `TranslationRequestQueue.java` | stable 优先、draft 可替换；stable 队列限制为 24 条或 2400 字符，超限淘汰最早请求并记录诊断 |
| `DiagnosticLogCapture.java` / `DiagnosticTrace.java` | 总链路、ASR 和翻译诊断日志 |
| `ModelCatalog.java` / `ModelRepository.java` | 内置/外部目录解析、动态模型发现和完整性判断 |
| `ModelDownloader.java` | ModelScope/Hugging Face 下载、续传和 SHA-256 校验 |
| `AppSettings.java` | UI、服务和接收器共享的偏好键、模型标识及默认值，保持既有存储值 |
| `CaptureState.java` / `SettingsBridge.java` / `SettingsProvider.java` | 一次读取采集代次、desired 和运行状态；跨进程读写及过期运行状态拒绝 |
| `PendingCaptureStart.java` / `CaptureStopGuard.java` | 权限等待的阶段/代次，以及异步排空回调的失效控制 |

所有 Java 主代码当前集中在 `app.lingualive.caption` 包。增加新类前先确认能否归入现有
链路；不要仅为了分层而重写包结构。

实时字幕、模型和设置页采用统一卡片布局。CPU 默认策略以性能核为候选，
ASR 和 llama.cpp 目标各 3 个核心、Marian/Bergamot 目标 2 个核心；核心不足时缩减，
条件允许时将 ASR 与 llama.cpp 分开。有效用户选择按模型与角色恢复，不强制替换小核选择。

模型后台任务只接收已选模型、语言、CPU 配置和 application 的文档解析器，不持有
Activity 或 View。`ModelOperationCoordinator` 保留进程内任务状态；新 Activity 的
`ModelManagementController` 可继续消费旧任务结果，视图只在当前 Activity 更新。

`OverlayWindow` 的操作与回调均在主线程执行。它持有显示内容的副本，通过回调通知关闭、
打开设置、锁定及容量变化；Service 继续拥有正式/草稿文本结算和翻译队列，容量变化后
由 Service 重新截取尾页。窗口类不接收 Service 实例。

## 5. 构建与验证

准备 JDK 17、Android SDK 36、NDK `28.2.13676358` 和 CMake `3.22.1`。首次导入
Android Studio 后等待 Gradle 与 native 依赖同步。

Bergamot 使用 `app/src/main/jniLibs/arm64-v8a/liblingualive_bergamot.so`；
JNI 维护源、固定依赖重建脚本及取消回归见 `bergamot-native.md`。修改 Bergamot JNI 后，
必须按该文档重建并替换预编译库，仅修改源码不会改变 APK 中的 Bergamot。
其 JNI 源码为 `app/src/main/cpp/bergamot_jni.cpp`，独立重建脚本、固定依赖版本和
不依赖设备的取消回归见 [bergamot-native.md](bergamot-native.md)。不要继续修改
ignored `work/` 中的旧 PoC JNI；应用 CMake 的 llama.cpp 目标不负责重建这个预编译库。

```powershell
# JVM 单元测试
.\gradlew.bat :app:testDebugUnitTest

# 与 PR 检查相同的 JVM 测试和 Android lint；不需要正式签名
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug

# 兼容 ARM64 调试包
.\gradlew.bat :app:assembleDebug

# 仅用于明确支持 ARMv8.2 dot-product 的设备
.\gradlew.bat :app:assembleDebug -PlingualiveArmDotprod=true

# 安装现有调试包；使用 -r 保留应用数据和已下载模型
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

`.github/workflows/android-check.yml` 在 PR、`main` 推送和手动运行时执行测试与 lint，
使用只读仓库权限，不注入签名密钥，不打包；报告保留 7 天。正式签名和发布继续由
`android-release.yml` 负责。涉及一次启停决策的代码使用
`SettingsBridge.getCaptureState()` 的同一快照，不分别读取 desired 和 generation。
共享偏好键归入 `AppSettings`，运行状态值归入 `CaptureState`；底层代码不引用 Activity
中的设置常量。

设备验证至少覆盖：

1. 停止状态不持有音频、ASR 或翻译模型。
2. 麦克风与内部播放捕获都能开始、停止并释放资源。
3. partial 可修订，endpoint 不重复、不漏段，前一页字幕不会被新 draft 清空。
4. 本地翻译与远程 SSE 翻译分别验证；远程模式同时检查无效密钥、超时和重试。
5. 悬浮窗拖动、四边和四角缩放、锁定点击穿透、原文/译文上下切换；菜单“关闭”按钮应停止识别翻译、
   移除悬浮窗并结束 `:caption` 进程，主界面状态回到已停止。
6. 开启诊断后确认总日志、ASR 日志、翻译日志均生成，关闭后不继续写入。
7. 麦克风、投屏及悬浮窗授权页面分别旋转屏幕，确认返回后只启动一次；
   授权等待时停止请求，迟到的允许/拒绝结果均不得改变新会话。
8. 在 ASR 和远程翻译分别忙碌时停止并立即重新开始，连续执行 5 次；
   确认新会话持续出字，旧排空回调不会关闭新投屏或发布“已停止”。
9. Android 14+ 检查录音权限撤销、投屏授权取消与再次启动；每次内部音频新会话使用新的授权结果。
10. 设置页切换三档人声检测，在同一片源分别检查轻声和背景音乐误判；标准档与旧版本比较。
    在线 Zipformer 应继续使用模型自身端点规则。检查后台设置入口以及返回后电池状态刷新。
11. 持续显示相同译文，反复调整字号、菜单和窗口宽高，确认换行与分页一致；性能比较使用相同片源和设备记录帧耗时。

诊断文件位于 `Download/LinguaLive/logs/`。日志可能包含音频识别文字、译文、模型名
和本地路径，分享前必须检查隐私；API Key 不应出现在日志中。

## 6. 最近验证基线

2026-11-24 对 `3e03826` 的 6 项回归完成修复：

- 原文在单行和多行窗口均按实际排版容量显示最新尾部。
- 新字幕单元的草稿不再清空上一条正式译文，失败和稳定请求抢占均可恢复完整译文。
- 设置页和悬浮窗统一为 18–42 sp；有效 CPU 核心选择按保存值恢复，包括显式选择的小核。
- 取消字幕动画时立即显示最新文本；相同文字的新单元仍推进标识与版本，避免后续误滚动。

本轮 51 个测试类、384 项 JVM 测试通过，失败、错误和跳过均为 0；lint 为 0 错误、
41 条警告。Debug、Release、androidTest 构建及三个 APK 的正式证书核验通过。
新增 7 项 JVM 回归覆盖字号边界和 CPU 选择持久化；另从生产源码提取渲染、取消动画
和远程草稿方法，5 组主机回归通过。该主机测试使用模拟 View，不替代 Android 实际动画。
Android 窗口探针从 9 项扩展至 14 项，新增多行尾页、重复文本单元、取消动画、
翻译失败回退和稳定请求抢占检查，经无线 ADB 在 Redmi K20 Pro Premium Edition
（Android 11）全部通过。修复版使用正式签名覆盖安装，设备 APK 摘要与本地构建一致；
复用独立 validation 测试包，默认 androidTest 构建输出已恢复。
测试后恢复原 ReazonSpeech 日语识别、OPUS-MT 日译中和内部音频采集，
返回原视频页面；模型、CPU、外观及窗口几何等 21 项设置核对一致。
停止和恢复使采集代次从 189 正常递增至 191，最终 desired 为 true、运行状态为 running。
构建日志、主机回归和 APK 证书摘要见 `artifacts/review-fixes/2026-11-24/`。
本轮无线设备的安装、14 项探针结果及设置对照见该目录下的 `wireless-device/`。

2026-11-24 全链路审查的 7 项 P1、26 项 P2 已修复，逐项对照见
`chain-repair-2026-11-24.md`。随后完成职责提取，当时结果为 50 个测试类、
377 项 JVM 单测全部通过，
失败、错误和跳过均为 0；lint 为 0 错误、41 条警告。Debug、Release、androidTest
构建通过且正式证书一致，Release 混淆后的 sherpa JNI 字段检查通过。
Bergamot 固定依赖干净重建并替换应用库，ASan/UBSan 下 500 轮竞态及实际队列关闭
回归通过；源码、脚本和限制见 `bergamot-native.md`。

职责提取前后的物理行数（含空行）：

| 文件 | 提取前 | 职责提取完成时 |
| --- | ---: | ---: |
| `MainActivity.java` | 4247 | 3752 |
| `SubtitleOverlayService.java` | 3487 | 2322 |

新增的 9 项模型管理回归覆盖新旧版本独立发布、失败暂存清理、任务互斥、调度失败结算、
Activity 对应控制器重建后的结果消费，以及不重复刷新。清空四个签名环境变量并将 JVM
用户目录设为空目录后，测试和 lint 均通过，记录在
`artifacts/maintainability/2026-11-24/no-signing-checks.log`。

职责提取后的 Android 11 真机回归：

- 9 项窗口回归通过，覆盖布局、触控、显示与隐藏、锁定及前台窗口标志。
- 4 项设置契约检查通过，覆盖采集状态快照、停止代次、过期状态拒绝及待授权失效。
- 真实 ASR 启动后执行 HIDE → SHOW，停止排空后重新显示的窗口仍保留；
  已停止会话的日志 ZIP 仍包含可读取的 3 份日志，源日志保留。
- 原模型、音频来源和外观设置保留。首次打开页面将旧 ASR 模型 ID 迁移为目录标识，
  已核对所选目录的 manifest ID 与原模型一致；其余已记录设置逐项一致。
  测试结束采集代次为 163、状态为 stopped，字幕服务未残留。
- Debug、Release、默认 androidTest 和独立 validation APK 均通过正式证书核验。
  默认测试 APK 已重新构建为 `app.lingualive.caption.test`；设备探针使用独立 validation
  包，未覆盖设备上旧签名的测试包。
- 解锁后完成字幕页横竖屏恢复；真实 SAF 导入过程中观察到“导入中…”及禁用按钮，
  旋转后模型页恢复、任务完成、导入按钮重新可用。OPUS-MT 日译中测试副本的 8 个文件
  SHA-256 全部一致，包含中文和空格文件名。
- 修复 SAF 根目录名称查询：先从 tree URI 构造根文档 URI，再读取 display name，
  避免实际目录名回退成 `imported-model`。新增 `model_import` 真机探针，
  复用真实授权，名称读取与发布名称两项检查通过；成功后释放该测试目录的持久授权。
- 测试生成的 5 个目录均已清理，原模型文件摘要及已记录设置逐项一致，
  旋转设置已恢复，采集代次仍为 163，无字幕服务残留。
  解锁后的证据见 `artifacts/maintainability/2026-11-24/unlocked/`；
  其余探针、配置对照及签名摘要见上级目录。

该机系统文件选择器旋转后会丢失“使用此文件夹”按钮：独立于本应用使用 shell
启动 `ACTION_OPEN_DOCUMENT_TREE`，按钮数量也从旋转前的 1 变为横屏及恢复竖屏后的 0。
取消并重新打开选择器后可继续。本轮自动点按已有目录未能进入，使用选择器“新建文件夹”
进入测试目录后完成实际授权及导入；目录选择阶段的旋转完成确认仍受此系统组件问题限制。
应用页面和导入复制期间的旋转已通过。复现记录见
`artifacts/maintainability/2026-11-24/unlocked/standalone-saf-rotation.json`。

新增工作流已完成本地配置检查，所用 Action 标签存在，已纳入 `ce97d2a`。
远端检查由 `main` 推送触发；发布时同时核对该提交的 Android Checks 与版本 tag 的
Android Release 运行结果。

职责提取前的链路修复真机回归：

- 8 项 Android 实际布局和触控检查通过，覆盖翻译重配、缓存、几何、分页、菜单和外观。
- 真实 ASR 启动后执行 HIDE → SHOW；排空结束后再等待 750 ms，重新显示的服务仍存活。
- 在线 Zipformer native 使用 17、1599、3207 样本静音尾帧，完成右上下文解码、重复
  finish、流重建及 transcribe；该探针不衡量语音准确率。
- 停止服务且诊断开关仍开启时，MediaStore ZIP 包含原会话 3 份日志，逐项读取成功，
  原索引未改变。探针仅清理自己生成的 ZIP，源日志保留。
- 测试结束已停止并隐藏字幕，保留原模型选择、音频来源和外观；记录见
  `artifacts/device-validation/2026-11-24/repair/`。

同日较早阶段：首轮六项修复新增 17 项回归测试，人声检测与测量缓存新增 9 项，
当时 272 项 JVM 单测全部通过，
覆盖本地/远程控制器匹配、固定/随机音频短读与尾帧、旧排空回调失效、待授权状态恢复、
重复文本事件、Responses 完成事件、人声检测预设和分页测量缓存。
当时 Debug 与 androidTest APK 均构建通过且正式证书指纹一致；lint 为 0 错误、41 条警告。

同日补充 Redmi K20 Pro Premium Edition（Android 11 / API 30）真机回归：

- 从设备上的 `0.3.31 (46)` 正式签名版本直接覆盖到工作区 `0.3.32 (47)`，
  模型及原有配置保留。安装前核验了旧 APK、Debug APK 和测试 APK 的正式证书。
- 原生 Silero 探针通过；固定一分钟 NHK 日语片段经真实内部音频采集、ReazonSpeech
  离线识别和 OPUS-MT 日译中，实际显示原文和译文。在线 Zipformer 的内部音频采集也已启动验证。
- 识别运行中从 Anthropic 远程翻译切到本地 OPUS-MT，采集代次及服务进程保持不变，
  未出现空指针崩溃。
- 麦克风模式连续五轮停止后立即启动，操作间隔约 0.8 秒；采集代次从 135 增至 145，
  最后一轮等待 12 秒后仍运行，最终停止正常。
- 内部音频授权窗口旋转后取消可回到已停止，重新请求、旋转并允许后可正常运行。
  麦克风撤权后的 MIUI 应用详情授权流程、悬浮窗设置授权流程均在旋转后恢复，
  返回各只启动一次（分别保持代次 147、从 148 增至 149）。
- 三档人声检测均可保存；离线识别运行中低→高→标准实时生效，
  日志确认采集代次不变且没有新增原生模型加载。
- 电池优化入口打开系统优化列表，后台设置入口打开 MIUI 应用详情；
  临时加入、移出电池白名单后，返回应用分别刷新为“已豁免”“受系统管理”。
- 测试结束已停止并隐藏字幕，恢复原识别模型、远程翻译模型、内部音频来源和系统旋转、
  电池管理及授权状态；临时片源已清理。日志和状态记录在本机
  `artifacts/device-validation/2026-11-24/`。

设备残留的旧 `app.lingualive.caption.test` 使用不同签名，未卸载或覆盖。
本次通过本地 Gradle init 脚本指定独立 `testApplicationId`
`app.lingualive.caption.validation`，仍使用正式签名；项目默认测试包名未修改。

尚未覆盖 Android 14+ 专有的前台服务与投屏限制、远程 SSE 忙碌时的连续重启、
授权结果过期后回传、噪声/轻声标定以及字幕排版帧耗时对比。
上述真机结果仅覆盖本段列出的操作，不替代第 5 节完整设备验收。

2026-09-26：取消与队列边界修复后，246 项 JVM 单测通过；详见
`pipeline-regression-2026-09-26.md`。所有构建已统一正式签名并验证 Debug/androidTest
证书一致，先前测试记录中的签名阻碍已解除；真实 ONNX 取消压力测试仍待执行。

历史提交 `3e91126` 的 Redmi K20 Pro 真实播放内容 A/B 结果（不是本版实测）：

| 指标 | 修改前 | 修改后 |
| --- | ---: | ---: |
| endpoint 推理 P90 | 4.90 s | 2.13 s |
| ASR 队列 P90 | 3.46 s | 0.64 s |
| 说完到字幕等待 P50 | 3.38 s | 1.80 s |

这些数字只作为回归基线，不代表所有模型、设备和片源。比较优化前后时必须使用相同
音频、模型、CPU 核心和构建参数，并优先看 token 速度、首字延迟、队列等待和端到端
字幕延迟，不再把温度或 RAM 当作主要结论。

## 7. 当前限制和下一优先级

### P0：交接与安全

- 当前远程 API Key 保存在应用私有 `SharedPreferences`。2026-11-24 用户明确跳过
  密钥存储改造，不作为本轮任务或后续自动扩展的待办。
- 每次行为变化必须同时更新 README、CHANGELOG 和本文，避免历史方案再次覆盖当前事实。
- 合并或发布前确认本地提交已经推送，且 `git status` 中没有误加入 QA 截图或 UI XML。

### P1：链路验证

- `realtime-pipeline-hardening-2026-08-15.md` 的阶段一已经完成；K20 Pro 的短句、动漫片段和
  43-45 字符日语长句均未 cap-hit。graceful stop 已实现，2026-11-24 补上排空期间重启的
  代次隔离，快速启停和授权页面重建已完成本节列出的真机检查；远程流继续保留实际
  网络中断恢复、忙碌重启和过期授权结果回传验证。
- 为远程 SSE 增加可控的本地假服务集成测试，覆盖分片边界、错误事件、空增量、取消和
  非 2xx 响应。现有单元测试已覆盖事件解析、可控 CallFactory、取消发布竞态和错误
  脱敏；真实网络及双 TLS 服务器重定向检查尚未执行。
- 继续用固定日语音频比较 SenseVoice、Streaming Zipformer 和 ReazonSpeech；分别记录
  ASR 准确率、endpoint 延迟和翻译首字延迟，不以单次主观观察替代对比。
- 在线 Streaming Zipformer 的 native `finishInput()` 已完成三种静音尾帧、重复停止及
  流重建的真机检查，仍需固定语音片段验收句尾准确率；离线 sherpa-onnx STOP 尾句和
  翻译排空已经在 K20 Pro 验收。

### P2：避免过度设计

- 不引入额外断句模型、通用 LLM 断句或复杂动态调度，除非现有日志证明规则链路已经成为
  主要瓶颈。

## 8. 文档状态

- `README.md`：当前用户能力、模型与构建入口，应始终与发布版本一致。
- `CHANGELOG.md`：当前版本的用户可见变化。
- 本文：开发接续的事实来源。
- `chain-repair-2026-11-24.md`：本轮 33 项审查修复及分层验证结果。
- `realtime-chain-optimization-plan.md`：历史实施方案，部分决策已经被后续实测替代。
- `realtime-pipeline-hardening-2026-08-15.md`：当前待实施的全链路正确性与性能加固计划。
- `project-review-2026-08-12.md`：历史审查与修复记录，不能直接当作未解决问题清单。
- `material3-ui-redesign.md`：UI 设计依据和阶段记录。

开始新任务时，如果文档与代码冲突，以当前代码、测试和设备日志为证据，并在同一任务中
修正文档。
