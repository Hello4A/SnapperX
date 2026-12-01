> 历史设计，含已移出的模块和未采用的方案。当前设计见 [docs/DESIGN.md](../DESIGN.md)。

## 历史设计 v2.0（仅作决策与逆向溯源）

# SnapperX for HyperOS — 设计文档 v2.0

> 本文件是**权威设计文档**，取代 `docs/archive/reference/SnapperX_HyperOS_v1.0.md`（原始 v1.0 保留作溯源）。
> v2.0 相对 v1.0 的改动集中在**消解两份原始材料的冲突**、**烘焙真机基线**、**按用户要求把翻译默认改为小米原生**。
> 变更点在每节以「**v2.0 变更**」标注。

---

## 目录

- Part A 定位与哲学（§1–§5）
- Part B 系统架构（§10–§16）
- Part C 功能 / Action 流水线（§20–§27）
- Part D Hook 设计（§30–§44）
- Part E Session 与 IPC（§45–§47）
- Part F 模块与工程（§48–§55）
- Part G 协作与流程（§61–§64）
- Part H 兼容性、Fallback 与逆向（§69–§72）

---

# Part A · 定位与哲学

## §1 一句话定位

SnapperX = **小米区域截图的增强层**。不重建截图基础设施；用 LSPosed/现代 libxposed **Hook 小米原生"区域截图"工作流**，
在"选区完成 → 保存"之间插入 Snapper 3 风格的 **Action 流水线**（Pin / OCR / 翻译 / 标注 / 保存 / 分享）。

## §2 核心哲学：Thin Hook, Thick App

- **薄 Hook**：在被 Hook 的系统进程里只做最少的事 —— 认出选区/裁剪结果，把它**搬出去**。不在系统进程里做重活。
- **厚 App**：OCR、翻译路由、Pin、标注、导出、设置，全部在**我们自己的应用进程**里做。
- **原生是逃生通道**：任何 Hook 失败、版本不匹配、异常，都必须**静默放行**，让小米原生截图照常完成。用户永远不会因为装了 SnapperX 而截不了图。

## §3 复用而非重建（Reuse, don't rebuild）

100% 复用小米的：屏幕冻结、矩形选区绘制、长截图、裁剪、保存、通知。小米底层仍保留其他形状实现，但 SnapperX 当前隐藏切换入口并固定矩形；裁剪结果之后的分发继续复用现有链路。
→ 这直接决定了主 Hook 点选择（见 §41 H4「裁剪结果」= 最有价值落点）。

## §4 非目标（Non-goals）

- ❌ 不做独立的全屏截图 App（不抢 MediaProjection 主路径）。
- ❌ 不自绘选区框（小米已有；自绘选区仅在非小米 fallback 才考虑，见 §69）。
- ❌ 不 Hook 原始 Power/Volume KeyEvent 去"抢"截图触发。
- ❌ 不绕过 `FLAG_SECURE`（安全红线，见 §5、§72）。
- ❌ MVP 不自建翻译 UI（改用小米原生，见 §22）。

## §5 安全与隐私红线（硬规则，贯穿全文）

1. **绝不** Hook 原始 KeyEvent（Power/Volume）。截图触发交给小米。
2. **绝不**绕过 / 清除 `FLAG_SECURE`。安全窗口该黑就黑。
3. **绝不**在 `system_server` / `com.android.systemui` / `com.miui.screenshot` 进程内跑 OCR 或发网络请求。
4. **绝不**把大 Bitmap 塞进普通 Binder 事务（见 §46）。
5. **绝不**把用户截图像素 / OCR 文本 / 翻译内容写进日志。
6. **Hook 失败必回落原生**；连续崩溃触发熔断（见 §70）。
7. 逆向脚本**只读**，只采集版本/包元数据，**不**截取任何 App 敏感内容（见 §71）。
8. GPL/AGPL 参考项目**只读参考、不复制代码**进本 Apache-2.0 工程（见 `THIRD_PARTY_NOTICES.md`）。

---

# Part B · 系统架构

## §10 进程视图

```
┌───────────────────────────────┐        ┌──────────────────────────────────────┐
│  com.miui.screenshot (被 Hook)  │        │  io.github.snapperx (我们的 App 进程)    │
│  ── SnapperXModule (薄)         │        │  ── 主进程：Session/Pin/翻译路由/设置     │
│     认出裁剪结果 → 搬出         │──IPC──▶│  ── :ocr 进程：PP-OCRv6（native 隔离）    │
│     失败→放行原生              │        │                                        │
└───────────────────────────────┘        └──────────────────────────────────────┘
        │ 失败/熔断                                   │ 翻译(默认)
        ▼                                            ▼
   小米原生保存（逃生通道）                    小米原生识屏/翻译（com.xiaomi.aiasst.vision 等）
```

## §11 分层

1. **Hook 层**（`:hook-api` / `:hook-xiaomi` / `:hook-bridge`）：适配器模式，一个 ROM/版本一个 Adapter。
2. **IPC 层**（`:ipc`）：跨进程搬运图像（HardwareBuffer/SharedMemory/临时文件）与控制消息。
3. **会话层**（`:core-session`）：`CaptureSession` 状态机，把"一次截图"建模为会话。
4. **功能层**（`:feature-*` + `:ppocr-sdk`）：Pin / OCR / 翻译 / 标注 / 导出。
5. **应用层**（`:app`）：装配 + Settings UI + Xposed 元数据。
6. **兼容层**（`:compatibility`）：版本探测、熔断、恢复原生。

## §12 关键数据流（happy path）

```
小米：请求截图 → 冻结 → 选区 → 确认 → 裁剪出 Bitmap
                                          │ (H4 Hook)
                                          ▼
                        SnapperXModule 拿到裁剪结果 → 经 :ipc 搬到 App 进程
                                          ▼
                        CaptureSession(state=CROPPED) → 弹出 SnapperX ActionBar
                                          ▼
              用户点 Action：Pin / OCR / 翻译(→小米原生) / 标注 / 保存 / 分享
```

## §13 失败与回落总则

Hook 层每个注入点都包在 try/catch 里；捕获即"什么都不做"，让原生继续。见 §30、§70。

## §14 设备基线（真机，已只读采集 2026-08，写入 RE 文档）

| 项 | 值 |
|---|---|
| 设备 | Xiaomi 13（`fuxi` / `2211133C` / serial `3313dc5e`） |
| fingerprint | `Xiaomi/fuxi/fuxi:16/BP2A.250605.031.A3/OS3.0.307.0.WMCCNXM:user/release-keys` |
| Android | 16（API 36） |
| HyperOS | OS3.0（`ro.mi.os.version.code=3`） |
| `com.miui.screenshot` | versionName `RELEASE-1.6.2.18-04101847` / **versionCode `10602018`**（minSdk 34 / targetSdk 35） |
| SystemUI | versionCode `202501210` / `16.03.251211.r`（minSdk/targetSdk 36） |
| 原生翻译/识屏 | `com.xiaomi.aiasst.vision`、`com.miui.contentcatcher`、`com.xiaomi.scanner`；截图已持 `READ_SCREEN_RECOGNITION_PROVIDER` |

→ 首要适配器 `HyperOS3Android16Adapter`，DB key `hyperos3_a16_fuxi`，绑定 `com.miui.screenshot` `10602018`。详见 `docs/reverse-engineering/hyperos-3-a16-fuxi/package-info.md`。

## §16 命名与身份

- applicationId / Xposed id：`io.github.snapperx`
- Xposed 入口：`io.github.snapperx.hook.SnapperXModule`
- scope 首发：仅 `com.miui.screenshot`

---

# Part C · 功能 / Action 流水线

## §20 Pin（核心）

把选区作为**悬浮贴图**钉在屏幕上（Snapper 3 招牌能力）。没有 Pin，本项目只是"区域截图增强器"。

- 技术：**原生 View + WindowManager**（`TYPE_APPLICATION_OVERLAY`），非 Compose —— 低延迟、手势可控、touch passthrough 好做。
- 宿主：`PinService`（ForegroundService，`specialUse`）。
- 状态：`EDIT / LOCKED / INTERACTIVE`；锁定态用 `FLAG_NOT_TOUCHABLE` 做点击穿透。
- 能力：拖动 / 双指缩放 / 透明度 / 锁定 / 关闭 / 转交其它 Action。
- 权限：首次用请求 `SYSTEM_ALERT_WINDOW`（`Settings.ACTION_MANAGE_OVERLAY_PERMISSION`）。
- MVP 单 Pin；多 Pin → v0.6。模块：`:feature-pin`。

## §21 OCR

选区图像 → 文本 + 几何。
- 主引擎：**PP-OCRv6 small**（官方 `ppocr-android`：ONNX Runtime + OpenCV），封装在 `:ppocr-sdk`，**不自己重写前/后处理**。
- Fallback 引擎：**ML Kit**，收编在 `OcrEngine` 接口后的 `MLKitFallbackEngine`（消解两份原始文档的 OCR 分歧）。
- **进程隔离**：OCR 在独立 `:ocr` 进程（`OcrWorkerService`）里跑，native 崩溃不波及主 UI / 系统进程（§5.3）。
- 模块：`:feature-ocr` + `:ppocr-sdk`。
- **v2.0 变更**：明确 PP-OCRv6 为主、ML Kit 为 fallback，二者统一在 `OcrEngine` 接口后。

## §22 翻译（v2.0 重大变更：默认 = 小米原生）

> 用户明确要求："翻译接口可以直接采用小米自带的翻译，这样既解决了翻译接口问题又解决了翻译如何显示的问题。"

- **默认 Provider = `XiaomiNativeTranslationProvider`（primary）**：把选区/图像交给 HyperOS 原生识屏翻译，**复用它的"识别 + 显示"**。
  - MVP **无需**自建 Translation Card/Overlay，**无需** API Key。
  - 真机已只读确认能力存在（§14）：`com.xiaomi.aiasst.vision`（AI 识屏/图片翻译，自带识别+显示，**最可能落点**）、`com.miui.contentcatcher`（系统识屏/传送门）、`com.miui.screenshot` 已持 `READ_SCREEN_RECOGNITION_PROVIDER`（截图→识屏管线已打通）。
  - **待 Phase 0 确认**：调用方式（Intent / AIDL / service）、输入契约（Rect / Bitmap / 全屏帧）、显示面（是否 `aiasst.vision` 自绘 overlay）、能否传入我们裁好的选区。详见 `docs/reverse-engineering/hyperos-3-a16-fuxi/native-translation.md`。
- **可选 Fallback Provider**（离线 / 跨 ROM / 用户自选引擎）：`EdgeTranslateProvider`（免密钥）、`DeepLProvider`、`OpenAICompatibleProvider`。这些配合**自研 PP-OCRv6 + 自研 Card/Overlay** 显示。
  - 参考实现：`优雅翻译.js`（Edge/Microsoft 端点、OpenAI 兼容、DeepSeek，含批处理/缓存/并发限制）—— **仅作参考，不复制代码**。
- 路由：`TranslationRouter` 按设置与可用性选 Provider（默认原生；原生不可用或用户切换 → fallback）。
- 模块：`:feature-translate`。

## §23 标注

- 小米原生编辑器已有基础标注 → MVP **不重复造轮子**，只补原生不覆盖的场景（Pin 后二次标注、OCR 命中区高亮/遮敏）。
- 渲染：原生 `Canvas` 分层（背景层 = 选区图，标注层 = 矢量指令），低延迟 + 可撤销。
- 工具：Pen / Arrow / Rect / Text / Mosaic / Highlight。Mosaic/Highlight 可吃 `:feature-ocr` 的 Rect 做"一键遮敏感文字"。
- 模块：`:feature-annotation`。

## §24 保存 / 分享（导出）

- **优先复用小米原生保存**（Hook 仍在原生链路时，让原生落盘，相册/路径/通知一致）。
- 脱离原生时（如从 Pin 独立导出）：`MediaStore` 写公共图库；`FileProvider` + `ACTION_SEND` 分享。
- **绝不**把像素写日志；失败要有反馈并保留原图。
- 模块：`:feature-export`。

## §25 复制文字 / 剪贴板

OCR 结果一键复制到剪贴板（`ClipboardManager`）。翻译结果同理（若走 fallback provider）。

## §26 OCR 模型的分发

- 模型（`*.onnx` / `*.nb`）**不入库**（见 `.gitignore`），**运行时下载**到 App 私有目录，校验哈希。
- 首次使用引导下载；无网/失败 → 提示并回落 ML Kit（若可用）。
- 目录约定与来源见 `docs/OCR.md`。

## §27 Action 流水线契约（面向未来插件化）

- MVP：固定 6 键 ActionBar（Pin / OCR / 翻译 / 标注 / 保存 / 分享）。
- 形式化（据 `actions.zip` 的 Snapper 3 资产）：每个 Action = `{ id, icon, label, appliesTo(session), run(session): SessionMutation }`。
- 后续（v0.7+）可外部插件注册 Action；MVP 内置注册即可。资产索引见 `docs/archive/reference/ASSETS.md`。

---

# Part D · Hook 设计

## §30 适配器模式

- `ScreenshotHookAdapter`（`:hook-api`）：`canHandle(env) / resolve(classLoader) / install(points)`。
- 一个 ROM×大版本 = 一个 Adapter（首个：`HyperOS3Android16Adapter`）。
- Adapter 只声明"抓哪里"，具体注入由 `:hook-bridge` 统一封装（含 try/catch 回落）。

## §31 反混淆策略：DexKit「只扫描不 Hook」

- 用 **DexKit 2.x** 在**运行时/调试期**根据特征（字符串、方法签名、调用关系）解析被混淆的类/方法 → 生成 `HookPoints`。
- 生产可缓存解析结果（按 versionCode 建 key），避免每次启动全量扫描。
- DexKit Core 是 LGPL-3.0 → 以**依赖**方式使用，不改其源码（见 `THIRD_PARTY_NOTICES.md`）。

## §40 Hook 点总览与优先级

| 代号 | 位置 | 价值 | 说明 |
|---|---|---|---|
| H1 | 截图请求路由（Full→Partial） | 中 | 可把全屏请求改路由到区域截图；先观察不改 |
| H2 | 区域截图会话入口 | 中 | 拿到 session 起点，注入生命周期观察 |
| H3 | 选区确认 | 中高 | 得到最终 Rect/形状 |
| **H4** | **裁剪结果** | **最高** | **拿到裁好的 Bitmap = SnapperX 的主落点（§3）** |
| H5 | 保存 | 中 | 在落盘前插入我们的导出/改写 |

- **主路线 = H4**：在裁剪结果处接管，最省事、最贴合"复用小米一切、只接管其后"。
- H1/H2/H3 先"观察不改"，为 H4 提供上下文（选区几何、会话 id）。

## §41 H4「裁剪结果」落点细节（首要实现目标）

- 目标：拿到小米裁剪产物（Bitmap 或其 handle），**不阻塞**原生后续，异步搬出到 App 进程。
- 约束：拿到 Bitmap 后**立即**转成可跨进程句柄（§46），不在系统进程久留、不做重活。
- Phase 0 需回答：裁剪产物的类型/持有者/时机、是否可拿到零拷贝 handle（见 §43）。

## §43 Phase 0 必答的 14 个问题（回填到 `hook-candidates.md`）

1. 区域截图的**入口类/方法**是谁？由谁触发（SystemUI？screenshot 自身？）
2. **选区确认**在哪个类/方法完成？输出什么（Rect？Path？形状枚举？）
3. **裁剪**在哪里做？输入输出类型？（H4 关键）
4. 裁剪产物是 `Bitmap` / `HardwareBuffer` / 文件路径 / 其它？
5. 产物的**生命周期**：何时创建、何时回收？我们能在哪一刻安全读取？
6. **保存**方法签名？相册写入走 MediaStore 还是私有实现？
7. 是否存在**长截图/滚动**分支？与区域截图共用哪段代码？
8. **形状截图**（非矩形）如何表示？裁剪如何应用形状？
9. 截图流程运行在**哪个进程**？（决定 scope 与"禁跑重活"边界）
10. 有无 `FLAG_SECURE` / 安全窗口的特殊处理？我们必须尊重之。
11. 触发路径是否经 `com.android.systemui`？若否，scope 可继续只保留 `com.miui.screenshot`。
12. 与**原生识屏/翻译**（`aiasst.vision` / `contentcatcher`）的对接点在哪？（喂 §22）
13. 版本差异点：哪些签名对 versionCode 敏感？（决定 Adapter 边界）
14. 有无可注入的**观察点**不改变行为（用于 H1–H3 先观察）？

## §44 候选卡片格式（`hook-candidates.md` 每个候选一张）

```
### 候选：<语义名，如 "裁剪结果发射点">
- Hook 代号：H4
- 类：<混淆名 / DexKit 特征>
- 方法：<签名>
- 依据：<字符串/调用关系/参数类型证据>
- 产物：<类型 & 生命周期>
- 风险：<对 versionCode 的敏感度 / 是否触及 FLAG_SECURE>
- 回落：<失败时如何静默放行原生>
- 状态：候选 / 已验证 / 已废弃
```

---

# Part E · Session 与 IPC

## §45 CaptureSession 模型

- 一次截图 = 一个 `CaptureSession`（不是一个文件）。
- 状态机：`REQUESTED → SELECTING → CONFIRMED → CROPPED → ACTION → EXPORTED / DISMISSED`。
- `CROPPED` 是 SnapperX 接管点；之后驱动 ActionBar。
- 模块：`:core-session`。

## §46 图像跨进程传输（硬规则）

- **优先级：HardwareBuffer > SharedMemory(ashmem) > 临时文件**。
- **绝不**把大 Bitmap 作为 Binder 事务参数（会炸 `TransactionTooLargeException` / 泄露 / 慢）。
- 临时文件方案：写 App 私有目录，传 `fd`/路径 + 用后即删；绝不写公共可读位置。
- 控制消息（小）走普通 IPC；图像（大）走上面三选一。
- 模块：`:ipc`（含 AIDL）。

## §47 生命周期与回收

- 每个跨进程 handle 有明确 owner 与释放时机；App 进程消费完立即释放，避免 GraphicBuffer 泄露。

---

# Part F · 模块与工程

## §48 功能模块总览

| 模块 | 职责 |
|---|---|
| `:hook-api` | Hook 契约：`RomEnvironment` / `HookPoints` / `ScreenshotHookAdapter` |
| `:hook-xiaomi` | 小米适配器（首个 `HyperOS3Android16Adapter`） |
| `:hook-bridge` | 统一注入/回落封装（把 Adapter 声明变成实际 Hook） |
| `:ipc` | 跨进程图像/控制传输（AIDL + HardwareBuffer/SharedMemory/文件） |
| `:core-session` | `CaptureSession` 状态机 |
| `:feature-pin` | 悬浮 Pin（核心） |
| `:feature-ocr` | OCR（`OcrEngine`：PP-OCRv6 主 / ML Kit fallback，`:ocr` 进程） |
| `:ppocr-sdk` | PP-OCRv6 官方 ppocr-android 基线封装 |
| `:feature-translate` | 翻译（小米原生 primary / 第三方 fallback） |
| `:feature-annotation` | 标注（补原生不覆盖场景） |
| `:feature-export` | 保存 / 分享 |
| `:compatibility` | 版本探测 / 熔断 / 恢复原生 |
| `:app` | Xposed 宿主 + Settings UI + 装配 |

## §49 Action → 模块映射

| Action | 模块 | 默认实现 |
|---|---|---|
| Pin | `:feature-pin` | WindowManager overlay |
| OCR | `:feature-ocr` (+`:ppocr-sdk`) | PP-OCRv6 small |
| 翻译 | `:feature-translate` | **小米原生识屏翻译** |
| 标注 | `:feature-annotation` | Canvas 分层 |
| 保存 | `:feature-export` | 复用原生 / MediaStore |
| 分享 | `:feature-export` | `ACTION_SEND` |

## §52 Settings / 控制台 UI

- Compose + **Miuix**（HyperOS 观感，EXPERIMENTAL API，仅设置界面用）。
- 面板：主开关（关 → 全程原生）、OCR 引擎选择、翻译 Provider 选择（默认原生）、检测到的 ROM/Adapter 与解析到的 `com.miui.screenshot` versionCode、Hook 健康度、熔断日志 + 一键"恢复原生"。

## §53 模块目录树（工程实际结构）

```
snapperx/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradle/libs.versions.toml         # 版本目录（首个真机构建前均未核实）
├── LICENSE (Apache-2.0) / THIRD_PARTY_NOTICES.md / README.md / AGENTS.md
├── app/                              # Xposed 宿主 + Settings + 装配 + META-INF/xposed/*
├── hook-api/ hook-xiaomi/ hook-bridge/
├── ipc/ core-session/ compatibility/
├── feature-pin/ feature-ocr/ ppocr-sdk/ feature-translate/ feature-annotation/ feature-export/
├── docs/                             # 本文档 + ARCHITECTURE/HOOKING/OCR/IPC/TESTING/TASKS + reference/ + reverse-engineering/
└── scripts/re/                       # Phase 0 只读逆向脚本
```

## §54 依赖方向

`:app` → 所有 feature + hook；features → `:core-session`（+ `:ipc`）；`:feature-ocr` → `:ppocr-sdk`；
`:hook-xiaomi` → `:hook-api`；`:hook-bridge` → `:hook-api`。**禁止**反向依赖（feature 不依赖 app；hook-api 不依赖任何 feature）。

## §55 混淆 / R8 与 keep

- MVP `isMinifyEnabled=false`；Hook 用大量反射与 DexKit 特征匹配，开启 R8 前必须写 keep 规则（保 `SnapperXModule`、Adapter、libxposed 入口、AIDL stub）。
- keep 规则随 HOOK-001 落地一并补全。

---

# Part G · 协作与流程

## §61 AGENTS.md = 地图非百科

`AGENTS.md` 只给"目标 + 模块地图 + 硬约束 + 测试入口 + 文档索引"，细节都在 `docs/`。见根目录 `AGENTS.md`。

## §62 文档驱动 + 一任务一 Issue

- 每个功能先在 `docs/TASKS.md` 立条目（含 Definition of Done），再动代码。
- 逆向产出回填到 `docs/reverse-engineering/hyperos-3-a16-fuxi/*`。

## §64 Definition of Done（每个任务通用）

1. 行为符合条目描述；**Hook 失败回落原生**路径已手测。
2. 不触碰任何红线（§5）。
3. 有最小验证（真机手测步骤或单测）。
4. 不把密钥/模型/APK/用户像素入库或写日志。
5. 相关 `docs/` 已更新。

---

# Part H · 兼容性、Fallback 与逆向

## §69 非小米 / AOSP Fallback（MediaProjection 路线的归属）

- `Android_LSPosed_Snapper3_参考手册.md` 里的 **MediaProjection + 自绘选区** 路线与主路线冲突 → **降级为未来 fallback**：
  当设备不是小米、或原生区域截图不可 Hook 时，才用 MediaProjection 自己截 + 自绘选区 + 自研裁剪。
- MVP **不实现**此路线；仅在架构上为 `ScreenshotHookAdapter` 之外预留一个 `ProjectionCaptureBackend` 位置。

## §70 熔断器（Circuit Breaker）

- 每次 boot 统计崩溃；**同一 boot 内 3 次崩溃** → 自动**停用拦截**、恢复原生、写"设备保护存储"标志位。
- 用户可在 Settings 一键恢复原生 / 重新启用。
- 模块：`:compatibility`。

## §71 Phase 0 逆向任务（只读）

| 任务 | 内容 |
|---|---|
| RE-001 | 采集设备/包基线（`scripts/re/device-facts.sh`，已跑通，见 §14） |
| RE-002 | `adb pull` `com.miui.screenshot` base.apk 到 gitignore 的 `re-artifacts/`（不入库） |
| RE-003 | JADX 反编译 + 关键词检索（`scripts/re/jadx-keywords.txt`：partial/screenshot/crop/save/bitmap/capture/rect/path/shape/long/scroll） |
| RE-004 | DexKit「只扫描不 Hook」debug resolver，产出 `HookPoints` 候选 |
| RE-005 | 回答 §43 的 14 问，填 `hook-candidates.md` + `native-translation.md` |

> 本机（Windows + git-bash）无 JDK/Android SDK，RE-003/004 需在有工具链的机器上做；RE-001 已完成，RE-002 可只读 pull。

## §72 FLAG_SECURE 立场

尊重。安全窗口在原生下是黑的，SnapperX 也让它黑。**绝不**为了"能截到"去清 `FLAG_SECURE`（那正是 GPL 参考项目 DisableFlagSecure 做的事 —— 我们只从中理解机制，不采用、不复制）。

---

## 附录 · v2.0 相对 v1.0 的变更清单

1. **翻译默认改为小米原生**（§22）—— 用户明确要求，解决接口 + 显示。第三方 Provider 降为 fallback。
2. **OCR 归一**（§21）—— PP-OCRv6 主 / ML Kit fallback，统一在 `OcrEngine` 后，消解两份文档分歧。
3. **MediaProjection 路线降级**（§69）—— 从"参考手册主路线"降为未来非小米 fallback，消解冲突。
4. **烘焙真机基线**（§14）—— 全文以 Xiaomi 13 fuxi / HyperOS OS3.0 / Android 16 / `com.miui.screenshot` 10602018 为准。
5. **许可证 Apache-2.0** + GPL/AGPL 参考项目"只读不复制"边界（§5.8、`THIRD_PARTY_NOTICES.md`）。
