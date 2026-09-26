# LinguaLive 开发交接

本文是新开发会话的首要入口，描述当前实现而不是历史设想。文档已经同步到
`0.3.32 (47)` 发布基线；如果当前 `HEAD` 已经包含后续提交，先检查该版本之后的差异，
再更新本文中的状态。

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
| 版本 | `0.3.32 (47)` |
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
- Streaming Zipformer 和 ReazonSpeech 使用状态化在线解码。模型能力、语言和文件结构
  以 `app/src/main/assets/model-catalog.json` 为准。
- 离线推理窗口队列有界且 endpoint 优先，避免慢设备无限积压旧字幕。
  同一语段的旧 correction 会被替换；队列满时优先淘汰 partial、再淘汰 correction，
  correction 本身不会触发会话终止。仅当队列被 endpoint 占满时等待腾出空间，
  等待预算为 `max(0, 3000ms - 最老 endpoint 排队时长)`；仍无空间才报过载。
  这是有界退让，不保证性能持续不足时无限保留音频；停止会唤醒等待并禁止重新入队。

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
  最终结果再提交为正式字幕。
- Responses 请求使用 `instructions`、字符串 `input`、`stream:true`、
  `max_output_tokens:512` 和 `store:false`；只累积 `response.output_text.delta`，
  `response.output_text.done` 仅在没有 delta 时兜底，`response.completed` 才算成功完成。
- `response.incomplete`、`response.failed` 和 `error` 不会提交已累积的半截译文；其中
  `incomplete_details.reason=max_output_tokens` 归类为输出截断。
- 远程 stable/draft 单次输入上限分别为 120/64 字符；本地语义模型仍使用较短的
  48/32 字符策略。
- stable 请求优先且可重试，draft 可替换；旧代次和旧请求的结果不得覆盖新字幕。
- 纯标点请求不会送入翻译模型。

项目边界固定为设备端 ASR 加本地或远程文字翻译。当前不规划远程音频识别、
WebSocket 字幕协议或自托管服务端。

## 4. 核心模块

| 文件 | 职责 |
| --- | --- |
| `MainActivity.java` | 页面、权限、偏好、模型选择、下载/导入、CPU 核心与远程翻译配置 |
| `SubtitleOverlayService.java` | 前台服务生命周期、悬浮窗、链路编排、稳定/草稿字幕和翻译队列 |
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

所有 Java 主代码当前集中在 `app.lingualive.caption` 包。增加新类前先确认能否归入现有
链路；不要仅为了分层而重写包结构。

## 5. 构建与验证

准备 JDK 17、Android SDK 36、NDK `28.2.13676358` 和 CMake `3.22.1`。首次导入
Android Studio 后等待 Gradle 与 native 依赖同步。

```powershell
# JVM 单元测试
.\gradlew.bat :app:testDebugUnitTest

# 兼容 ARM64 调试包
.\gradlew.bat :app:assembleDebug

# 仅用于明确支持 ARMv8.2 dot-product 的设备
.\gradlew.bat :app:assembleDebug -PlingualiveArmDotprod=true

# 安装现有调试包；使用 -r 保留应用数据和已下载模型
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

设备验证至少覆盖：

1. 停止状态不持有音频、ASR 或翻译模型。
2. 麦克风与内部播放捕获都能开始、停止并释放资源。
3. partial 可修订，endpoint 不重复、不漏段，前一页字幕不会被新 draft 清空。
4. 本地翻译与远程 SSE 翻译分别验证；远程模式同时检查无效密钥、超时和重试。
5. 悬浮窗拖动、四边和四角缩放、锁定点击穿透、原文/译文上下切换；菜单“关闭”按钮应停止识别翻译、
   移除悬浮窗并结束 `:caption` 进程，主界面状态回到已停止。
6. 开启诊断后确认总日志、ASR 日志、翻译日志均生成，关闭后不继续写入。

诊断文件位于 `Download/LinguaLive/logs/`。日志可能包含音频识别文字、译文、模型名
和本地路径，分享前必须检查隐私；API Key 不应出现在日志中。

## 6. 最近验证基线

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

- 当前远程 API Key 保存在应用私有 `SharedPreferences`，尚未使用 Android Keystore
  支持的加密存储；共享设备和生产密钥需要谨慎。
- 每次行为变化必须同时更新 README、CHANGELOG 和本文，避免历史方案再次覆盖当前事实。
- 合并或发布前确认本地提交已经推送，且 `git status` 中没有误加入 QA 截图或 UI XML。

### P1：链路验证

- `realtime-pipeline-hardening-2026-08-15.md` 的阶段一已经完成；K20 Pro 的短句、动漫片段和
  43-45 字符日语长句均未 cap-hit。下一步进入 graceful stop 状态机，远程流继续保留实际
  网络中断恢复验证。
- 为远程 SSE 增加可控的本地假服务集成测试，覆盖分片边界、错误事件、空增量、取消和
  非 2xx 响应。现有单元测试主要验证事件解析。
- 继续用固定日语音频比较 SenseVoice、Streaming Zipformer 和 ReazonSpeech；分别记录
  ASR 准确率、endpoint 延迟和翻译首字延迟，不以单次主观观察替代对比。
- 在线 Streaming Zipformer 的 native `finishInput()` 仍需补真实设备尾帧验证；离线 sherpa-onnx
  STOP 尾句和翻译排空已经在 K20 Pro 验收。

### P2：避免过度设计

- 不引入额外断句模型、通用 LLM 断句或复杂动态调度，除非现有日志证明规则链路已经成为
  主要瓶颈。

## 8. 文档状态

- `README.md`：当前用户能力、模型与构建入口，应始终与发布版本一致。
- `CHANGELOG.md`：当前版本的用户可见变化。
- 本文：开发接续的事实来源。
- `realtime-chain-optimization-plan.md`：历史实施方案，部分决策已经被后续实测替代。
- `realtime-pipeline-hardening-2026-08-15.md`：当前待实施的全链路正确性与性能加固计划。
- `project-review-2026-08-12.md`：历史审查与修复记录，不能直接当作未解决问题清单。
- `material3-ui-redesign.md`：UI 设计依据和阶段记录。

开始新任务时，如果文档与代码冲突，以当前代码、测试和设备日志为证据，并在同一任务中
修正文档。
