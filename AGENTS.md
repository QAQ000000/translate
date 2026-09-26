# 项目约定

- 所有可安装构建均使用已有正式签名，包括 Debug、Release、临时测试版和 androidTest APK。
- 不生成替代密钥，不回退 Android Debug 签名，不通过卸载正式版绕过签名冲突。
- 正式证书 SHA-256：`49aa0f31b4cd3b118294e5f354745c06ad7e23b77aa2ffc6db60d2afa94fdac6`。
- CI 使用 `ANDROID_SIGNING_*` 环境变量；本地 Gradle 可读取用户目录下
  `.android/lingualive-release-signing.txt`。不得打印、提交或复制密钥密码到项目文档。
- 缺少正式签名时停止打包；不需要生成安装包的 JVM 测试应能继续执行。
- 开始开发前阅读 `docs/development-handoff.md`，保留无关的用户改动。
