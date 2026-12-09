# 参与贡献 · Contributing

简体中文 | [English](#english)

## 报告问题

安全漏洞请通过私密入口报告。[安全政策](SECURITY.md)

其他问题请注明机型、系统及揪咪版本、连接方式和复现步骤。报告误报或漏报时，请指出应用包名、类别和预期结果。分享日志与导出前先移除私人数据。

## 提交改动

在安装 JDK 17 和 Android SDK 后，从 `code/` 运行 `./gradlew :app:assembleDebug`。SDK、NDK 和 CMake 版本由 Gradle 配置选定。推送后运行仓库检查、测试、Lint 和构建。[CI 工作流](.github/workflows/ci.yml)

监测只采集 Android 已产生的证据，记录保存在设备上。应用管理由用户对所选应用发起，结果以系统回读为准。涉及监测或管理行为时，请在真机验收并注明机型、系统和连接方式。

每个 PR 聚焦一项改动。用户可感知的变化写入更新日志。新增依赖请解释用途，并更新许可声明。[CHANGELOG](CHANGELOG.md) · [NOTICE](NOTICE)

贡献按项目的 Apache 2.0 许可证授权。[LICENSE](LICENSE)

<a id="english"></a>

## English

### Report a problem

Report security vulnerabilities through the private channel. [Security policy](SECURITY.md)

For other issues, include the device model, Android and Jiumi versions, connection method and reproduction steps. For missed or false reports, give the app package, category and expected result. Remove private data before sharing logs or exports.

### Submit a change

With JDK 17 and the Android SDK installed, run `./gradlew :app:assembleDebug` from `code/`. The Gradle configuration selects the SDK, NDK and CMake versions. Repository checks, tests, lint and the build run on push. [CI workflow](.github/workflows/ci.yml)

Monitoring records evidence produced by Android and keeps those records on the device. Users initiate changes to their selected app, and Jiumi verifies the resulting state with Android. If you change monitoring or app controls, test on a phone and share the model, Android version and connection method.

Keep each PR focused. Record user-visible changes in the changelog. Explain new dependencies and update license attribution. [CHANGELOG](CHANGELOG.md) · [NOTICE](NOTICE)

Contributions use the project's Apache 2.0 license. [LICENSE](LICENSE)
