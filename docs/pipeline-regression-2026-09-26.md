# ASR 到翻译链路修复回归

测试基线：`2cc5972`，在 `339808b` 上修复 Marian 取消生命周期和离线 ASR 队列。
本次由 GPT-6 Sol 子代理独立测试，主代理复核测试差异并验证 APK 构建。

## 目标和结果

| 目标 | 结果与证据 |
| --- | --- |
| 取消和释放互斥，不触碰已释放句柄 | RunGuard 双向并发测试通过：取消中释放等待；释放中取消等待且不执行旧操作。使用假 native 动作验证锁协议。 |
| 旧取消不污染下一次运行 | release 后取消、publish 前取消及下一次运行测试通过。真实 ONNX 调用仍需真机验证。 |
| correction 不能挤掉 endpoint 或触发会话过载 | 同段 correction 替换、满队列 correction 丢弃、endpoint 优先及 FIFO 测试通过。 |
| 出队或停止及时唤醒生产者 | poll、clear 和 signal 路径通过；断言在 5 秒等待超时前退出，停止后不重新入队。 |
| 积压等待有界 | 最老 endpoint 年龄、剩余预算及队列满超时测试通过。 |
| 现有功能回归 | 原有 242 项通过；补充 4 项后共 246 项通过，0 failures/errors。 |
| APK 构建 | `:app:assembleDebug` 成功。 |

执行命令：

```powershell
.\gradlew.bat :app:testDebugUnitTest --rerun --console=plain
.\gradlew.bat :app:assembleDebug --console=plain
git diff --check
```

## 未覆盖与后续

- ADB 已连接 Redmi K20 Pro，设备具备 OPUS-MT-ja-zh 模型。但已安装应用使用正式签名，
  本地 Debug APK 签名不同，不能直接覆盖安装。本次未卸载应用，未运行真机 native 压力测试。
- 没有执行真实音频端到端延迟/准确率测试，也没有调用收费远程接口。
- 子代理未发现可稳定复现的回归。静态检查指出：`offerWithWait` 超时返回附近若恰逢
  abort，调用方仍可能将正常停止报告为过载。该窄时序尚未复现；不将其算作已验证缺陷。
- 后续真机目标：使用同签名测试包，短时重复 Marian draft 取消、stable 接续和停止重启，
  检查 native 崩溃、稳定结果顺序、队列等待与字幕是否恢复。JVM 锁测试不能替代此验证。
