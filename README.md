# SnapperX

SnapperX 是一个 LSPosed 模块，给小米原生区域截图加上贴边磁吸、文字识别和翻译。按下截图快捷键后，先框选需要的区域，再直接分享、编辑、保存或复制文字。

截图仍由 `com.miui.screenshot` 完成。SnapperX 在截图进程内调用小米已有的选框、裁剪、OCR 和翻译能力；设置 App 负责开关和界面偏好。

[下载 1.0](https://github.com/Hello4A/SnapperX/releases/tag/v1.0) · [兼容版本](#兼容版本) · [构建](#构建) · [开发文档](docs/README.md)

## 可以做什么

- 普通截图快捷键进入区域截图，选区固定为矩形。
- 创建、缩放和移动选框时，四边可以吸附屏幕边缘。进入阈值为 12dp，释放阈值为 18dp。
- 在原生分享、编辑和保存操作旁增加「识别」「翻译」「截图」。识别结果复制到剪贴板，翻译打开小米原生翻译卡，「截图」关闭区域窗口后拍摄全屏。
- 竖屏右侧依次显示「关闭 / 截图 / 重画 / 分享 / 编辑 / 保存 / 识别 / 翻译」；横屏保留左上角关闭和底部七键。拖动选区时隐藏操作栏，松手后恢复。
- 隐藏选区形状切换和循环教学动画。设置页支持跟随系统、浅色、深色主题，以及 80%–110% 的页面缩放。

文字识别和翻译依赖系统服务及模型。缺少服务、选区没有文字或翻译卡不可用时，相关操作会失败或提示无文字。

## 兼容版本

模块面向 HyperOS 3 / 4、Android 14 及以上的直板手机。需要 Root，以及支持现代 libxposed 模块和 API 102 的 LSPosed 兼容框架。应用本身的 minSdk 为 26，截图适配器只在 API 34+、系统版本和设备形态检查通过后启用。

适配按系统截图组件的 `versionCode` 区分，同为 HyperOS 3 也可能使用不同实现。

| 系统截图 versionCode | 系统 | 验证情况 |
|---|---|---|
| `10602018` | HyperOS 3 | Xiaomi 13（fuxi）/ Android 16 的真机基线，历史验收见测试文档 |
| `10602030`、`10602034`、`10602036` | HyperOS 3 | 已提供版本 profile 和静态结构核验，待对应设备完整回归 |
| `10603037` | HyperOS 4 | 试验适配，待真机验证 |

平板和折叠屏会停用增强。未知补丁只有在完整结构指纹唯一匹配时才会启用；匹配失败则保留原生截图。版本 profile、APK 哈希和描述符记录见[适配矩阵](docs/reverse-engineering/hyperos-3-4-profile-matrix.md)。

## 安装与使用

1. 从 [Releases](https://github.com/Hello4A/SnapperX/releases) 下载 `SnapperX-1.0-release.apk` 并安装。
2. 在 LSPosed 管理器中启用模块，作用域仅勾选「截屏」`com.miui.screenshot`。
3. 打开 SnapperX，确认框架服务已连接，再检查主开关。
4. 重启手机，或重启系统截图进程，使 Hook 和开关状态生效。
5. 使用系统截图快捷键，框选区域后选择需要的操作。

主开关通过 libxposed Remote Preferences 保存，修改后需要重启截图进程。框架服务未连接时，开关不可操作。

如果手机上装过使用调试签名的旧版本，首次安装正式签名版可能需要先卸载旧版，这会清除它的设置。

## 已知限制

当前版本的真机记录集中在 Xiaomi 13 和 `10602018`。横屏布局、无选区与重画状态、加载提示，以及其他版本的完整交互仍需按[测试清单](docs/TESTING.md)复核。构建和单元测试通过不能替代这些检查。

系统升级可能改变混淆符号或私有接口。遇到异常可以关闭模块并重启截图进程；Hook 完整性错误在当前截图进程累计三次后也会自动停用增强，进程重启后重新计数。

## 构建

工具链为 JDK 17、Android SDK Platform 36、Build Tools 36 和 Gradle 8.13。AGP 固定为 8.13.0，Kotlin 固定为 2.1.21。libxposed 编译依赖使用 101.0.0，模块元数据要求框架 API 102。

在 Android Studio 中打开仓库根目录并配置 SDK，或在本机创建不入库的 `local.properties`。配置好 `JAVA_HOME` 和 SDK 后执行：

```powershell
.\gradlew.bat lint test :app:assembleDebug :app:assembleRelease --no-configuration-cache
```

macOS / Linux 使用 `./gradlew`。如果网络环境无法下载 Wrapper，可以安装 Gradle 8.13，再用 `gradle` 执行相同任务。

Debug APK 位于 `app/build/outputs/apk/debug/`。Release 默认生成未签名 APK；发布构建可按[签名说明](docs/RELEASING.md)配置本机密钥。

设备测试需要已连接并授权的 Android 设备：

```powershell
.\gradlew.bat :hook-api:connectedDebugAndroidTest --no-configuration-cache
```

## 目录

| 目录 | 内容 |
|---|---|
| `app/` | libxposed 入口、设置页、远程开关 |
| `hook-api/` | Hook 接口、环境类型和裁剪缓存 |
| `hook-xiaomi/` | HyperOS 3/4 策略、版本 profile、截图交互 |
| `feature-ocr/` | 小米 taiyi / IVisionService OCR 客户端 |
| `feature-translate/` | 小米原生翻译卡调用 |
| `compatibility/` | 进程内熔断与兼容性类型 |
| `docs/` | 当前设计、测试、适配记录和历史归档 |
| `scripts/re/` | 设备信息采集、APK 拉取和 profile 离线核验 |

本机 APK 和反编译材料集中放在 `re-artifacts/`，日志和临时截图放在 `scratch/`。这两个目录和构建缓存、签名密钥都不上传。

## 隐私与边界

SnapperX 不内置 OCR 模型，不将 Bitmap 传给设置 App，也不接入第三方翻译服务。模块不记录截图像素、OCR 正文或译文，诊断仅记录尺寸、长度和状态。小米系统服务自身的日志行为由系统决定，提交问题时应先检查并删去敏感日志。

模块不修改系统 APK，不拦截原始电源或音量按键，不绕过 `FLAG_SECURE`。作用域保持为 `com.miui.screenshot`。

## 许可证与依赖

项目采用 [Apache-2.0](LICENSE)。设置页使用 [MIUIx](https://github.com/compose-miuix-ui/miuix)，Hook 与远程偏好依赖 [libxposed API](https://github.com/libxposed/api) 和 [service](https://github.com/libxposed/service)。第三方归属与历史参考见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
