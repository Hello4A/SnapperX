# SnapperX for HyperOS

> 基于小米原生「区域截图」的系统级截图增强模块。交互理念对标 iOS 越狱插件 **Snapper 3**。
> 首发平台：Xiaomi **HyperOS 3 / Android 16** + Root + LSPosed（现代 libxposed API）。

## 这是什么

SnapperX **不是**另一个截图 App。它 **Hook 小米原生的「区域截图」工作流**，100% 复用小米已经做好的
屏幕冻结 / 选区 / 形状 / 坐标变换 / 裁剪 / 保存基础设施，只在「选区完成 → 保存」之间插入一条
Snapper-3 风格的 **Action Pipeline**：

```
Pin(贴图) · OCR · 翻译 · 标注 · 保存 · 分享
```

核心原则 —— **Thin Hook, Thick App**：Hook 层只做路由/桥接/兜底，重业务全部放到独立 App 进程。
任何 Hook 失败都必须回落到小米原生截图（原生截图是永远的逃生通道）。

产品目标一句话：

> 「小米自带的区域截图，突然变成了 Snapper 3」，而不是「我又装了一个截图软件」。

## 当前状态

**Phase：Hook 打通起步（HOOK-001 已落地）。** 目录结构、模块边界、设计文档、Phase 0 逆向脚本与真机基线已就绪；
Gradle 骨架在本机 **`assembleDebug` 构建通过**（产出可安装的 debug APK，见「构建前置」）。
**首个真实 Hook 已实现**：`SnapperXModule`（现代 libxposed 101.0.0）在 `com.miui.screenshot` 内经 DexKit 解析 H4 裁剪落点，
装一个 **只读 around-观察**（只打印 Bitmap 宽高/config，**不碰像素**，原样返回），全链路 try/catch + 熔断兜底、关开关即全程原生（HOOK-001，待真机确认命中）。
其余功能代码（OCR / Pin / 翻译 / 标注）仍为占位。

- 权威设计文档：[`docs/DESIGN.md`](docs/DESIGN.md)（v2.0，取代 `docs/reference/` 里的 v1.0）
- Agent/贡献者入口：[`AGENTS.md`](AGENTS.md)
- 任务 backlog（一任务一 Issue）：[`docs/TASKS.md`](docs/TASKS.md)
- 真机逆向基线：[`docs/reverse-engineering/hyperos-3-a16-fuxi/`](docs/reverse-engineering/hyperos-3-a16-fuxi/)

## 构建前置

本机（Windows + git-bash）工具链**已就绪并验证**（均装在 `C:\Android\`，与 `adb` 同处）：

- **JDK 17** @ `C:\Android\jdk-17.0.20.1+1`（`~/.bashrc` 已导出 `JAVA_HOME`+`PATH`）
- **Android SDK** @ `C:\Android`：`platforms;android-36`、`build-tools;36.0.0`、`platform-tools`（licenses 已接受）
- **Gradle 8.13** @ `C:\Android\gradle-8.13`（匹配 AGP 8.13.0）

Gradle 骨架已**构建通过**（`:app:assembleDebug` BUILD SUCCESSFUL）：根工程 + 13 模块全部 configure；
`:app` 解析 AGP/Kotlin 插件类路径并求值 `android {}`；Kotlin 编译 + dex 合并 + onnxruntime / opencv /
dexkit native lib 打包全过，产出 `app/build/outputs/apk/debug/app-debug.apk`（~227 MB，含 native OCR
运行时；git-ignored）。`gradle/libs.versions.toml` 中所有**已接线**的版本据此经完整 build pin 实
（`room` 已声明但尚未接入任何模块）。

> ℹ️ **libxposed 定在 101.0.0**（非 102.x）：102.x 的 `:service`/`:interface` AAR 要求
> `minCompileSdk=37`，超过本项目 compileSdk 36 / AGP 8.13.0 上限；101.0.0 与 Android-16 基线吻合。

> ⚠️ **Gradle wrapper 的自下载被代理破坏**（`services.gradle.org` 的 `gradle-8.13-bin.zip`
> 校验和不符）。请**直接用本地 Gradle**，绕过 wrapper：
>
> ```bash
> /c/Android/gradle-8.13/bin/gradle help          # 验证工程可解析（已通过）
> /c/Android/gradle-8.13/bin/gradle :app:assembleDebug   # 打 APK（已通过）
> ```
>
> 若要修好 wrapper，在 `gradle/wrapper/gradle-wrapper.properties` 加 `distributionSha256Sum`
> 或把 `distributionUrl` 指向本地发行版。

## 目录地图

见 [`AGENTS.md`](AGENTS.md) 的「模块地图」一节，或 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)。

## 许可证

[Apache-2.0](LICENSE)。第三方组件义务见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。
