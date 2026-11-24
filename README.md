# LinguaLive 实时字幕

原生 Android 实时字幕工具。语音识别和字幕分段在设备端运行，翻译可选择本地模型或用户配置的远程模型；本地模型不打包进 APK，只有用户启用悬浮字幕时才启动前台服务并加载所需资源。

当前版本：`0.3.33 (48)`。完整更新内容见 `CHANGELOG.md`。

## 主要功能

- 从麦克风或 Android 内部播放捕获持续接收音频。
- 实时字幕、模型和设置页采用卡片布局，集中展示运行状态、音频来源和常用操作。
- 流式显示可修正的识别草稿，并将稳定原文送入本地或远程翻译模型。
- 同一字幕单元的文字修订原地更新，换句时上滑淡入；长原文显示当前窗口可容纳的最新尾部。
- 悬浮字幕支持拖动、从边和角调整大小；锁定后点击穿透，不影响视频操作。
- 支持原文/译文上下顺序、18–42 sp 字号、鲜艳预设色、调色板和可关闭文字阴影；采用深色半透明背景，横屏适配底部宽字幕条。
- ASR 与翻译模型分目录保存，可从内置目录下载，也可导入自定义模型和目录元数据。
- 可为识别和翻译模型分别选择 CPU 核心，保留明确选择的小核；Marian 和 Bergamot 默认使用 2 个翻译核心。
- 设置页提供低／标准／高三档人声检测，以及电池优化状态和后台运行设置入口。

## 快速开始

1. 在“模型”页下载或导入一个识别模型；需要翻译时再准备兼容语言方向的翻译模型。
2. 选择输入语言、翻译开关、目标语言和音频来源。
3. 授予悬浮窗权限；使用内部音频时还需要确认系统的屏幕/音频捕获授权。
4. 启动字幕后切换到视频应用。悬浮窗未锁定时可展开菜单，菜单内提供字号、颜色、显示顺序、设置和“关闭”（停止识别翻译并收起悬浮窗）；锁定后触摸事件会传给下层应用。

模型首次加载和切换模型可能需要额外时间。应用未运行字幕时不会加载推理模型。

等待麦克风、内部音频或悬浮窗授权时，旋转屏幕后会继续原来的启动请求；
已经打开的内部音频授权页面不会重复弹出。停止后立即重新启动会创建新的识别会话，
旧会话的排空回调不会再停止新会话。
停止并隐藏后重新显示预览，旧会话排空也会保留新窗口。外观页的“应用到悬浮字幕”
可在未采集时更新字号、颜色、阴影和预览文字；采集中应用外观会保留当前识别文字。
新句草稿翻译失败或被稳定请求抢占时恢复上一条完整译文。在线识别积累至少 2 秒音频后
启用草稿翻译，本地语义缓冲采用 100/64 字符的稳定/草稿阈值；设备持续处理不过来时，
离线识别会跳过过旧积压以追赶当前音频，因此可能漏掉旧片段。

## 模型目录

首次启动会创建互不混用的两个目录：

```text
Android/data/app.lingualive.caption/files/models/asr/
Android/data/app.lingualive.caption/files/models/translation/
```

每个模型使用独立子目录，并提供 `manifest.json`。`files` 必须非空、包含 `entry`，并列出该运行时需要的全部辅助文件；应用只会把全部文件存在且非空的模型标记为已就绪。示例：

```json
{
  "id": "SenseVoice-small",
  "name": "SenseVoice Small",
  "role": "asr",
  "format": "onnx",
  "engine": "onnxruntime",
  "entry": "model_quant.onnx",
  "performance": "多语言兼容；采用滑窗识别",
  "strengths": "自动语种、标点及中英日韩粤语识别",
  "requirements": "约 242 MB；建议 3 个性能核",
  "files": ["model_quant.onnx", "tokens.json"]
}
```

`performance`、`strengths` 和 `requirements` 为可选字段，分别用于在模型选择器中说明性能定位、特长和设备要求。自定义模型未声明这些字段时，应用会根据引擎、语言方向和体积生成通用说明。

官方模型的显示信息、默认优先级、推荐下载仓库、文件列表和 SHA-256 位于
`app/src/main/assets/model-catalog.json`，不再写死在 Activity 中。用户可在下面的目录放入一个或多个同结构 JSON；刷新本地模型后，同 ID 项按文件名顺序覆盖内置目录：

```text
Android/data/app.lingualive.caption/files/models/catalog/*.json
```

外部目录只保存元数据，不与 `asr` 或 `translation` 模型文件混放。下载文件路径必须是安全相对路径，仓库必须使用 `owner/name` 格式，SHA-256 为空或完整 64 位十六进制；单个非法覆盖文件会被忽略，其他目录项仍可使用。未知的自定义模型不要求加入目录，只需保留独立模型文件夹和合法 `manifest.json`。

识别模型可从 ModelScope 获取；翻译模型可使用 ModelScope 镜像，缺失时通过系统代理访问 Hugging Face。下载器支持 HTTP Range 续传和 SHA-256 校验。当前运行时支持 SenseVoice ONNX、sherpa-onnx Streaming Zipformer、Marian/OPUS-MT ONNX、Bergamot 和 llama.cpp GGUF。

下载更新先在独立暂存目录完成文件校验，再发布为新的模型目录；失败不覆盖原有模型，
正在运行的模型也不会被原位改写。模型选择绑定具体目录，因此同 ID 的不同导入版本可以分别选择。
导入保留包内安全的原文件名和相对引用，支持中文、空格；复制失败不会留下可被发现的半成品。

Bergamot 单向模型使用 `engine: "bergamot"`、`format: "bergamot"`，并将 `config.yml` 设为 `entry`。配置引用的模型、词表和 shortlist 文件也必须全部列入同一目录的 `files`。双阶段模型包将入口放在 `stage1/config.yml`，并提供 `stage2/config.yml`；运行时会自动使用 Bergamot pivot 模式。

Bergamot 的 JNI 源码、取消回归和预编译库重建入口已纳入仓库，见
[Bergamot native 构建与验证](docs/bergamot-native.md)。

HY-MT1.5 直连多语言模型使用 `engine: "llama.cpp"`、`format: "gguf"`。当前保留官方 `HY-MT1.5-1.8B-Q4_K_M.gguf`；单个模型可直接将日语、韩语等语言翻译为简体中文，不经过英语中转。Redmi K20 Pro 使用在线 Zipformer 的 15 条真实日语 endpoint 历史实测：CPU 4-7 下 P50 1.345 秒、P95 3.504 秒、解码 10.15 token/s；CPU 5-7 则为 P50 1.646 秒、P95 4.328 秒、解码 7.74 token/s。当前 llama.cpp 默认以 3 个性能核心为目标，核心不足时缩减；性能核心充足时与 ASR 分开，用户可按模型调整。不应在异构 CPU 上盲目选择全部核心。1.25-bit STQ1_0 与 Q2_0C 变体因实测速度和关键语义均未达到要求，应用不会再将其列入可选模型。

当前内置目录提供三类 ASR 选择：

| 模型 | 定位 | 主要限制 |
| --- | --- | --- |
| SenseVoice Small | 多语言兼容优先；中英日韩粤语；滑窗识别 | 约 242 MB，不是状态化在线解码 |
| Multilingual Streaming Zipformer | 真正的在线流式识别；支持日英中等八种语言 | 约 324 MiB，当前为实验模型 |
| ReazonSpeech Zipformer JA INT8 | 日语新闻和技术内容；滑窗离线识别 | 约 162 MiB，仅支持日语，当前接入使用 OfflineRecognizer |

SenseVoice 当前使用 1 秒 partial 窗口、600 ms partial 间隔、4 秒校正窗口和 500 ms 静音 endpoint，并保留 8 秒物理分段上限。Streaming Zipformer 使用 3 秒无 token、600 ms 尾静音和 12 秒最长语音的 endpoint 规则。具体支持语言、文件大小和设备要求以内置模型目录为准。

音频短读会先拼成 100 ms 帧，再交给离线 VAD 或在线识别队列；停止时不足一帧的有效尾音
按实际长度保留，避免设备读取块大小改变断句时间。
在线 Zipformer 在停止解码时另补模型需要的尾部静音上下文；离线 8 秒、在线 12 秒的技术
切段不作为自然句尾，连续语音可以继续累积到语义边界。稳定增量保留实际说出的重复词。

“设置 -> 人声检测”可调整灵敏度：低档减少背景音误判，高档更容易拾取轻声，标准档保留原有
检测行为。适用于 SenseVoice、ReazonSpeech 等离线窗口模型，运行时切换无需重新加载模型；
在线 Zipformer 使用模型自带检测。各档保留 500 ms 静音和 8 秒物理分段上限，实际效果需按片源选择。

若锁屏或切后台后字幕中断，可在“设置 -> 后台运行”查看电池优化状态并打开系统电池设置，
或从应用详情检查厂商提供的自启动、后台活动选项。相关系统设置由用户自行调整。

## 模型下载源

模型下载页提供三档下载源：`自动（魔搭优先）`、`魔搭社区` 和 `Hugging Face`。自动模式在魔搭失败后才回退 Hugging Face；明确选择单一来源时不会静默切换。模型没有对应仓库时，界面不会提供无效的来源选项。

SenseVoice 当前只有与运行时文件结构匹配的魔搭包，因此不提供 Hugging Face 选项。HY-MT1.5 的两个仓库命名空间不同：魔搭使用 `Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF`，Hugging Face 使用 `tencent/HY-MT1.5-1.8B-GGUF`。

续传使用文件摘要或 HTTP 验证器确认对象身份，并核对响应区间和最终长度；无法确认同一
对象时重新下载。连续非法的续传响应会终止该来源的尝试，自动模式随后尝试备用来源。

## 远程翻译

翻译模型选择器提供两个独立的远程选项：“远程模型”使用 Anthropic Messages 兼容接口，“OpenAI 兼容模型”使用 Responses API。两项分别保存地址、模型名和 API Key，切换模型不会覆盖另一项配置。Anthropic 选项保留原 DeepSeek 端点和 `deepseek-v4-flash` 默认值；OpenAI 兼容选项默认 Base URL 为 `https://api.deepseek.com`，默认模型为 `deepseek-flash`。应用不附带 API Key。

远程模式仍在设备端完成音频捕获和 ASR，只把待翻译文字及必要上下文发送到用户配置的接口。两种格式都通过 SSE 增量更新当前译文；OpenAI Responses 模式在 Base URL 后补全 `/responses`，使用 Bearer 认证和 `response.output_text.delta` 事件，并发送 `store:false`。API Key 当前保存在应用私有 `SharedPreferences` 中，不会写入诊断日志，但尚未使用硬件密钥库加密；不要在共享设备上保存生产密钥。

OpenAI Responses 只有收到 `response.completed` 才提交正式译文；仅收到 `[DONE]` 或流中断会按
未完成响应处理。远程翻译可切回本地模型；不同识别事件中重复说出的相同句子仍会分别进入翻译队列。
SSE 按完整事件合并多行 `data:` 后解析。请求不自动跟随重定向，接口地址应直接指向最终
HTTPS 端点；非法密钥字符会得到不含输入值的错误提示，错误消息中的凭证会被移除。

项目只支持设备端 ASR，不规划上传音频的远程识别或自托管服务端。

## 实时诊断日志

“设置 -> 实时诊断日志”默认关闭。开启后，字幕服务运行期间会生成总日志、ASR 日志和翻译日志，保存到：

```text
Download/LinguaLive/logs/
```

日志记录音频窗口、endpoint、识别 partial/final、翻译请求、队列等待、推理耗时和最终字幕，可直接从设置页分享。日志可能包含识别文字、翻译内容、模型名称和本地文件路径；反馈问题前应先检查其中是否有隐私信息。不需要诊断时应保持关闭。

“分享本次日志”会先刷新已写入的内容，再生成包含本次会话全部总链路、ASR 和翻译分卷的
ZIP 快照。分享后继续记录不会改变该快照，停止记录后仍可分享原会话。

## 低内存约束

- 未启用悬浮字幕时不常驻 `SubtitleOverlayService`；分享日志可短暂启动服务生成快照。
- 推理/悬浮服务位于独立 `:caption` 进程。
- 隐藏字幕会停止识别和翻译、释放 ONNX/llama.cpp 资源并结束服务。
- 主 Activity 不在 `onCreate` 中触碰 ONNX Runtime 或原生库。

## 构建

开发环境要求：JDK 17、Android SDK 36、Android NDK `28.2.13676358`、CMake `3.22.1`。当前功能完整的发布 ABI 为 `arm64-v8a`。

所有 APK（包括 Debug、Release、androidTest）及 AAB 一律使用已有正式签名。
Debug 仍保留调试能力，但证书与正式版一致，可覆盖安装并保留数据。
优先配置完整的 `ANDROID_SIGNING_STORE_FILE`、`ANDROID_SIGNING_STORE_PASSWORD`、
`ANDROID_SIGNING_KEY_ALIAS`、`ANDROID_SIGNING_KEY_PASSWORD` 四个环境变量；
未设置这些变量时，读取用户目录 `.android/lingualive-release-signing.txt` 的
`Keystore:`、`Alias:`、`Store password:`、`Key password:` 项。
密钥与密码不进入仓库。打包前检查正式证书指纹，缺少或不匹配时阻止打包，
不产生调试签名或未签名替代包；JVM 单测无需签名。

```powershell
.\gradlew.bat :app:assembleDebug
```

可用 `lingualiveAbi` 显式指定单一架构；不在受支持列表中的 ABI 会直接终止构建：

```powershell
.\gradlew.bat :app:assembleRelease -PlingualiveAbi=arm64-v8a
```

运行 JVM 单元测试：

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

PR 和 `main` 分支推送会通过 `Android Checks` 自动执行 JVM 测试与 Android lint，
保存测试报告。这条检查流程不读取发布密钥、不生成安装包；本地对应命令为：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

为明确支持 ARMv8.2 dot-product 的测试设备构建优化版：

```powershell
.\gradlew.bat :app:assembleDebug -PlingualiveArmDotprod=true
```

默认构建不启用该指令集要求，以兼容不支持 dot-product 的 ARM64 设备。

推送与 `versionName` 一致的 tag（例如 `v0.3.22`）后，GitHub Actions 会按 ABI 独立构建、签名和验证 APK，生成 SHA-256，并创建 GitHub Release。发布签名由仓库 Secrets 提供，不写入源码。当前矩阵只包含 `arm64-v8a`；Bergamot 和其他 native runtime 具备完整的目标 ABI 二进制后，才能扩展矩阵。

## 继续开发

新会话开始前先阅读 [`docs/development-handoff.md`](docs/development-handoff.md)。该文档记录当前基线、核心链路、模块职责、验证命令、已知限制和接续检查清单；历史方案文档不能替代当前状态说明。当前全链路加固任务见 [`docs/realtime-pipeline-hardening-2026-08-15.md`](docs/realtime-pipeline-hardening-2026-08-15.md)。

2026-11-24 全链路审查的 33 项修复、构建与设备验证结果见
[`docs/chain-repair-2026-11-24.md`](docs/chain-repair-2026-11-24.md)。
后续职责提取将模型操作、窗口交互和共享采集状态分开维护，模块边界及最新验证见开发交接。
