# 测试 TESTING

> 权威内容散见 `DESIGN.md` §64（Definition of Done）。本文件汇总"怎么验"。

## 构建前置

需 **JDK 17+** 与 **Android SDK（compileSdk 36）** + Gradle 8.13。本机（Windows + git-bash）**均已安装并验证**（都在 `C:\Android\`）：

- **JDK 17** @ `C:\Android\jdk-17.0.20.1+1`（`~/.bashrc` 已导出 `JAVA_HOME`+`PATH`）
- **Android SDK** @ `C:\Android`：`platforms;android-36`、`build-tools;36.0.0`、`platform-tools`，licenses 已接受（`local.properties` 的 `sdk.dir` 指向此处，git-ignored）
- **Gradle 8.13** @ `C:\Android\gradle-8.13`

构建结果：`:app:assembleDebug` **BUILD SUCCESSFUL**（16s）—— 根 + 13 模块 configure；`:app` 解析 AGP 8.13.0 / Kotlin 2.1.21 插件并求值 `android {}`；`debugRuntimeClasspath` 全量解析；Kotlin 编译 + dex 合并 + onnxruntime/opencv/dexkit native lib 打包全过，产出 `app/build/outputs/apk/debug/app-debug.apk`（~227 MB，含 native OCR 运行时；git-ignored）。`gradle/libs.versions.toml` 中所有**已接线**版本据此经完整 build 核实/pin（onnxruntime 1.19.2、opencv 4.11.0、dexkit 2.0.6、libxposed 101.0.0；`room` 已声明但未接入任何模块）。

> ℹ️ **libxposed 从 102.0.0 降到 101.0.0**：102.x 的 `:service`/`:interface` AAR 要求 `minCompileSdk=37`，超过本项目 compileSdk 36 / AGP 8.13.0 上限（`:app:checkDebugAarMetadata` 会失败）；101.0.0 的 AAR 元数据是 `minCompileSdk=36`，与 Android-16 基线吻合。若要升 102.x 需同时 bump compileSdk→37 + AGP（>8.13.0）。

## 构建命令

> ⚠️ **不要用 `./gradlew`**：wrapper 的 `gradle-8.13-bin.zip` 自下载被代理破坏（校验和不符）。直接用本地 Gradle：

```bash
/c/Android/gradle-8.13/bin/gradle help            # 验证工程能被解析（已通过）
/c/Android/gradle-8.13/bin/gradle assembleDebug   # 打 APK（已通过，产出 app/build/outputs/apk/debug/app-debug.apk）
/c/Android/gradle-8.13/bin/gradle :app:lint       # 静态检查
```

## 真机手测（Xiaomi 13 fuxi / HyperOS OS3.0，见 §14）

安装 APK → LSPosed 勾选模块、scope 只放 `com.miui.screenshot` → 重启作用域进程。

**必测回落路径（最重要）**：
1. 关闭主开关 → 触发区域截图 → 必须**完全等同原生**。
2. 开启但模拟 Hook 失败（如版本不匹配）→ 必须**静默放行原生**，用户无感。
3. 连续制造 3 次崩溃 → 熔断生效，自动恢复原生（§70）。

**功能冒烟**：区域截图 → 出现 SnapperX ActionBar → Pin / OCR / 翻译(→原生) / 保存 各点一次。

## 逆向验证（只读，Phase 0）

`scripts/re/device-facts.sh` 已对真机 `3313dc5e` 只读跑通（输出即 §14 基线）。
`scripts/re/pull-miuiscreenshot.sh` 只读 `pull`，不写设备。

## 红线自查（每次改动过一遍，§5）

无 KeyEvent hook / 无 FLAG_SECURE 绕过 / 系统进程无 OCR·网络 / 无大 Bitmap 走普通 Binder /
日志无用户像素文本 / 无密钥·模型·APK 入库。
