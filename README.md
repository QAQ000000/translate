# LinguaLive 实时字幕

原生 Android 实时字幕工具。语音识别、字幕分段与翻译均在设备端运行；模型不打包进 APK，只有用户启用悬浮字幕时才启动前台服务并加载模型。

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

识别模型建议从 ModelScope 的 `iic/SenseVoiceSmall-onnx` 获取；翻译模型可使用 ModelScope 镜像，缺失时通过系统代理访问 Hugging Face。下载器按 ModelScope -> Hugging Face 的顺序尝试，支持 HTTP Range 续传和 SHA-256 校验。当前运行时支持 SenseVoice ONNX、Marian/OPUS-MT ONNX、Bergamot 和 llama.cpp GGUF。

Bergamot 单向模型使用 `engine: "bergamot"`、`format: "bergamot"`，并将 `config.yml` 设为 `entry`。配置引用的模型、词表和 shortlist 文件也必须全部列入同一目录的 `files`。双阶段模型包将入口放在 `stage1/config.yml`，并提供 `stage2/config.yml`；运行时会自动使用 Bergamot pivot 模式。

HY-MT1.5 直连多语言模型使用 `engine: "llama.cpp"`、`format: "gguf"`。当前保留官方 `HY-MT1.5-1.8B-Q4_K_M.gguf`；单个模型可直接将日语、韩语等语言翻译为简体中文，不经过英语中转。Redmi K20 Pro 使用在线 Zipformer 的 15 条真实日语 endpoint 实测：CPU 4-7 下 P50 1.345 秒、P95 3.504 秒、解码 10.15 token/s；CPU 5-7 则为 P50 1.646 秒、P95 4.328 秒、解码 7.74 token/s。因此 llama.cpp 默认选择四个最高频核心，不应在异构 CPU 上盲目选择全部核心。1.25-bit STQ1_0 与 Q2_0C 变体因实测速度和关键语义均未达到要求，应用不会再将其列入可选模型。

推荐后续默认识别模型为 sherpa-onnx 的中英 Small Zipformer INT8（约 50 MB）；它是真正的在线流式模型。当前 SenseVoice 运行时采用 1 秒 partial 窗口、600 ms partial 间隔、5 秒 final 上下文和 600 ms 静音 endpoint，配合三窗有界队列和前后缀文本拼接，能够降低首字延迟并避免慢推理时直接丢整窗，但不等价于 sherpa-onnx 的状态化在线解码。

## 低内存约束

- 未启用悬浮字幕时不启动 `SubtitleOverlayService`。
- 推理/悬浮服务位于独立 `:caption` 进程。
- 隐藏字幕会停止识别和翻译、释放 ONNX/llama.cpp 资源并结束服务进程。
- 主 Activity 不在 `onCreate` 中触碰 ONNX Runtime 或原生库。

## 构建

```powershell
.\gradlew.bat :app:assembleDebug
```

为明确支持 ARMv8.2 dot-product 的测试设备构建优化版：

```powershell
.\gradlew.bat :app:assembleDebug -PlingualiveArmDotprod=true
```

默认构建不启用该指令集要求，以兼容不支持 dot-product 的 ARM64 设备。

## 可选远程扩展

后续可选的远程 ASR 与翻译服务采用独立协议，不改变当前本地模式。协议草案、
JSON Schema、错误码和 Android 断线状态机见
[`docs/remote-extension/`](docs/remote-extension/README.md)。该扩展尚未接入 APK，
当前构建和运行均不依赖远程服务。

模型下载页提供三档下载源：`自动（魔搭优先）`、`魔搭社区` 和 `Hugging Face`。
自动模式在魔搭失败后才回退 Hugging Face；明确选择单一来源时不会静默切换。
SenseVoice 当前只有与运行时文件结构匹配的魔搭包，因此不提供 Hugging Face 选项。
HY-MT1.5 的两个仓库命名空间不同：魔搭使用
`Tencent-Hunyuan/HY-MT1.5-1.8B-GGUF`，Hugging Face 使用
`tencent/HY-MT1.5-1.8B-GGUF`。
