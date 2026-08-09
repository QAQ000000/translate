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
  "files": ["model_quant.onnx", "tokens.json"]
}
```

识别模型建议从 ModelScope 的 `iic/SenseVoiceSmall-onnx` 获取；翻译模型可使用 ModelScope 镜像，缺失时通过系统代理访问 Hugging Face。下载器按 ModelScope -> Hugging Face 的顺序尝试，支持 HTTP Range 续传和 SHA-256 校验。当前运行时支持 SenseVoice ONNX、Marian/OPUS-MT ONNX、Bergamot 和 llama.cpp GGUF。

Bergamot 单向模型使用 `engine: "bergamot"`、`format: "bergamot"`，并将 `config.yml` 设为 `entry`。配置引用的模型、词表和 shortlist 文件也必须全部列入同一目录的 `files`。双阶段模型包将入口放在 `stage1/config.yml`，并提供 `stage2/config.yml`；运行时会自动使用 Bergamot pivot 模式。

HY-MT1.5 直连多语言模型使用 `engine: "llama.cpp"`、`format: "gguf"`。当前支持官方 `HY-MT1.5-1.8B-Q4_K_M.gguf`，以及 `Hy-MT1.5-1.8B-1.25bit.gguf` STQ1_0 版本；单个模型可直接将日语、韩语等语言翻译为简体中文，不经过英语中转。Redmi K20 Pro 实测 Q4_K_M 使用 CPU 4-7 时为 9.03 output token/s，因此 llama.cpp 默认选择四个最高频核心，不应在异构 CPU 上盲目选择全部核心。

推荐后续默认识别模型为 sherpa-onnx 的中英 Small Zipformer INT8（约 50 MB）；它是真正的在线流式模型。当前 SenseVoice 运行时采用 5 秒上下文、2 秒重叠、三窗有界队列和前后缀文本拼接，能够降低截词并避免慢推理时直接丢整窗，但不等价于 sherpa-onnx 的状态化在线解码。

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
