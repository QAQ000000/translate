# 更新日志

本文记录 LinguaLive 的用户可见变化。版本号与 `app/build.gradle` 保持一致。

## 未发布

### 改进

- 识别草稿与远程翻译增量改为合并投递：主线程每次只渲染最新一帧，不再逐条回放已经过期的草稿；稳定字幕和句末结果仍按顺序直接提交，不会被草稿越过。

### 修复

- 悬浮字幕原文、翻译输入尾句和错误提示改为按 Unicode code point 裁剪；截断点落在代理项对中间时不再显示替换符或半个字符。
- 翻译草稿的尾部裁剪复用同一套安全裁剪逻辑，与识别原文行为保持一致。

## 0.3.22 (37) - 2026-08-16

### 新增

- 增加 Parakeet TDT-CTC 日语 0.6B INT8 识别模型，定位为长句和自动标点质量优先的非默认选项。
- Parakeet 模型支持从魔搭社区或 Hugging Face 下载，并对 ONNX 权重和词表执行 SHA-256 校验。

### 改进

- 模型页展示 Parakeet 在 Redmi K20 Pro 上的实测延迟、存储要求、适用场景和短窗边界限制。
- 日语默认模型仍为体积更小、短窗延迟更稳定的 ReazonSpeech Zipformer INT8。

## 0.3.21 (36) - 2026-08-15

### 修复

- 修复正式版启用 Sherpa-ONNX Streaming Zipformer 或 ReazonSpeech 时，R8 重命名 JNI 配置字段导致识别启动失败的问题。
- GitHub Release 在发布前检查最终 APK 中的 `OnlineRecognizerConfig.decodingMethod` 字段名，阻止 JNI 不兼容构建进入下载页。

## 0.3.20 (35) - 2026-08-15

### 改进

- 用户主动停止字幕时，ASR 会先排空活动尾句，再为翻译保留最多 3 秒的有界完成时间。
- ASR 全局引擎租约增加截止时间；异常、销毁和 native runtime 错误使用幂等中止路径。
- 首次启动和主进程退出时，悬浮窗通过 Binder token 正确恢复前后台可见性。
- GitHub 发布改为按受支持 ABI 独立构建、签名和校验 APK，并附带 SHA-256 校验文件。

### 修复

- 修复主动停止、隐藏悬浮窗时活动尾句及其译文丢失的问题。
- 修复 `UnsatisfiedLinkError` 等 native 链接错误可能越过 ASR/翻译错误边界的问题。
- 修复 WindowManager 添加或更新失败后字幕模型仍在后台空跑的问题。

## 0.3.19 (34) - 2026-08-15

### 新增

- 增加动态模型目录，ASR、翻译模型和外部目录元数据分开保存。
- 模型下载支持自动、魔搭社区和 Hugging Face 三种来源策略，以及断点续传和 SHA-256 校验。
- 增加 SenseVoice、多语言 Streaming Zipformer、ReazonSpeech 日语 Zipformer、OPUS-MT、Bergamot 和 HY-MT1.5 模型配置。
- 识别模型和翻译模型可以分别选择 CPU 核心。
- 设置页增加实时诊断日志，可分别导出总链路、ASR 和翻译日志。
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
