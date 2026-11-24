# 2026-11-24 全链路审查修复

对应本轮六组审查的 7 项 P1、26 项 P2，共 33 项。下文保留修复完成当时
`0.3.32 (47)` 的实现和验证快照；这些变化已纳入 `0.3.33 (48)`，
后续界面、字幕单元和回归修复见 `CHANGELOG.md` 及 `development-handoff.md`。
遵循用户要求，未引入 EncryptedSharedPreferences。

## 修复对照

| 编号 | 实现 | 验证入口 |
| --- | --- | --- |
| R01 | 先清理旧识别器，再提升新采集前台服务类型 | 服务调用顺序；API 30 启停集成；API 34+ 见验证范围 |
| R02 | SenseVoice 短锁协调 options 发布、取消和释放，取消状态持续到会话结束 | `SenseVoiceRunGuardTest` |
| R03 | Bergamot 共享 completion 主动结算取消，迟到回调至多结算一次；重建应用 `.so` | native ASan/UBSan、500 轮竞态、真实队列 shutdown 回归；`bergamot-native.md` |
| R04 | 控制器终止时，在停止接受请求后结算最新请求 ID/source | `RealtimeTranslationControllerTest` 的阻塞旧请求失败用例 |
| R05 | 请求构造前校验密钥头值，错误传递和日志输出前移除凭证 | `RemoteTranslationEngineTest`、控制器 Failure、`DiagnosticTraceTest` |
| R06 | 两种远程格式均关闭自动重定向 | 生产 OkHttp 客户端配置回归 |
| R07 | 新版本在隐藏目录下载校验，再发布到独立目录，保留已安装版本 | `ModelInstallationTest` 的失败更新与旧目录保留用例 |
| R08 | 稳定原文按增量追加，保留边界上的合法重复词 | `StableSourceBufferTest` 的真实 assembler 链路 |
| R09 | 翻译重配不清识别前缀，新语义缓冲从当前前缀恢复 | `OverlayRegressionProbe` 调用真实 `stopTranslation` 和恢复方法 |
| R10 | 排空后按当前窗口显示状态决定是否停止服务 | `ServiceLifecycleProbe` 的真实 HIDE → SHOW |
| R11 | 识别配置失败统一关闭 ASR、翻译及投屏 | `rejectRecognitionConfiguration` 的各拒绝分支 |
| R12 | 四个窗口几何键通过 SettingsBridge 读取 | 真机注入旧 SharedPreferences 几何值后的重建探针 |
| R13 | 在线停止及探测共用 660 ms 尾部静音和排空，避免重复补齐 | `OnlineZipformerEngineTest`；真机 native 三种尾帧长度、重复 finish 和流重建 |
| R14 | 离线技术切段保留语音滞回、静音计数和连续短尾段 | `OfflineAudioSegmentTest` 的三档连续轻声用例 |
| R15 | 在线时长硬切使用 `MAX_DURATION`，静音端点使用 `MODEL` | 在线引擎与事件原因回归 |
| R16 | Call 发布后再次检查该控制器请求的取消状态 | 发布前取消及阻塞 `newCall` 抢占回归 |
| R17 | 翻译配置各持有独立缓存，旧 worker 不能回填新配置 | 真机调用实际 stopTranslation 后模拟旧缓存迟到写入 |
| R18 | GGUF 完整保留 token 文本，只有真实 EOG 设置完成状态 | native 编译及生成循环检查 |
| R19 | SSE 以空行结束事件，多行 data 合并后解析；EOF 不派发未结束事件 | 两种格式多行、注释、完成事件及 EOF 回归 |
| R20 | 续传使用摘要或强 ETag 确认对象，发送 If-Range 并核对验证器 | 本机真实 HTTP 测试，含 ETag 消失及修改时间变化 |
| R21 | 核对区间、响应体及最终长度，未完整时保留 part/meta | 短区间、截断响应及未知总长 HTTP 回归 |
| R22 | 非法续传最多清空重试一次，再尝试备用源 | 持续非法区间、首次非法恢复及备用源回归 |
| R23 | 选择具体目录身份，兼容旧 ID 偏好 | 重复 ID 第二份选择及重建回归 |
| R24 | 包内保留安全原名，拒绝越界和碰撞；核对声明长度 | 中文、空格、相对引用、碰撞和路径检查 |
| R25 | 导入使用发现流程不可见的临时目录，失败仅清理该目录 | 复制中断、空间不足、重试及暂存目录发现回归 |
| R26 | 首条非空译文按未来可见行数分页 | 真机固定高度首条多行 stable 探针 |
| R27 | 缩窗和改字号后重新截取最新正式译文尾页 | 历史回归及真机长句缩窗探针 |
| R28 | 按 StaticLayout 选择能容纳的原文后缀 | 真机 160dp、42sp、单行最新句尾探针 |
| R29 | 独立 stable 译文按事件追加，不按文字后缀去重 | 相同译文及旧页后缀回归 |
| R30 | 菜单和色条区域排除缩放命中 | 纯命中回归及真机真实 View 触控分发 |
| R31 | 外观按钮使用独立 action，未采集时允许更新预览 | 真机外观、颜色、阴影及预览更新探针 |
| R32 | flush 后生成独立 ZIP，仅分享固定快照 | flush 顺序、后续追加不改变 ZIP、读写中断回归；真机 MediaStore ZIP |
| R33 | 持久化会话全部分卷索引，停止后分享恢复原会话 | 完整分卷、索引恢复、URI 别名及旧会话隔离回归；真机停止后分享保留原会话 |

## 验证结果

- JVM：48 个测试类、368 项测试，失败、错误和跳过均为 0；Android lint 为 0 错误、
  41 条警告，与本轮开始时的警告数量一致。
- Debug、Release、androidTest 均构建通过；Release 完成 R8，APK 中
  `OnlineRecognizerConfig.decodingMethod` JNI 字段保留。
- 三种 APK 均使用正式证书
  `49aa0f31b4cd3b118294e5f354745c06ad7e23b77aa2ffc6db60d2afa94fdac6`。
- Bergamot 固定源码干净重建后已替换应用预编译库。ASan/UBSan 下生产 JNI 与可控
  调度回归通过，包括 500 轮竞态和实际队列 shutdown 后投递检查。
- Redmi K20 Pro Premium Edition（Android 11 / API 30）覆盖安装保留模型和配置；
  使用独立正式签名测试包 `app.lingualive.caption.validation`，未改项目默认测试包名。
- `overlay_regression`：8 项检查通过，使用 Android 实际 TextView、StaticLayout 和
  触控分发，覆盖翻译重配、缓存隔离、几何恢复、分页、窄窗菜单和外观预览。
- `service_lifecycle`：真实 ASR 启动后 HIDE → SHOW，旧采集排空后等待 750 ms，
  新窗口服务仍存活，最终停止采集。
- `online_finish`：真实在线 Zipformer 处理 17、1599、3207 样本尾帧，共产生 4 次
  native 解码；重复 finish 不重复补齐，重建流和 transcribe 均完成。输入为静音，
  此项不衡量语音准确率。
- `diagnostic_snapshot`：服务停止且诊断开关仍开启时，通过真实 MediaStore 导出包含
  3 份日志的 ZIP；逐项读取校验后确认原会话索引不变。仅删除探针新建的 ZIP，保留源日志。
- 测试结束服务已停止、字幕已隐藏，识别模型、翻译模型、音频来源和外观配置保留。
  本机日志位于 `artifacts/device-validation/2026-11-24/repair/`。

集成构建命令：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
.\gradlew.bat :app:assembleRelease
```

## 验证范围

Android 14+ 的前台服务类型仍需对应系统设备验收。R06 验证生产客户端关闭重定向，
没有以两台 TLS 服务器执行跨站请求。Bergamot 取消验证使用生产 JNI 与可控异步调度，
本轮设备未安装 Bergamot/GGUF 模型，未把它们记为真实模型设备测试通过。
