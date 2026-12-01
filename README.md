# SnapperX

SnapperX 是一个 LSPosed 模块，给小米原生区域截图加上贴边磁吸、文字识别和翻译。截图、选框、保存和编辑继续由系统完成，设置 App 负责开关、主题和页面缩放。

[下载 1.0](https://github.com/Hello4A/SnapperX/releases/tag/v1.0) · [所有发行版](https://github.com/Hello4A/SnapperX/releases)

## 功能

- 普通截图快捷键进入矩形区域截图，创建、缩放和移动选框时可以吸附屏幕四边。
- 识别选区文字并复制到剪贴板，或打开小米原生翻译卡。
- 点击「截图」关闭区域窗口，再拍摄全屏。
- 竖屏右侧显示「关闭 / 截图 / 重画 / 分享 / 编辑 / 保存 / 识别 / 翻译」，横屏保留左上角关闭和底部七键。拖动选区时隐藏操作栏。
- 隐藏形状切换和循环教学动画。设置页支持系统、浅色、深色主题，以及 80%–110% 页面缩放。

## 系统应用依赖

- 文字识别使用「小米AI服务」的 OCR 功能。
- 翻译调用「小米翻译」。

请安装或保留这两个系统应用，并保持启用。如果之前卸载、禁用或冻结过它们，需要先恢复，否则文字识别和翻译可能无法使用。

## 兼容范围

需要 Root、HyperOS 3/4、Android 14 及以上，以及支持现代 libxposed 模块和框架 API 102 的 LSPosed 兼容框架。适配面向直板手机，平板和折叠屏会停用增强。

兼容性按系统「截屏」组件 `com.miui.screenshot` 的 versionCode 区分：

| versionCode | 状态 |
|---|---|
| `10602018` | Xiaomi 13 / Android 16 的真机基线 |
| `10602030`、`10602034`、`10602036` | HyperOS 3 静态适配，待对应设备完整回归 |
| `10603037` | HyperOS 4 试验适配，待真机验证 |

未知补丁只有在完整结构指纹唯一匹配时才启用，匹配失败则保留原生截图。其他版本、横屏和部分交互状态仍需真机复核。

## 安装

1. 确认「小米翻译」和「小米AI服务」已安装，且未被禁用或冻结。
2. 从 [Releases](https://github.com/Hello4A/SnapperX/releases) 下载并安装 `SnapperX-1.0-release.apk`。
3. 在 LSPosed 管理器中启用模块，作用域仅勾选 `com.miui.screenshot`。
4. 打开 SnapperX，确认框架服务已连接、主开关已打开，然后重启手机。
5. 使用系统截图快捷键框选区域，再选择所需操作。

修改主开关后需要重启截图进程。安装过调试签名旧版的设备可能需要先卸载旧版，这会清除旧设置。

## 构建

使用 JDK 17、Android SDK Platform / Build Tools 36、Gradle 8.13。配置好 `JAVA_HOME` 和 Android SDK 后，在仓库根目录执行：

```powershell
.\gradlew.bat lint test :app:assembleDebug :app:assembleRelease --no-configuration-cache
```

macOS / Linux 使用 `./gradlew`。如果 Wrapper 下载失败，可用本机 Gradle 8.13 执行相同任务。APK 输出在 `app/build/outputs/apk/`。

Release 默认不签名。需要签名时，先用 JDK 的 `keytool` 创建密钥，再在根目录创建本机 `keystore.properties`：

```properties
storeFile=.signing/snapperx-release.jks
storePassword=填写密钥库密码
keyAlias=snapperx
keyPassword=填写密钥密码
```

密钥和密码文件均被 Git 忽略。后续版本需要沿用同一套密钥，请离线备份。

## 源码

| 模块 | 内容 |
|---|---|
| `app` | 模块入口、设置页和远程开关 |
| `hook-api` | Hook 接口和裁剪缓存 |
| `hook-xiaomi` | HyperOS 3/4 适配、版本 profile 和截图交互 |
| `feature-ocr` | 小米系统 OCR 客户端 |
| `feature-translate` | 原生翻译卡调用 |
| `compatibility` | 兼容性类型和进程内熔断 |

模块不修改系统 APK，不绕过 `FLAG_SECURE`，不记录截图像素、OCR 正文或译文，也不接入第三方翻译服务。系统组件自身可能记录文字，提交诊断日志前请检查内容。

项目采用 [Apache-2.0](LICENSE)，第三方依赖见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
