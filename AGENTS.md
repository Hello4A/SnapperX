# SnapperX Agent Guide

> 给 Codex / Claude / 任何贡献者的**地图**（不是百科）。详细内容在 `docs/`。

## Goal

Enhance Xiaomi **partial screenshot**, do not replace `com.miui.screenshot`.
Hook the native region-screenshot workflow and insert a Snapper-3-style Action pipeline
(Pin / OCR / Translate / Annotate / Save / Share). **Thin Hook, Thick App.**

Target baseline: Xiaomi 13 `fuxi`, HyperOS OS3.0 / Android 16 (API 36),
`com.miui.screenshot` v1.6.2.18 (vc 10602018). See
`docs/reverse-engineering/hyperos-3-a16-fuxi/package-info.md`.

## Core constraints (硬约束，违反即回退)

- **Never** hook raw `KEYCODE_POWER` / `KEYCODE_VOLUME_DOWN` KeyEvents. Route *after* the system
  已判定「这是 Screenshot Request」. (design §11)
- **Prefer** Xiaomi partial-screenshot path. MediaProjection / 自绘选区 are **only** a future
  AOSP/non-Xiaomi fallback — not the HyperOS main path.
- **No** OCR / ONNX / OpenCV / network / DB / heavy Compose inside `system_server`,
  `com.android.systemui`, or `com.miui.screenshot`. Those run in the SnapperX app / `:ocr` process.
- **Hook failure MUST fall back** to original Xiaomi screenshot. Every hook body is
  `try { snapperPath() } catch (t) { log(t); originalPath() }`. 3 crashes/boot → circuit-break.
- **Do not** bypass `FLAG_SECURE`. SnapperX only consumes whatever image it is legitimately given.
- **Do not** pass large Bitmaps through ordinary Binder/Intent. Use HardwareBuffer > SharedMemory > file.
- **Translation default = Xiaomi native** (识屏/翻译，自带识别+显示). Third-party providers are opt-in fallback.
- **Do not** hard-code obfuscated class/method names. Resolve via Adapter → DexKit → cache; on failure disable that hook.
- **Do not** replace/overwrite `MIUIScreenshot.apk` on `/product`. Never write user screenshot pixels to logs.

## 模块地图 (module map)

| module | 职责 | 进程 |
|---|---|---|
| `app/` | Settings UI · 权限 · 会话 · 模型管理 · Xposed 入口(`META-INF/xposed`) | app |
| `hook-api/` | `ScreenshotHookAdapter` · `HookPoints` · `RomEnvironment`（纯接口） | — |
| `hook-xiaomi/` | 各 HyperOS 版本 Adapter + `resolver/`(DexKit) + `rules/` | 目标系统进程 |
| `hook-bridge/` | `ScreenshotRouter` · `SelectionBridge` · `ResultBridge` | 目标系统进程 |
| `ipc/` | AIDL · `HardwareBufferTransport` · `SharedMemoryTransport` | 跨进程 |
| `core-session/` | `CaptureSession` · `SessionState` 状态机 · `SessionRepository` | app |
| `feature-pin/` | `PinService` · `PinWindow` · `PinGestureController`（WindowManager overlay） | app |
| `feature-ocr/` | `OcrEngine` · `PpOcrV6SmallEngine` · `OcrWorkerService`(`:ocr`) | `:ocr` |
| `ppocr-sdk/` | PaddleOCR 官方 ppocr-android 基线（ONNX Runtime + OpenCV） | `:ocr` |
| `feature-translate/` | `TranslationProvider` · **`XiaomiNativeTranslationProvider`(默认)** · Edge/DeepL/OpenAI(fallback) | app |
| `feature-annotation/` | `AnnotationScene` · `element/` · `renderer/`（场景图，非直接改 Bitmap） | app |
| `feature-export/` | Save/Share，统一基于 `CaptureSession`（MediaStore） | app |
| `compatibility/` | `HookCache` · `DeviceProfile` · `CircuitBreaker` | 全局 |

## Hook 点优先级（详见 docs/HOOKING.md）

`H1 截图请求路由(Full→Partial)` → `H2 区域会话建立` → `H3 选区确认` → `H4 Crop Result(最值钱)` → `H5 保存`。
先改 request mode/dispatcher，其次 controller 调用；**绝不**模拟三指手势。

## Testing / commands

```bash
# ⚠️ 本机用本地 Gradle，别用 ./gradlew（wrapper 自下载被代理破坏，见 README「构建前置」）
/c/Android/gradle-8.13/bin/gradle help              # 工程可解析（已通过）
/c/Android/gradle-8.13/bin/gradle lint test
/c/Android/gradle-8.13/bin/gradle :app:assembleDebug
bash scripts/re/device-facts.sh    # Phase 0 只读采集真机信息
```

验收铁律：任何异常路径下 **系统原生截图仍可用**（测试矩阵见 `docs/TESTING.md`）。

## Phase 0 逆向（只读，先做再写代码）

先跑 `scripts/re/*`（只读，不截屏、不写设备），回答 `docs/DESIGN.md` §43 的十四问，
回填 `docs/reverse-engineering/hyperos-3-a16-fuxi/{hook-candidates,partial-callgraph}.md`。
翻译默认走原生 → 先定 `native-translation.md` 的调起契约（Intent/AIDL、Rect vs Bitmap、显示面）。
工具链（Windows + git-bash 本机，均在 `C:\Android\`）：JDK 17 @ `jdk-17.0.20.1+1`、JADX 1.5.1 @ `jadx`、Android SDK（`android-36`/`build-tools;36.0.0`/`platform-tools`）、Gradle 8.13 @ `gradle-8.13` 均已装并验证（`:app:assembleDebug` **BUILD SUCCESSFUL**，产出 debug APK，见 README「构建前置」）。RE-001/002/003/005 已完成（JADX 静态回填）；RE-004（DexKit）延后，需 on-device debug 构建（现已解锁——debug APK 已可打出）。

## Docs 索引 (source of truth)

- 设计总纲：`docs/DESIGN.md`
- 架构：`docs/ARCHITECTURE.md` ｜ Hook：`docs/HOOKING.md` ｜ OCR：`docs/OCR.md`
- IPC：`docs/IPC.md` ｜ 测试：`docs/TESTING.md` ｜ 任务：`docs/TASKS.md`
- 逆向：`docs/reverse-engineering/`（含 `native-translation.md`）｜ 原始资料索引：`docs/reference/ASSETS.md`

## 工作方式

文档驱动，一任务一 Issue（见 `docs/TASKS.md`）。每个任务的 Definition of Done：
编译 / lint / 单测 / 设备测试步骤 / 变更文档 / **Fail-safe 检查** / 无无关重构 / diff review。
