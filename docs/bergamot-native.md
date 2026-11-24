# Bergamot native 构建与验证

应用打包消费 `app/src/main/jniLibs/arm64-v8a/liblingualive_bergamot.so`。
JNI 的唯一维护源为 `app/src/main/cpp/bergamot_jni.cpp` 和
`bergamot_completion.h`。应用原有 CMake 继续构建 llama.cpp 与 SentencePiece；
Bergamot 通过下述独立脚本重建后更新预编译库。

## R03 取消行为

上游 `AsyncService::clear()` 会移除 aggregate queue，且不会调用被移除请求的回调。
旧 JNI 在栈上保存 promise 并永久等待 `future.get()`，使 Java 翻译 worker 和随后排队的
close 无法退出。单阶段和 pivot 都受影响。

现在请求通过共享 completion 等待。取消主动设置异常，回调和取消在同一个短锁内至多结算
一次；回调只捕获 completion，取消返回后到达的回调不访问 JNI 栈或引擎。发布请求与入队
和 clear 串行，消除取消先发生、请求后入队的窗口。

`cancel()` 表示退役当前引擎，与 `RealtimeTranslationController.close()` 的调用方式一致；
后续进入同一引擎的翻译也直接得到取消异常。重启使用新引擎。Native 句柄注册表为每次调用
保留共享所有权，允许取消唤醒翻译后立即关闭；句柄移除后，迟到取消为空操作。

上游 pivot 第一阶段已经运行时，可能在服务开始 shutdown 后继续投递第二阶段。
`tools/bergamot/shutdown-enqueue.patch` 使关闭后的队列拒绝该投递。
正在执行的计算仍由服务析构 join 完成；本修复解决等待和清理挂起，不增加强制中断算子。

## 固定源码与构建

要求 Windows PowerShell 7、Git、tar、NDK `28.2.13676358`、Android CMake `3.22.1`。
默认 SDK 工具位置为 `C:/Android`，可通过 `-NdkDir`、`-Cmake` 指定其他位置。
ABI 为 `arm64-v8a`，API 为 29，Release，静态 libc++，RUY CPU 后端。
只构建 `.so`，不调用 Gradle、adb，不生成安装包或签名。

从仓库根目录执行：

```powershell
pwsh -File .\tools\bergamot\build-android.ps1 -PrepareSources -Install
```

源码与输出默认放在 ignored `work/bergamot-native/` 中。脚本按
`tools/bergamot/sources.json` 中的完整 Git commit 获取 Bergamot、Marian、ssplit、
RUY、cpuinfo、SentencePiece、simd_utils；PCRE2 固定为 10.39 并校验 SHA-256。
simd_utils 即使在配置中关闭，也被上游 ARM 头文件直接引用，因此必须取得源码。
只获取实际需要的依赖，不初始化未使用的测试/GPU 子模块。

另一个必要补丁 `marian-no-submodule-update.patch` 让 Marian 遵守
`GIT_SUBMODULE=OFF`，避免配置时自行切换依赖；`ssplit-ninja.patch` 将生成器和
Ninja 路径传入 PCRE2 子构建，避免 Windows 回退到未安装的 NMake。
脚本应用补丁前检查是否已经应用，
遇到版本不符或补丁冲突会停止，不会 reset、删除或覆盖整个源码目录。

`jni-target.cmake` 在上游定义核心目标后添加 JNI 库；对于已有 PoC 目标，替换其
`SOURCES` 为仓库中的 JNI。构建前再次检查 `compile_commands.json`，要求唯一的
`bergamot_jni.cpp` 编译条目为 `app/src/main/cpp/bergamot_jni.cpp`。
`-Install` 才会把成功构建的库复制到应用的 `jniLibs`；完成后打印 SHA-256。

复用本机既有缓存的命令：

```powershell
pwsh -File .\tools\bergamot\build-android.ps1 `
  -SourceDir .\work\translation-engine-poc\bergamot-build\source `
  -BuildDir .\work\translation-engine-poc\bergamot-build\b -Install
```

上游生成的 build info 和本地编译路径会进入产物，以上流程保证依赖和源码可重建，
不承诺不同目录、不同时间构建得到逐字节相同的库。

## 无设备回归

Linux/WSL 上要求 g++、Bash 和 timeout。从仓库根目录执行：

```bash
bash tools/bergamot/run-host-tests.sh \
  "$PWD/work/bergamot-native/source"
```

也可以将参数替换为既有的 `work/translation-engine-poc/bergamot-build/source`。
脚本默认启用 AddressSanitizer 和 UndefinedBehaviorSanitizer，测试超时会失败。

- `bergamot_jni_test.cpp` 直接编译生产 JNI。测试替换 JNI 字符串接口和异步调度，不加载
  真实模型。覆盖正常翻译与连续请求、单阶段队列清空、pivot 两阶段的队列清空、
  取消前后入队、排队异常、完成/取消各 200 轮竞态、取消/关闭 100 轮竞态、关闭后迟到
  回调和重复回调，并要求所有 native 句柄释放。
- `queue_shutdown_test.cpp` 编译实际依赖源码中的 `threadsafe_batching_pool.cpp` 模板
  实现，验证 pivot 第一阶段在 shutdown 后继续投递时，队列拒绝新请求。测试使用轻量
  backend 声明，不需要编译 Marian 模型。

上述 native 回归没有加载真实模型。主审另行完成 Gradle 打包、正式证书校验和 Android 11
字幕/服务探针，结果见 `chain-repair-2026-11-24.md`。Host 调度回归与 Android arm64
交叉编译分别验证取消链路和目标 ABI；设备上的 Bergamot 模型输出及取消耗时尚未验收。
ThreadSanitizer 在本机 WSL 因 `unexpected memory mapping` 无法启动，没有记为通过。

## 2026-11-24 重建记录

先复用既有 `work/translation-engine-poc/bergamot-build/b` 缓存成功构建，再从固定 commit
在新 `work/bgms` 源码目录和 `work/bgmb` 构建目录完成全部 native 编译。应用预编译库
最终采用后一份干净构建产物，构建目标的唯一 JNI 编译条目指向仓库维护源。

```powershell
pwsh -File .\tools\bergamot\build-android.ps1 `
  -SourceDir .\work\bgms -BuildDir .\work\bgmb -PrepareSources
```

| 对象 | SHA-256 |
| --- | --- |
| 修复前应用库及既有 `b/app` 产物 | `f4ec170fe7c9df06814279a1aa06e57dfed9f9f2b3e8dbb5a546e1d9d609b405` |
| 最终应用库及干净 `work/bgmb/liblingualive_bergamot.so` | `d477ebb22a28d61ac5a61b5a9faaa046e730cb9b54e91aeb4864b47fd0da0299` |
| Debug APK 中经 AGP 去符号后的库，与 stripped_native_libs 输出一致 | `c65d7a597edc31f3cb197893655c6c880662cda67014e390abe29535b0ce8143` |
| `app/src/main/cpp/bergamot_jni.cpp` | `70bf02b27f72c7be705b1f968bd4ab78dc6134d93c022f11451a826e0b788a1b` |
| `app/src/main/cpp/bergamot_completion.h` | `f339be2c6213a320be61bf5efda60032b1de50def04cc9814e352ab77b43d289` |

`llvm-readelf` 确认最终库为 ELF64/AArch64，三个 LOAD 段均按 `0x4000` 对齐，
SONAME 保持 `liblingualive_bergamot.so`，仅依赖 Android 系统的 android/log/dl/m/c 库。
`llvm-nm` 确认六个 Java JNI 入口齐全。

旧 JNI 在相同 fake 调度下，单阶段和 pivot 均复现 clear 后等待不能完成；
旧队列在 shutdown 后的 pivot 投递复现 `assert(!shutdown_)`，退出码 134。
最终生产 JNI 回归及实际已补丁队列回归通过 ASan/UBSan，含 500 轮并发竞态。
