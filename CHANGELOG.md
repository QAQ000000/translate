# 更新日志

本文记录 LinguaLive 的用户可见变化。版本号与 `app/build.gradle` 保持一致。

## 0.3.19 (34) - 2026-08-15

### 新增

- 增加动态模型目录，ASR、翻译模型和外部目录元数据分开保存。
- 模型下载支持自动、魔搭社区和 Hugging Face 三种来源策略，以及断点续传和 SHA-256 校验。
- 增加 SenseVoice、多语言 Streaming Zipformer、ReazonSpeech 日语 Zipformer、OPUS-MT、Bergamot 和 HY-MT1.5 模型配置。
- 识别模型和翻译模型可以分别选择 CPU 核心。
- 设置页增加实时诊断日志，可分别导出总链路、ASR 和翻译日志。
- 增加可选远程音频 ASR/翻译服务的协议、JSON Schema、错误码和断线状态机文档；APK 尚未接入该音频扩展。
- 增加用户配置的 Anthropic Messages 兼容远程翻译，可填写 HTTPS API 地址、模型名和 API Key，并通过 SSE 流式显示译文。

### 改进

- 识别 partial、稳定前缀和 endpoint 采用独立事件身份，减少重复、漏段和旧回调覆盖新字幕。
- 稳定原文使用语义缓冲后再翻译；翻译队列优先正式字幕，只保留最新草稿。
- 断句与拼接改为 Unicode 安全处理，并区分自然停顿、模型 endpoint、最长语段和主动停止。
- SenseVoice 使用 1 秒 partial、600 ms 更新间隔、4 秒校正窗口和 500 ms 静音 endpoint。
- SenseVoice 的物理分段上限由 12 秒调整为 8 秒，endpoint 最终结果作为当前段的权威稳定结果，降低长段推理和排队延迟。
- Streaming Zipformer 的无 token endpoint 调整为 3 秒，减少影视对白中的过早重置。
- 远程翻译的 stable/draft 输入上限分别调整为 120/64 字符，并记录响应头、首个增量、总耗时和增量数量。
- 悬浮窗支持边角缩放、锁定点击穿透、透明背景、显示顺序切换、调色板和可关闭文字阴影。

### 修复

- 修复翻译运行时失败后长期停留在“翻译就绪”的问题。
- 修复草稿更新导致已提交译文一起消失的问题。
- 修复翻译队列压力下 endpoint、稳定字幕或相同文本的不同事件被错误丢弃的问题。
- 修复开始、停止、权限回调和前台服务之间的代次竞争。
- 修复损坏或来源发生变化的模型文件被错误复用的问题。

### 当前限制

- 模型不打包在 APK 中，首次使用前需要下载或导入。
- SenseVoice 通过滑窗提供低延迟 partial，不是状态化在线 ASR。
- Streaming Zipformer 和 ReazonSpeech Zipformer 在不同内容上的准确率差异较大，仍需按语言和片源选择。
- HY-MT1.5 质量高于轻量传统模型，但体积和延迟也明显更高。
- WebSocket 远程音频扩展目前只有协议文档，尚未接入 Android 客户端或服务端；这不影响已经可用的远程文字翻译。
