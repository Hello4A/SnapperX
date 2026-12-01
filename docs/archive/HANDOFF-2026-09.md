> 历史交接记录，保留开发过程与当时的验证结果。当前实现请读 [项目入口](../../README.md) 和 [当前设计](../DESIGN.md)。

# SnapperX for HyperOS — 项目交接文档（HANDOFF）

## 2026-09-23 最终校准（当前事实，优先阅读）

> 本节按当前源码、Git、构建、自动化测试和 Xiaomi 13 真机结果重新生成。其后的旧交接正文完整保留为逆向证据、试错记录和被否决方案档案，但旧正文中“H10 未完成、六键为最终形态、没有 Git、主开关常开、熔断待持久化”等陈述已经过时。

### 项目与架构

- SnapperX 是 LSPosed/libxposed 101 模块，目标为 `com.miui.screenshot` 原生区域截图增强。
- 当前 6 模块：`app`、`hook-api`、`hook-xiaomi`、`feature-ocr`、`feature-translate`、`compatibility`。
- Thin Hook 进程内复用：H3 矩形四边磁吸与操作栏手势状态；H10 fullscreen→partial；H6 竖屏八键/横屏七键；H11 截图键→快速关闭 partial→原生 fullscreen；H7 controller/实时裁剪/dismiss；H9 原生模糊；H4 缓存兜底；小米 taiyi/`IVisionService` OCR；小米原生翻译卡。
- SnapperX App 只承载 MIUIx Compose 设置页和 libxposed service listener，不常驻、不参与截图功能。

### 本轮完成

1. 主开关已使用 libxposed Remote Preferences `snapperx/hook_enabled`。service 未连接时禁用；旧本地键一次迁移；后台 commit 检查失败回滚；Hook 读异常默认 ON。
2. 裁剪缓存已改为明确 Bitmap 所有权。新请求/新 controller/所有 dismiss 清理；缓存返回动作独占快照；复制失败不保留旧槽；OCR/翻译 `finally` 回收快照。
3. `reportHookFailure` 与业务错误分离。当前截图进程累计 3 次后 latch，所有已安装回调 no-op；H10 异常先恢复原始 `Message.what`。熔断按用户决定不持久化，进程重启归零。
4. minSdk 26 Lint 错误已修复；设置页使用 `WindowCompat/ViewCompat/WindowInsetsCompat`；`defaultClassLoader` 有 API 29 门禁。
5. 已加入 JUnit 4.13.2、AndroidX Test Core/Runner 1.7.0、Ext JUnit 1.3.0 和 JVM/设备测试。
6. 当前文档统一为 6 模块、原生 OCR/翻译、H10 完成和 Remote Preferences；13 模块/Bitmap IPC/内置 OCR 与重型 Compose 控制台为历史方案。
7. H6 已扩展为“重画 / 分享 / 编辑 / 保存 / 识别 / 翻译 / 截图”七键。H11 先把控制器持有的窗口参数设为全透明且无退出动画，再按原生顺序 `c0(false)` + `C(controller)`；detach 后 100ms 注入 Android 16 `KEYCODE_SCREENSHOT`，以一次性限时标记旁路随后的首条 H10 fullscreen 请求。系统由此重新绑定小米服务并携带有效 `ScreenshotRequest`、`replyTo Messenger` 和完成握手。
8. App UI 已按用户批准迁移为 MIUIx 0.4.5 Compose；主开关的 Remote Preferences 业务链保持不变。“界面与显示”页提供系统/浅色/深色主题与 80%–110% density 缩放，普通 App SharedPreferences `snapperx_ui` 只保存 UI 偏好。
9. H6 已按方向分流：竖屏复用小米原生 ActionBar 容器，以原生样式关闭代理形成“关闭 / 截图 / 重画 / 分享 / 编辑 / 保存 / 识别 / 翻译”八键；代理点击委托真实 `btn_cancel.performClick()`，真实按钮留在顶部层级供小米接线但隔离绘制，关闭与截图只镜像 `btn_save` 的单一动画源。无选区时仅关闭/截图可见，操作选区时八键全隐藏，有效选区静止时八键显示，重画清空后回到双键。横屏保持左上角关闭和底部七键。识别/翻译运行时文字临时切换为原白色旋转加载环，无文字结果在原按钮显示“无”两秒后恢复。实际 Insets 高度不足时恢复原关闭按钮、图标、文字和布局快照并回退横排。
10. 选区形状已按用户要求固定为矩形：H6 绑定链隐藏 `rg_shape`，并在原生 checked-change 监听器就绪后执行 `clearCheck → check(rbtn_rect)`；因此历史椭圆/自由形状会由小米自己的控制器链重置，矩形绘制和裁剪仍为原生实现。
11. H3 已为小米原生矩形选框增加四边磁吸。只复制并变换传给 `r2.c#onTouch` 的 `MotionEvent` 坐标，12dp 进入、18dp 释放；覆盖新建、四边、四角和整框移动，原生选框、最小尺寸、绘制与裁剪逻辑不变。HookHost 新增通用参数变换通道，异常时保留原参数并继续原方法。
12. H3 同一触摸链向 H6 提供手势开始/结束边界；纯 JVM 状态机区分“无选区”“操作中”“有效选区”，并观察原生操作键由可见转隐藏来识别重画清空。关闭代理不复制或反射调用关闭业务逻辑，只通过原 `btn_cancel.performClick()` 进入小米已绑定的监听器。
13. 原生循环选区教学已移除：H6 通过稳定资源 ID `lottie_ellipse` 只抑制教学 Lottie，以 `alpha=0` 防止原生延迟重启闪帧，并在当前根 View pre-draw 保持 `GONE`/drawable 不可见；根 View detach 时移除监听。真实 `partial_screenshot_selector`、窗口淡入、矩形交互及操作栏动画不变。

### 验证事实

- 底层六项修复阶段的 `lint test :app:assembleDebug :app:assembleRelease` 通过（530 tasks）；接入 MIUIx 前 Debug/Release unsigned 分别为 `3,856,643` / `2,930,079` bytes。
- MIUIx UI 阶段全项目 `lint test :app:assembleDebug :app:assembleRelease` 共 536 tasks 通过，App Lint 0 errors；新 Debug/Release unsigned 分别为 `10,562,200` / `7,156,082` bytes。
- 2026-09-23 H3 磁吸阶段全项目 `lint test :app:assembleDebug :app:assembleRelease` 共 536 tasks 通过；Debug/Release unsigned 分别为 `10,645,617` / `7,172,718` bytes。`hook-xiaomi` JVM Debug/Release 各 18/18、Xiaomi 13 `hook-api` instrumentation 4/4 通过。
- 2026-09-24 七键文字化阶段全项目同一验证命令共 536 tasks 通过，Lint 0 errors；Debug/Release unsigned 分别为 `10,647,487` / `7,172,718` bytes；Xiaomi 13 `hook-api` instrumentation 4/4 通过。七键文字居中、横屏和识别/翻译加载环切换尚未做本轮人工视觉验收。
- 2026-09-24 关闭键移入右栏阶段全项目同一验证命令共 536 tasks 通过，Lint 0 errors；Debug/Release unsigned 分别为 `10,658,589` / `7,172,718` bytes。无选区双键、操作中全隐藏、有效选区八键、重画回落和原生关闭链已有 JVM 覆盖；本轮新交互仍待 Xiaomi 13 真机复核。
- 2026-09-24 首轮八键真机照片确认两个回归：操作选区时关闭/截图动画重叠，翻译键被七格高度裁切。八格高度和父级裁剪修复已由用户确认解决翻译显示；同版本 APK 反编译确认原 `btn_cancel` 有独立 Folme，因此改为“关闭视觉代理 + 原按钮 `performClick()` 委托”。代理复测消除了重叠但关闭/截图始终可见；进一步以真机日志顺序定位到 H6 已创建右栏状态后，H7 constructor capture 调用全会话清理将其置空。当前 H7 新 controller 只清裁剪缓存/磁吸手势而保留刚创建的 H6 状态。修复版已在 Xiaomi 13 上以长拖拽中途/松手后抓屏验证：操作中八键全部隐藏，松手后八键完整恢复，日志中的手势开始/结束状态也与画面一致。
- 2026-09-25 选区教学动画已定位为独立 `lottie_ellipse`/`raw/rect`，不是窗口淡入或选框绘制。修复版在 Xiaomi 13 上按首次进入、重画、无效点按三条原生重启路径进行多时点抓屏，均无教学动画；之后仍能创建矩形选区，八键完整恢复，logcat 无宿主崩溃。
- 同版完整验证：`lint test :app:assembleDebug :app:assembleRelease` 共 536 tasks 通过，Lint 0 errors（app 34 warnings、hook-xiaomi 3 warnings）；Xiaomi 13 instrumentation 4/4 通过。Debug/Release unsigned 分别为 `10,665,349` / `7,189,102` bytes。
- Lint 为 0 errors；当前报告保留 `app` Debug/Release 34/39 warnings、`hook-xiaomi` 3 warnings，主要是锁定版本可升级提示、设置页硬编码文案和 Hook 必需的反射/`getIdentifier`，未用全局 suppress 掩盖。JVM tests 通过。
- `:hook-api:connectedDebugAndroidTest` 在 fuxi Android 16 上 4/4 通过。一次启动曾被 MIUI CEM 在用例发现前回收（0 tests），设备解锁稳定后手动和正式 Gradle 任务均 4/4 通过，不是测试崩溃。
- OFF 重启截图进程：日志 `Main switch OFF; staying fully native`，普通原生截图。
- ON 重启截图进程：H3/H4/H6/H7/H9/H10 安装；H10 打开 `PartialScreenshot`；七键实际可见。
- H11 连续真机触发通过：快速关闭成功时点击到 detach 约 22ms，detach 后约 100ms 触发系统截图；1080×2400 相册 JPG 无区域 UI 或关闭动画残影，下一次外部请求仍由 H10 正常改写。修复后的请求带有效 Messenger；点击预览进入 `ScreenEditorActivity` 后 `ScreenshotAnimation` 窗口消失，日志为 `quitThumbnail count: 1`。
- H6 图标版竖屏右栏曾真机通过：按钮 132×132px、间距 16px，8dp 基础边距加系统实际 Insets。当前源码为竖屏八键文字栏并保留识别/翻译旋转加载环；关闭键迁移、无选区双键、操作中全隐藏、重画回落及横屏布局仍需手工真机复核，不能沿用旧图标版结果宣称通过。
- H3 磁吸真机通过：距左边约 20px 新建时左边落在 0；上边框拖到约 20px 时落在 0；整框先移离顶部再靠近时重新落在 0，选框宽高保持不变。右侧七键与矩形限定无回归，日志未见宿主 Java/native 崩溃。
- 连续选区：935×805/OCR len 254，随后 947×221/len 69，未复用旧图。
- OCR 复制、原生翻译卡、原生取消、返回键和主动 dismiss 均通过；宿主无 Java/native 崩溃。
- MIUIx 设置页已在同一 fuxi 真机验证：服务连接与远程开关状态正确；浅色/深色/跟随系统即时切换；缩放滑杆拖动时更新百分比、松手后应用页面 density，80/90/100/110 刻度可直接精确选择；返回与进程重启恢复通过。验收结束时恢复为跟随系统 + 100%。
- 为兼容固定使用的 MIUIx 0.4.5，设置页采用固定 `SmallTopAppBar` 与普通 `verticalScroll`，不接入旧版 `MiuixScrollBehavior` 的逐帧标题栏重排。

### Git 与重要文件

- 仓库存在，分支 `master`；基线提交 `43965ea 初始提交：SnapperX for HyperOS — 区域截图增强模块`。
- 当前工作树包含本轮未提交修改；不要 reset 或覆盖。
- 优先源码：
  - `app/.../SnapperXApp.kt`、`SettingsActivity.kt`、`SettingsScreen.kt`、`UiPreferences.kt`
  - `app/.../SnapperXModule.kt`、`SnapperXCore.kt`
  - `hook-api/.../HookHost.kt`、`CroppedRegionCache.kt`
  - `hook-xiaomi/.../HyperOS3Android16Adapter.kt`、`HookDecisions.kt`
  - `compatibility/.../CircuitBreaker.kt`

### 剩余风险与下一步

- profile 仅真机验证 screenshot vc `10602018`；系统升级后符号可能漂移，必须重新逆向/核验。
- 仍缺 service 断开/重连、Remote Preferences 写失败的 UI 自动化，以及 H10 改写后抛异常再恢复 `what` 的端到端测试。
- H11 的窗口参数定位使用类型/身份结构匹配，仅在当前 vc `10602018` 真机验证；profile 升级时必须复核小米原生 dismiss 是否仍会复用控制器持有的 `LayoutParams`。
- Release 尚未启用 R8，需要补反射 keep 规则、正式签名和发布流程。
- SnapperX 自身不记录正文，但小米原生翻译系统组件可能在全量 logcat 输出收到的文本；诊断日志不得公开分享。

### 被否决方案

不要恢复 13 模块、Bitmap IPC、PP-OCR/ONNX/OpenCV、独立 OCR 进程、重型设置控制台、第三方翻译 Provider、自绘选区或设置页熔断重置，除非用户明确批准新的架构决策。轻量 MIUIx 设置页已经于 2026-08-28 获用户明确批准，不改变上述底层边界。

---

## 历史交接正文（保留作逆向与决策溯源，不作为当前状态）

> 目标读者：一个从未参与过本项目的新 AI 编程 Agent（OpenAI Codex 等）。
> 读完本文 + 项目源码 + `docs/`，应能恢复 90% 以上的项目上下文，直接继续开发，无需用户重新解释。
> 本文由 2026-08-27 会话整理，覆盖从项目启动到当前的完整脉络。

---

## 0. 阅读本文前先知道的五件事（TL;DR）

1. **这是 LSPosed Xposed 模块**，不是普通 Android App。它 Hook 小米 HyperOS 3 / Android 16 的原生「区域截图」工作流，在底部动作栏注入两个键（OCR 识别 / OCR 翻译）。核心理念 **Thin Hook, Thick App**（Hook 层只做路由，重活复用系统原生能力）。
2. **当前正在攻坚的卡点（最优先）**：把「电源键+音量下键」触发的**全屏截图**改成触发**区域截图**。这个功能（代号 H10 / force-partial）**尚未调通**——hook 已装上、日志显示命中，但屏幕上不出现区域选框，反而弹「无法保存屏幕截图」通知。本文 §10、§9、§21 给出了**已定位的根因**和**明确的下一步**。
3. **OCR 和翻译两个键已经真机验证可用**（这是最近一个已完成的里程碑），但它们的生效入口是**三指长按**呼出的区域截图，不是电源键+音量下。
4. **本项目没有 git 仓库**（`git status` 报 `not a git repository`）。所有「历史」都在对话上下文和 `docs/` 里，没有 commit 历史可查。
5. **混淆符号是版本绑定的**：`com.miui.screenshot` 的类/方法名在 versionCode `10602018` 下有效，跨版本必漂移。所有混淆名都通过一份**版本键 profile**（`hookprofile-hyperos3-a16.properties`）承载，运行时**结构核验**后 Hook，核验失败就回落原生。**绝不允许硬编码混淆名到 Kotlin 逻辑里。**

---

## 1. 项目概述

- **项目名称**：SnapperX for HyperOS（包名 `io.github.snapperx`）
- **核心用途**：一个 LSPosed Xposed 模块，Hook 小米原生「区域截图」工作流，在截图动作栏上增加功能键。
- **最终目标**：把小米自带的区域截图「变成 Snapper 3」（iOS 越狱截图增强插件）。即：用户框选区域后，除了原生的「重画/分享/编辑/保存」，还能一键 **OCR 识别文字**、**OCR 后翻译**（未来还有 Pin 贴图、标注、导出等）。
- **用户实际使用场景**：在 HyperOS 3 / Android 16 的 Xiaomi 13（fuxi）真机上，呼出区域截图 → 框选一段文字 → 点「识别」把文字复制到剪贴板 / 点「翻译」拉起系统原生翻译卡。
- **当前开发阶段**：MVP 中期。已完成「骨架 + 逆向 + 区域截图动作栏注入 2 键 + OCR/翻译接线并真机验证」；正在攻坚「电源键+音量下 → 区域截图」的路由替换。
- **当前完成度**（诚实评估）：
  - ✅ 可编译、可安装、LSPosed 能识别加载
  - ✅ 三指长按呼出区域截图后，底部出现 6 键（原生 4 键 + 识别 + 翻译）
  - ✅ 「识别」键真机验证能 OCR 并复制到剪贴板
  - ✅ 「翻译」键真机验证能拉起原生翻译卡并自动关闭截图浮层
  - 🔴 「电源键+音量下 → 区域截图」替换：**未调通**（当前主攻）
  - 🔴 主开关（hook_enabled）在 Android 16 上读取存在问题（详见 §9）
- **当前最重要的开发目标**：**修通 H10 force-partial**——让用户按电源键+音量下时，看到的是区域选框而不是全屏截图。

---

## 2. 原始需求（含演进史）

### 2.1 需求演进总览

| 阶段 | 需求 | 状态 |
|---|---|---|
| 初始 | Hook 小米原生区域截图，插入 Snapper-3 风格 Action Pipeline（Pin/OCR/翻译/标注/保存/分享） | 大方向不变 |
| 收窄 | 「Thin Hook, Thick App」：100% 复用原生冻结/选区/裁剪/保存，Hook 层只做路由 | 确立为最高原则 |
| 再收窄（2026-08-27 重构） | **MVP = 原生区域截图动作栏 + 2 键（OCR 识别 / OCR 翻译）**，不新起进程、不搬图 IPC、不自带 native OCR、不自绘选区 | **当前最终方案** |
| 最近新增 | 把「电源键+音量下」的原生**全屏**截图替换为**区域**截图（原意加开关，后因 A16 权限问题改为常开） | 进行中，未调通 |

### 2.2 按类别区分

**必须实现**
- 在原生区域截图动作栏注入「OCR 识别」「OCR 翻译」两个键（✅ 已完成真机验证）。
- 任何 Hook 失败必须回落原生截图（原生是「逃生通道」）——贯穿全程的硬约束。

**推荐实现**
- OCR 复用小米原生 taiyi OCR（`com.xiaomi.aiservice` / `y3.a`），翻译复用原生翻译卡（`com.xiaomi.aiasst.vision`）——都已落地。

**可选功能（已明确移出 MVP）**
- Pin 贴图、标注、分享、保存导出、引擎选择面板、第三方翻译 Provider（Edge/DeepL/OpenAI）、PP-OCRv6 内置 OCR 引擎、跨 ROM AOSP fallback。

**已取消需求**
- 「电源键+音量下替换区域截图」的**开关**。原计划在 Settings 加一个 toggle 控制是否替换。
  - **原方案**：Settings 加开关，hook 侧 `getRemotePreferences("snapperx").getBoolean("force_partial", ...)` 读它。
  - **为什么取消**：Android 16 上 `getRemotePreferences` 读不到值（跨进程读 preference 失败，`MODE_WORLD_READABLE` 抛 `SecurityException`）。用户被反复试错激怒，明确指示「移除开关、改成常开」。
  - **当前最终方案**：force-partial 逻辑**常开**（只要主 hook 启用就生效），代码里 `KEY_FORCE_PARTIAL` 常量残留但已无对应 UI（见 §9 关于残留常量的说明）。

**已被其他方案替代的需求**
- 「内置 PP-OCRv6 / ONNX Runtime / OpenCV 自带 OCR 引擎」→ 被「进程内复用小米原生 OCR」替代（见 §7、ADR-004）。
- 「MediaProjection + 自绘选区」路线 → 被「Hook 原生区域截图」替代（仅作未来 AOSP fallback）。
- 「DexKit 在宿主进程内解析混淆符号」→ 被「离线 JADX RE + 版本键 profile + 运行时结构核验」替代（见 §8 问题 D、ADR-006）。

---

## 3. 当前功能状态

| 功能 | 状态 | 实现位置 | 备注 |
|---|---|---|---|
| LSPosed 模块骨架 + 入口 | ✅ 完成 | `app/src/main/kotlin/.../hook/SnapperXModule.kt`、`META-INF/xposed/*` | 现代 libxposed API |
| 版本探测 + 熔断器 | ✅ 完成 | `SnapperXCore.kt`、`compatibility/CircuitBreaker.kt` | 3 次失败熔断，仅内存态 |
| Hook Profile 加载 + 结构核验 | ✅ 完成 | `HyperOS3Android16Adapter.kt`（`loadProfile`/`resolveMethod`/`resolveConstructor`） | 版本键 `.properties` |
| H4 裁剪 Bitmap 只读观察 + 缓存 | ✅ 完成 | `installCropObserver`、`hook-api/CroppedRegionCache.kt` | 防御性 copy，不碰像素日志 |
| H6 动作栏注入 2 键 | ✅ 完成（真机验证） | `installKeyInjection` / `injectKeys` | 6 键同排、镜像原生动画、复用原生磨砂 |
| H7 控制器捕获 + 即时裁剪 | ✅ 完成（真机验证） | `installControllerCapture` / `currentCrop` | 解决「懒裁剪导致缓存为空」 |
| H7 dismiss / deactivate | ✅ 完成（真机验证） | `dismissScreenshot` | 翻译后自动关闭浮层 |
| H8 taiyi OCR | ✅ 完成 | `feature-ocr/XiaomiTaiyiOcr.kt` | 主 OCR 路径 |
| H8 IVisionService OCR（fallback） | ✅ 完成 | `feature-ocr/XiaomiVisionOcr.kt` | 返回 0 文本对象，仅作 fallback |
| 原生翻译卡拉起 | ✅ 完成（真机验证） | `feature-translate/NativeTranslateLauncher.kt` | 已验证 Intent 契约 |
| **H10 force-partial（电源键+音量下→区域截图）** | ✅ 已调通（真机验证） | `installForcePartial` | hook `TakeScreenshotService$e#handleMessage`，把 `what=0 + obj.getType()==1`（全屏）改写成 `what=3`（区域） |
| 主开关 hook_enabled 设置面板 | ✅ 完成 | `app/ui/SettingsActivity.kt` | libxposed Remote Preferences，断连禁用、迁移、失败回滚 |
| Pin / 标注 / 分享 / 导出 | ❌ 取消（移出 MVP） | — | 见 §2 |
| 内置 native OCR / IPC 搬图 / 状态机 | ❌ 取消 | — | 模块已删（§2、§7） |

---

## 4. 当前项目架构

### 4.1 技术栈与依赖

- **语言**：Kotlin 2.1.21
- **构建**：Gradle 8.13（本地 `C:\Android\gradle-8.13`，**不用 wrapper**，见 §15）+ AGP 8.13.0
- **Xposed**：现代 libxposed **101.0.0**（`io.github.libxposed:api` / `:service`）——注意不是 102.x，原因见 §7/ADR-002
- **compileSdk 36 / minSdk 26 / targetSdk 36**（Android 16）
- **其他依赖**：MIUIx 0.4.5 与 AndroidX Compose 仅用于 App 设置页；coroutines 1.9.0、timber 5.0.1。onnxruntime/opencv/dexkit/room/coil/okhttp/retrofit/serialization 等目录坐标仍未接入生产运行时。
- **无 NDK、无 native 自研代码**：OCR 复用系统进程，不打包 native 库

### 4.2 模块划分（6 个，重构后）

| 模块 | 职责 | 进程 |
|---|---|---|
| `:app` | Xposed 入口（`SnapperXModule`）+ 编排（`SnapperXCore`）+ Settings UI | 宿主进程（被 hook 的 `com.miui.screenshot`）+ 自身 App 进程 |
| `:hook-api` | 纯接口 seam：`HookHost`、`HookPoints`、`ScreenshotHookAdapter`、`RomEnvironment`、`CroppedRegionCache` | — |
| `:hook-xiaomi` | `HyperOS3Android16Adapter`（所有 Hook 逻辑）+ 版本键 profile | 宿主进程 |
| `:feature-ocr` | `XiaomiTaiyiOcr`（主）、`XiaomiVisionOcr`（fallback）、`OcrText` | 宿主进程（复用系统 OCR） |
| `:feature-translate` | `NativeTranslateLauncher`（拉起原生翻译卡） | 宿主进程 |
| `:compatibility` | `CircuitBreaker`（熔断） | 全局 |

> 重构前有 13 个模块（含 `ipc`/`core-session`/`ppocr-sdk`/`hook-bridge`/`feature-pin`/`feature-annotation`/`feature-export`），已在 2026-08-27 重构中删除（均为空骨架，0 代码）。见 `docs/TASKS.md`「已裁剪」。

### 4.3 核心调用链（Mermaid）

```mermaid
flowchart TD
    subgraph Host["宿主进程 com.miui.screenshot"]
        M[LSPosed 加载模块] --> CORE[SnapperXCore.install]
        CORE --> ADAPTER[HyperOS3Android16Adapter]
        ADAPTER --> RESOLVE[resolve: 读 profile + 结构核验反射]
        RESOLVE --> INSTALL[install: 装 4 组 hook]
        INSTALL --> H4[H4 裁剪观察]
        INSTALL --> H6[H6 动作栏注入 2 键]
        INSTALL --> H7[H7 控制器捕获]
        INSTALL --> H10[H10 force-partial]
    end

    subgraph Native["系统原生"]
        GESTURE[三指长按 / 电源+音量下]
        GESTURE --> MSG[TakeScreenshotService$e.handleMessage]
        MSG -->|what=0, getType=3| A[方法 A: 区域截图]
        MSG -->|what=0, getType=1| B[方法 B: 全屏截图]
        A --> UI[区域截图 UI + 动作栏]
        UI --> KEY1[识别键] --> TAIYI[com.xiaomi.aiservice OCR]
        UI --> KEY2[翻译键] --> TRANS[com.xiaomi.aiasst.vision 翻译卡]
    end

    H6 --> UI
    H10 --> B
```

### 4.4 数据流（OCR/翻译键点击）

1. 用户三指长按 → `TakeScreenshotService$e.handleMessage` 收到 `what=0`（`obj=ScreenshotRequest`，`getType()=3`）→ case 3 → 方法 A → 创建控制器 `p2.o` + 显示区域截图 UI。
2. H6 after-hook 在 ViewBinding 工厂返回后，向底部动作栏 `addView` 两个键。
3. H7 captureThis 捕获控制器实例（弱引用）。
4. 用户框选区域 → 点「识别」/「翻译」。
5. `currentCrop()`：从控制器拿唯一 `Bitmap` 字段（全屏源）+ 唯一 `View.OnTouchListener` 字段（选区监听器）→ 调监听器的 `(Bitmap)->Bitmap`（小米自己的裁剪，含形状掩膜）→ 回退 `() -> Rect` + `createBitmap` → 再回退 H4 缓存。
6. 识别键 → `XiaomiTaiyiOcr.recognize`（主）→ `XiaomiVisionOcr.recognize`（fallback）→ 复制到剪贴板 → dismiss 浮层。
7. 翻译键 → 先 OCR 出文本 → `NativeTranslateLauncher.translate(ctx, text)` 拉起原生翻译卡 → dismiss 浮层（否则翻译卡被浮层盖住）。

### 4.5 关键生命周期

- **Hook 侧**：`SnapperXModule.onPackageLoaded` → 仅 `isFirstPackage && packageName == com.miui.screenshot` → `SnapperXCore.install` → `canHandle`（OS3 + sdk≥36）→ `resolve` → `install`。全程 try/catch，`installed` AtomicBoolean 保证每进程只装一次。
- **控制器实例**：`WeakReference` 持有，UI 关闭后自然释放（控制器持有全屏 Bitmap，不能强引用）。

### 4.6 权限体系

- 模块 `scope.list` 只含 `com.miui.screenshot`（最小爆炸半径）。
- OCR 复用 `com.miui.screenshot` 已持有的 `com.xiaomi.aiservice.permission.AI_ABILITY`（normal 权限），进程内直调继承调用者身份。
- 翻译卡目标 Activity `exported=true`、无权限要求。
- **不 hook 原始 Power/Volume KeyEvent**（硬约束，见 §13）。
- **不绕过 FLAG_SECURE**。

### 4.7 不适用项

本项目**没有**：后台服务（自身 App 侧）、数据库、网络层（复用系统原生 OCR/翻译，无自建网络）、native 层、普通 IPC（图源同进程，无需搬图）。

---

## 5. 项目目录结构

```
snapperx/
├── HANDOFF.md                          # 本文
├── README.md                           # 项目说明 + 构建前置
├── AGENTS.md                           # Agent 地图（80-120 行，先读它）
├── LICENSE                             # Apache-2.0
├── THIRD_PARTY_NOTICES.md
├── settings.gradle.kts                 # 6 模块 include（重构后）
├── build.gradle.kts                    # 根构建
├── gradle.properties
├── gradle/
│   └── libs.versions.toml              # 版本目录（已 pin 已验证）
├── gradlew / gradlew.bat               # ⚠ 被代理破坏，别用，见 §15
├── local.properties                    # sdk.dir 指向 C:\Android
├── app/
│   └── src/main/
│       ├── AndroidManifest.xml         # 入口 SnapperXApp + SettingsActivity + xposed meta-data
│       ├── kotlin/io/github/snapperx/
│       │   ├── SnapperXApp.kt          # Application（App 进程）
│       │   ├── ui/SettingsActivity.kt  # 设置面板（主开关）
│       │   └── hook/
│       │       ├── SnapperXModule.kt   # Xposed 入口 + HookHost 实现（libxposed 接线）
│       │       └── SnapperXCore.kt     # 编排（gate→resolve→install，熔断）
│       └── resources/
│           └── META-INF/xposed/        # module.prop / scope.list / java_init.list
├── hook-api/
│   └── src/main/kotlin/io/github/snapperx/hook/api/
│       ├── HookHost.kt                 # libxposed-free seam（observe/injectAfter/captureThis/interceptBefore/getPreference）
│       ├── HookPoints.kt               # 可空 hook 目标集合
│       ├── ScreenshotHookAdapter.kt    # 适配器契约（canHandle/resolve/install）
│       ├── RomEnvironment.kt           # 运行 ROM 快照
│       └── CroppedRegionCache.kt       # 进程内单槽裁剪 Bitmap 缓存
├── hook-xiaomi/
│   └── src/main/
│       ├── kotlin/io/github/snapperx/hook/xiaomi/
│       │   └── HyperOS3Android16Adapter.kt   # ★ 核心 Hook 逻辑（全部 H4/H6/H7/H8/H9/H10）
│       └── resources/snapperx/
│           ├── hookprofile-hyperos3-a16.properties  # ★ 版本键 hook profile
│           └── ic_translate.png          # 翻译键图标（用户提供）
├── feature-ocr/
│   └── src/main/kotlin/io/github/snapperx/feature/ocr/
│       ├── OcrText.kt                  # OCR 结果数据类
│       ├── XiaomiTaiyiOcr.kt           # ★ 主 OCR（taiyi ocr_ner，y3.a）
│       └── XiaomiVisionOcr.kt          # fallback（IVisionService）
├── feature-translate/
│   └── src/main/kotlin/io/github/snapperx/feature/translate/
│       └── NativeTranslateLauncher.kt  # ★ 拉起原生翻译卡（已验证 Intent）
├── compatibility/
│   └── src/main/kotlin/io/github/snapperx/compat/
│       └── CircuitBreaker.kt           # 熔断器
├── docs/                               # 设计文档（source of truth）
│   ├── DESIGN.md / ARCHITECTURE.md / HOOKING.md / OCR.md / IPC.md / TESTING.md / TASKS.md
│   ├── reference/                      # 原始资料（Snapper3 参考手册、v1.0 设计文档）
│   └── reverse-engineering/hyperos-3-a16-fuxi/
│       ├── hook-candidates.md          # ★ 逆向候选卡片（含 H7 状态依赖陷阱）
│       ├── native-translation.md       # 翻译契约
│       ├── package-info.md / screenshot-callgraph.md / partial-callgraph.md / jadx-notes.md
├── scripts/re/                         # Phase 0 只读逆向脚本
└── re-artifacts/                       # git-ignored：APK + JADX 反编译产物（含 TakeScreenshotService.java）
```

**关键文件定位**：
- **程序入口**：`app/.../SnapperXModule.kt`（Xposed）→ `SnapperXCore.kt`（编排）
- **核心业务逻辑**：`hook-xiaomi/.../HyperOS3Android16Adapter.kt`（1500 行，几乎所有 Hook 逻辑都在这里）
- **配置**：`hookprofile-hyperos3-a16.properties`（混淆符号的版本键缓存）
- **逆向参考**：`re-artifacts/jadx-out/screenshot/sources/com/miui/screenshot/TakeScreenshotService.java`（H10 根因就在这个文件里，务必读）

---

## 6. 核心源码说明

### 6.1 `app/.../SnapperXModule.kt`（Xposed 入口 + HookHost 实现）
- **作用**：现代 libxposed API 的入口类，实现 `XposedModule` + `HookHost`。
- **主要类/函数**：
  - `onPackageLoaded`：gate 后交给 `SnapperXCore.install`。
  - `observe` / `injectAfter` / `captureThis` / `interceptBefore`：四种 hook 原语，全部 `ExceptionMode.PROTECTIVE`，回调包 try/catch。
  - `interceptBefore`：before-hook，`BeforeHookContext.setResult(value)` 可跳过原方法（H10 用它跳 method B）。
  - `getPreference`：`getRemotePreferences(name).getBoolean(...)`（Android 16 上不可靠，见 §9）。
- **注意**：`log()` 走 tag **`LSPosedFramework`**，不是 `SnapperX`（见 §8 问题 A）。这是本模块唯一接触 libxposed 类型的地方。

### 6.2 `app/.../SnapperXCore.kt`（编排）
- **作用**：libxposed-free 编排。gate（包名/熔断/开关/去重）→ `buildEnvironment` → `HyperOS3Android16Adapter` → `resolve` → `install`。
- **关键点**：`readOwnVersionCode` 用 `ActivityThread.currentActivityThread().getSystemContext()` 在宿主进程内读自身 versionCode（0=unknown 则交给结构核验兜底）。

### 6.3 `hook-xiaomi/.../HyperOS3Android16Adapter.kt`（★ 核心，1500 行）
- **作用**：唯一真正的 Hook 适配器，承载 H4/H6/H7/H8/H9/H10。
- **关键函数**：
  - `resolveFromProfile`：加载 profile → 版本 gate → 逐个 `resolveMethod`/`resolveConstructor`（结构核验）。
  - `install` → `installCropObserver` / `installControllerCapture` / `installKeyInjection` / `installForcePartial`。
  - `currentCrop` / `cropViaListener` / `cropViaRect`：点击时按需派生裁剪图。
  - `injectKeys`：向动作栏 `addView` 两键（克隆原生样式 + 镜像动画 + 复用磨砂）。
  - `dismissScreenshot`：deactivate → dismiss 静态（顺序有坑，见 §8 问题 G）。
  - `installForcePartial`：**H10，当前未调通的代码**（见 §9/§10）。
- **修改注意**：
  - 不要硬编码混淆名，走 profile + 结构核验。
  - 控制器必须 `WeakReference`。
  - OCR 文本/像素**绝不入日志**（只记长度）。
  - `resolveDeactivate` / `resolveBlur` 是「按形状唯一匹配」（不依赖混淆名），`dismissMethod` 必须「名称 + 形状」双匹配（该类有 5 个 `(p2.o)->void` 静态）。

### 6.4 `feature-ocr/XiaomiTaiyiOcr.kt`（主 OCR）
- **作用**：进程内调小米 taiyi `ocr_ner` 客户端（`y3.a`），复用宿主自带 SDK。
- **关键点**：反射加载类 → 结构核验（唯一 `(Bitmap)->holder` 方法 + `(Context)` 构造）→ `recognizeMethod.invoke` → 从 holder 的 String 字段（或 List 行重建）抽文本。必须 `Dispatchers.IO`（taiyi 拒主线程）。

### 6.5 `feature-ocr/XiaomiVisionOcr.kt`（fallback OCR）
- **作用**：IVisionService `detect(Bitmap, VisionAttribute)`。
- **关键点**：本设备上 `detect` 对文本类型返回 0 文本对象，**不可靠，仅 fallback**；`doOCRRecognize` 是「死侧门」（返回 null），勿当主路径（见 §8 问题 E）。

### 6.6 `feature-translate/NativeTranslateLauncher.kt`（翻译）
- **作用**：拉起 `com.xiaomi.aiasst.vision` 的翻译卡 Activity（已验证 Intent）。
- **关键点**：extras `from=contentextension`（过 gate）、`floatingWindowType=startDictionaryTranslationWindow`、`text`、`sourceLang`/`destLang`（"" = 自动）。

### 6.7 `hook-api/CroppedRegionCache.kt`（裁剪缓存）
- **作用**：进程内单槽缓存 H4 裁剪 Bitmap（防御性 `copy(ARGB_8888, false)`，因为原生 Bitmap 是 mutable 且会被 save 线程回收）。

---

## 7. 已确认的技术方案（含取舍）

| 技术/方案 | 最终选择 | 原因 | 替代方案（为何不用） | 实现位置 |
|---|---|---|---|---|
| **Xposed API** | 现代 libxposed 101.0.0 | 102.x 要求 `minCompileSdk=37` > 本项目 36；101 已是现代 API，真机 api=102 框架能加载 | 102.x（超 compileSdk 上限）| `SnapperXModule.kt` |
| **OCR** | 进程内复用小米 taiyi `ocr_ner`（`y3.a`），fallback IVisionService | 复用系统能力，无 native 库、无模型下载 | PP-OCRv6 内置（重、需 ONNX/OpenCV，已删）；ML Kit | `XiaomiTaiyiOcr.kt` / `XiaomiVisionOcr.kt` |
| **翻译** | 原生翻译卡（`com.xiaomi.aiasst.vision`） | 复用「识别+显示」，无需自建卡/API key | Edge/DeepL/OpenAI 第三方（移出 MVP）| `NativeTranslateLauncher.kt` |
| **Hook 混淆符号** | 离线 JADX RE → 版本键 profile → 运行时结构核验 | 宿主内 DexKit 失败（LSPosed 受限 linker namespace 加载不了 libdexkit.so）| DexKit 宿主内解析（死路，见 ADR-006）| `hookprofile-*.properties` + `resolveMethod` |
| **图源** | 同进程 H4 缓存 + H7 点击时派生 | 图在同进程堆，无需搬图 | HardwareBuffer/SharedMemory IPC（删了 `:ipc`）| `CroppedRegionCache.kt` + `currentCrop` |
| **区域截图路由** | （当前攻坚）Hook `TakeScreenshotService` 入口，把全屏改成区域 | 见 §10 | — | `installForcePartial` |
| **UI** | 宿主动作栏继续原生 View 注入；App 设置页使用 MIUIx Compose | Compose 不进入截图宿主调用链，UI 偏好独立 | 带引擎/熔断控制台的重型 Compose 方案（AVOID）| `injectKeys` / `SettingsActivity.kt` / `SettingsScreen.kt` |
| **熔断** | 内存计数，3 次失败 latch | MVP 够用 | 持久化到保护存储（COMPAT-001 待办）| `CircuitBreaker.kt` |
| **权限** | scope 仅 `com.miui.screenshot` | 最小爆炸半径 | 放开 systemui/system_server（AVOID）| `scope.list` |

---

## 8. 开发过程中已经解决的问题（重要！防 Codex 重踩）

### 问题 A：日志过滤错 tag，误判「未注入」
- **表现**：按 `SnapperX` tag 过滤 logcat 什么都看不到，以为 hook 没生效。
- **原因**：现代 libxposed 的 `log()` 实际走 tag **`LSPosedFramework`**，不是模块自己的 tag。
- **解决**：改用 `adb logcat -s LSPosedFramework:*` 过滤。
- **涉及**：`SnapperXModule.kt`
- **不要重踩**：调试时**一律**看 `LSPosedFramework` tag。

### 问题 B：混淆类名 `p2.o` vs `p2.C0664o`（Windows 大小写碰撞）
- **表现**：`loadClass("p2.C0664o")` 抛 ClassNotFound。
- **原因**：jadx 在 Windows 上把 `p2.o`（真实二进制名）显示成 `p2.C0664o`，文件头写着 `renamed from: p2.o, reason: case insensitive filesystem`（`p2.o` 和 `p2.O` 大小写碰撞）。
- **解决**：profile 里载**真实名** `p2.o`（同理 `q2.a`、`s2.a`、`y3.a` 都是小写裸字母）。
- **涉及**：`hookprofile-*.properties` 里所有 `controller.class=p2.o` 等。
- **不要重踩**：凡 jadx 显示 `Cxxxx` 且带 `renamed from: 单字母` 的，profile 一律用真实单字母名。

### 问题 C：H4 裁剪缓存「点键时为空」（懒裁剪）
- **表现**：OCR/翻译键点击时读不到裁剪图。
- **原因**：小米**懒裁剪**——`s2.a#c`（H4 裁剪）只在保存/分享路径才跑，选区 UI 打开期间根本不执行。
- **解决**：改 H7——捕获控制器实例，**点击时**用控制器字段按需派生裁剪图（`currentCrop`）。
- **涉及**：`installControllerCapture` / `currentCrop` / `cropViaListener` / `cropViaRect`
- **不要重踩**：别依赖 H4 缓存作为 OCR 图源（它通常为空），要用 H7 点击时派生。

### 问题 D：宿主内 DexKit 死路
- **表现**：宿主进程加载 DexKit 失败。
- **原因**：LSPosed 把模块加载进 `com.miui.screenshot` 时用受限 linker namespace（`permitted_paths=/data:/mnt/expand`），`libdexkit.so` 无法解析其 C++ 依赖。
- **解决**：改为离线 JADX RE 生成版本键 profile，宿主侧只 `loadClass` + 结构核验。
- **涉及**：RE-004 设计决策，`HyperOS3Android16Adapter` 注释。
- **不要重踩**：别在宿主内再试 DexKit 解析。

### 问题 E：IVisionService `doOCRRecognize` 是死侧门
- **表现**：OCR 识别为空。
- **原因**：`doOCRRecognize`（transaction 4）在 AIDL 上声明了，但 ROM 里没人调它，设备上返回 null ~5ms 就断开（无推理）。真正被调的是 `detect`，但对文本类型返回 0 对象。
- **解决**：主 OCR 改用 taiyi `ocr_ner`（有真实调用方），IVisionService 只作 fallback。
- **涉及**：`XiaomiVisionOcr.kt` / `XiaomiTaiyiOcr.kt`
- **不要重踩**：`doOCRRecognize` 别当主路径；「只信任有真实调用方的路径」。

### 问题 F：Toast 在截图浮层上不可见
- **表现**：发的 Toast 全看不见，用户关掉截图后一次性排队弹出。
- **原因**：区域截图 window 在 toast 层之上。
- **解决**：用 `showTip` 在截图 view 树内自绘 TextView 提示（自移除）。
- **涉及**：`showTip` / `TAG_TIP`
- **不要重踩**：截图浮层内的反馈别用 Toast。

### 问题 G：只调 dismiss 静态导致「无法再次呼出区域截图」
- **表现**：翻译后关浮层，但下次触发被拒（`Partial Screenshot is running Please waiting`）。
- **原因**：`TakeScreenshotService.t()` 里静态 `f8374m`（partial 进行中）只在 `!controller.T()` 时复位；`T()` 读控制器存活标志，只有 `c0(false)` 能置 false。原生 BACK 是先 `c0(false)` 再 `C()`。
- **解决**：`dismissScreenshot` 按 `deactivate(false)` → `dismiss静态C()` 顺序，二者分别 try/catch，deactivate 失败不得阻断 dismiss。
- **涉及**：`dismissScreenshot` / `resolveDeactivate`
- **不要重踩**：**只调 `C()` 跳过 `c0(false)` 会卡死静态标志**。

### 问题 H：`resolveMethod` 结构匹配用错变量名
- **表现**：H10 partial 方法解析「no unique structural match」。
- **原因**：`matchesShape()` 用了 `paramTypeNames[i]`（未 canonicalize）而非 `wanted[i]`（canonicalize 后）。
- **解决**：改成 `p.name == wanted[i]`。
- **涉及**：`HyperOS3Android16Adapter.resolveMethod` 内 `matchesShape()`
- **不要重踩**：结构匹配必须和 canonicalize 后的类型名比。

### 问题 I：`getRemotePreferences` 在 Android 16 上读不到 / `MODE_WORLD_READABLE` 崩溃
- **表现**：跨进程读 preference 失败；`MODE_WORLD_READABLE` 抛 `SecurityException`。
- **原因**：Android 16 权限收紧。
- **解决**：force-partial 改为常开（移除开关），主开关 `hook_enabled` 默认 ON 兜底（读不到就当 ON）。
- **涉及**：`SnapperXCore` / `SnapperXModule.isHookEnabled` / `SettingsActivity`
- **不要重踩**：别在 hook 侧依赖跨进程读 prefs；`MODE_WORLD_READABLE` 在 A16 上禁用。

---

## 9. 已知 Bug（当前仍存在）

### ✅ P0 — H10 force-partial（已解决，2026-08-27 真机验证通过）
- **最终方案**：hook 内部类 `com.miui.screenshot.TakeScreenshotService$e#handleMessage(Message)`（真正消息分发器，`onBind` 返回 `new Messenger(f8385j)`，`f8385j = new e(this)`）。before-hook 里：电源键+音量下的消息 `what==0`，真实类型在 `message.obj`（`com.android.internal.util.ScreenshotRequest`）的 `getType()` 里返回 `1`（全屏），把它 `message.what = 3`（区域）改写后**放行原方法**（不 setResult），原生 case-3 分支自己完成 `v()` + `f8374m=true` + `A()` 初始化。
- **验证日志**：`H10 handleMessage: what=0 obj=com.android.internal.util.ScreenshotRequest getType=1` → `H10 HIT: rewrote what 0→3`。
- **此前的失败根因（已定位）**：直接反射调 `A()` 是错的——`A()` 里 `if (f8374m)` 才上 UI，而 `f8374m` 静态标志只在 handleMessage 的 case 3 分支被置 true。缺初始化 → 无 UI + 「无法保存」。
- **涉及文件**：`installForcePartial`、`hookprofile-*.properties`（`screenshot.handler.*` 键）。

### P1 — 主开关 `hook_enabled` 跨进程读取不可靠
- **表现**：开关切换后行为可能不按预期（hook 侧读不到值就默认 ON）。
- **原因**：Android 16 跨进程 prefs 读取受限（§8 问题 I）。
- **涉及**：`SnapperXModule.isHookEnabled` / `SnapperXCore` / `SettingsActivity`
- **推荐方向**：改用同进程可读的机制（如 LSPosed 的 `getRemotePreferences` 若在 101 上可用则排查具体失败原因；或改存宿主可读的其它位置），或接受「默认 ON、关不掉」的现状并明确告知用户。

### P2 — 残留死常量
- `HyperOS3Android16Adapter` companion 里 `KEY_FORCE_PARTIAL = "force_partial_screenshot"` 已无对应 UI/读取逻辑（force-partial 改成常开后残留）。无害，但应清理避免误导。

### P2 — `CircuitBreaker` 仅内存态
- 熔断 flag 不跨进程重启持久化（`COMPAT-001` 待办，见 §11）。

### P3 — 代码注释里的过期表述
- `README.md`「当前状态」段落仍描述「HOOK-001 已落地、其余占位」，已落后于实际（OCR/翻译/H6/H7 均已真机验证）。建议后续更新。

---

## 10. 当前状态：H10 已完成 ✅（2026-08-27 真机验证通过）

「电源键+音量下」现在会触发**区域截图**（不再是全屏）。这是最近完成的关键里程碑，与三指长按 + 6 键注入 + OCR/翻译一起，构成 MVP 的核心闭环。

### 10.1 最终实现（`HyperOS3Android16Adapter.installForcePartial`）
- hook 内部类 `com.miui.screenshot.TakeScreenshotService$e#handleMessage(Message)`（真正消息分发器，`onBind` 返回 `new Messenger(f8385j)`，`f8385j = new e(this)`）。
- before-hook：读 `message.what`；若 `what==0` 则反射读 `message.obj.getType()`（`message.obj` = `com.android.internal.util.ScreenshotRequest`）。
- 若 `what==1` 或 `(what==0 && getType()==1)`（= 全屏），把 `message.what = 3`（= 区域），**放行原方法**（不 `setResult`）。
- 验证日志：`H10 handleMessage: what=0 obj=com.android.internal.util.ScreenshotRequest getType=1` → `H10 HIT: rewrote what 0→3`。

### 10.2 关键逆向事实（务必保留，防重踩）
`handleMessage` 的 switch（来自 `re-artifacts/jadx-debug/sources/com/miui/screenshot/TakeScreenshotService.java` 内层类 `e`，用 `--show-bad-code` 反编译成功）：
- case 1/2 → `B(true, ...)` 全屏；case 4 → `B(false, ...)`；case 3/5 → `A(...)` 区域（3=普通三指长按，5=带额外按钮，见 `t2.l` 的 `f12780b==5/98`）；case 6 → 转 97；case 97 → `C()` 长截图；case 111 → `s()` 清理。
- case 3 分支先 `v(message)`（设 messenger + `f8373l++`）再 `f8374m=true` 再 `A()`。所以**直接反射调 `A()` 会因 `f8374m=false` 而无 UI + 弹「无法保存」**——这是此前「hook 方法 B → 反射调 A」失败的根因。
- **消息类型不是直接 `msg.what`**：`what==0` 时从 `message.obj.getType()` 读取。这是最容易踩的坑。

### 10.3 下一步（已无进行中的主线，进入收尾）
见 §11。

---

## 11. TODO（按优先级，可直接交给 Coding Agent）

### P0
- [ ] （已清空——H10 force-partial 已于 2026-08-27 完成并真机验证，见 §10。）

### P1
- [x] **修复主开关跨进程读取**（§9 P1）：App 按 libxposed service 模式通过 `getRemotePreferences("snapperx")` 读写，断连禁用、旧值迁移、提交失败回滚均已落地。
- [ ] **清理死常量** `KEY_FORCE_PARTIAL`（`HyperOS3Android16Adapter` companion）。

### P2
- [x] **COMPAT-001 决策关闭**：用户明确选择进程内熔断，不持久化、不提供 Settings 重置；`com.miui.screenshot` 重启后归零。
- [x] **BUILD-001 收尾**：当前 README/TESTING 已按 6 模块、H10/H11 与真机状态校准。

### P3
- [ ] 更新 `docs/TASKS.md` 状态勾选（M2/M3 里程碑、WIRE-OCR-001/WIRE-TRANS-001 实际上已完成真机验证，标记应更新）。
- [ ] 可选：把离线 profile 生成脚本化（RE-004 pending）。

---

## 12. 我的个人开发偏好（仅项目相关）

- **极度反感「猜着做」**：用户多次因我反复试错、不基于证据就改代码而愤怒（原话「你他妈不是一直找到问题了找到问题了」「不要在猜了」）。**任何修改前必须先有逆向/日志/反编译证据支撑，先定位根因，再改代码。**
- **要求功能真正可用，不是「看到 hook 日志就算成功」**：用户明确「我们的目标不是简单的看到 UI，而是让区域截图功能替代原截图」「不是只看到日志」。验收标准是**真实交互行为**。
- **要求中文 UI 和中文交流**：界面文案、提示均为中文；文档主体中文。
- **复用系统原生能力优先于自研**：OCR/翻译/裁剪/磨砂都复用小米原生，不自造。
- **失败必须回落原生**：这是最高设计红线，任何 hook 异常都不能破坏原生截图。
- **重视隐私**：像素/OCR 文本/译文绝不入日志（只记长度/维度）。
- **文档驱动、一任务一 Issue**：改前看 `docs/`，完成后更新文档。
- **遇到需要真机测试时，明确告诉用户测什么**，不要默默假设用户会自己测。

---

## 13. 开发原则（后续修改必须遵守）

- **不许为了快速实现破坏「Thin Hook, Thick App」架构**；不许重新引入已删除的 `:ipc`/`:ppocr-sdk`/`:core-session` 等模块。
- **不许重复实现已有功能**：改前先 grep 现有 `HyperOS3Android16Adapter`、`feature-ocr`、`feature-translate`，避免重复造轮子。
- **优先复用成熟库/系统能力**，不自研 OCR 引擎、不自建翻译卡。
- **修改后必须检查调用链**：尤其 `dismissScreenshot`（deactivate→dismiss 顺序）、`currentCrop`（多级 fallback）这类有状态依赖的地方。
- **不允许留下假实现**：不要用「占位 return null」冒充完成；每个 hook 都要真机验证行为。
- **不允许只做 UI 不做实际功能**：加键必须接真实 OCR/翻译。
- **不允许删除原有功能来规避 Bug**：例如不能为了让 H10 通过而破坏 H6/H7 已验过的注入。
- **混淆名走 profile + 结构核验**，绝不硬编码到 Kotlin。
- **Hook 失败必回落原生**：每个 hook 体 `try { snapper } catch { log; 原生 }`。

---

## 14. 禁止事项（DO NOT）

**DO NOT:**
- ❌ **在宿主进程内用 DexKit 解析混淆符号** —— 已被证明 LSPosed 受限 linker namespace 加载不了 `libdexkit.so`（§8 问题 D、ADR-006）。
- ❌ **硬编码混淆类/方法名到 Kotlin 逻辑** —— 必须走 `hookprofile-*.properties` + 运行时结构核验，否则版本一漂移就崩。
- ❌ **直接反射调 `TakeScreenshotService.A(...)` 来实现区域截图** —— 它不是自包含入口，缺静态状态初始化，已证明无 UI + 弹「无法保存」（§10.5）。
- ❌ **hook 外层 `TakeScreenshotService` 的 `handleMessage`** —— 外层类没有这个方法；真正分发器是内部类 `TakeScreenshotService$e`（§10.5）。
- ❌ **把 `doOCRRecognize` 当 OCR 主路径** —— 是「死侧门」，设备返回 null（§8 问题 E）。
- ❌ **在截图浮层内用 Toast 做反馈** —— window 层级在 toast 之上，看不见（§8 问题 F）。
- ❌ **只调 `dismissMethod`（`C()`）跳过 `deactivateMethod`（`c0(false)`）** —— 会卡死静态 `f8374m`，导致下次无法呼出区域截图（§8 问题 G）。
- ❌ **强引用控制器实例** —— 控制器持有全屏 Bitmap，必须 `WeakReference`（否则泄漏宿主像素）。
- ❌ **把像素 / OCR 文本 / 译文写进日志** —— 红线（只记长度/维度）。
- ❌ **hook 原始 Power/Volume KeyEvent** —— 必须在系统已判定「这是截图请求」之后路由（AGENTS.md 硬约束）。
- ❌ **绕过 FLAG_SECURE** —— 只消费系统合法给到的像素。
- ❌ **用 `MODE_WORLD_READABLE`** —— Android 16 上抛 `SecurityException`（§8 问题 I）。
- ❌ **重新引入已删除的模块**（`ipc`/`ppocr-sdk`/`core-session`/`hook-bridge`/`feature-pin`/`feature-annotation`/`feature-export`）。
- ❌ **用 `./gradlew` 构建** —— wrapper 自下载被代理破坏，用本地 `gradle`（§15）。

---

## 15. 构建方式

### 15.1 环境（本机 Windows + git-bash，均已验证）

| 工具 | 版本/路径 | 备注 |
|---|---|---|
| JDK | 17 @ `C:\Android\jdk-17.0.20.1+1` | `~/.bashrc` 已导出 JAVA_HOME+PATH |
| Gradle | 8.13 @ `C:\Android\gradle-8.13` | **用本地 gradle，别用 wrapper** |
| Android SDK | `C:\Android`：`platforms;android-36`、`build-tools;36.0.0`、`platform-tools` | licenses 已接受 |
| JADX | 1.5.1 @ `C:\Android\jadx` | 逆向用 |
| adb | `C:\Android\platform-tools\adb` | 真机 `3313dc5e` 在线 |

### 15.2 命令

```bash
# 构建（必须用本地 gradle，不要用 ./gradlew —— wrapper 被代理破坏）
/c/Android/gradle-8.13/bin/gradle :app:assembleDebug

# 安装到真机
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 重启作用域进程，让新 hook 生效
adb shell am force-stop com.miui.screenshot

# 清日志 + 抓 hook 日志（注意 tag 是 LSPosedFramework）
adb logcat -c
adb logcat -s LSPosedFramework:* -d | grep -E "SnapperX|H4|H6|H7|H8|H10"
```

- 产物：`app/build/outputs/apk/debug/app-debug.apk`（重构后无内置 native OCR，体积应远小于旧版 227MB）。
- 当前有 debug 与 release 两个标准 build type；Release 尚未启用 R8，也未配置正式签名。
- **版本号**：`libxposed=101.0.0`、`AGP=8.13.0`、`Kotlin=2.1.21`、`MIUIx=0.4.5` 已 pin 并实际构建；room/coil/onnxruntime 等未接入坐标仍需在未来使用前重新确认。

---

## 16. 调试方式

- **adb logcat**：主调试手段。
  - 过滤关键词：`LSPosedFramework`（**不是** `SnapperX`）。
  - 常用：`adb logcat -s LSPosedFramework:* -d | grep -E "H4|H6|H7|H8|H10|SnapperX"`。
- **真机交互测试**：改完 → `force-stop com.miui.screenshot` → 用户按键触发 → 抓日志。
- **JADX 逆向**：`re-artifacts/jadx-out/screenshot/sources/` 是反编译产物，定位混淆类/方法结构用。
- **dumpsys package**：查版本号（`dumpsys package com.miui.screenshot`）。
- **未使用**：Frida、native crash log、Network Inspector（本项目无需）。
- **关键调试锚点日志**（现有代码已埋）：
  - `H4 HIT: Bitmap <w>x<h> ...` — 裁剪命中。
  - `H7 HIT: controller captured` — 控制器捕获。
  - `inject: 6-in-row added ...` — 动作栏注入成功。
  - `H10 method B called with args: ...` / `H10 HIT: invoked partial ...` — H10 命中（当前无 UI 是预期内问题）。

---

## 17. Git 状态

- **当前仓库状态：`fatal: not a git repository`** —— 项目**没有** `git init`，无分支、无 commit 历史、无 diff。
- 所有「历史」只存在于对话上下文和 `docs/`、`AGENTS.md` 注释里。
- 如需版本控制，建议 `git init` 并首次 commit（但这是用户未要求的事，接手后可询问）。

---

## 18. 外部参考项目

| 项目/文档 | 用于参考什么 | 实际复用？ | 对应模块 | 是否推荐 |
|---|---|---|---|---|
| **Snapper 3**（iOS 越狱截图增强，`.deb` 在 `docs/archive/reference/`） | 交互理念（框选后 Action Pipeline：Pin/OCR/翻译/标注/保存/分享） | 仅理念 | 整体产品定位 | ✅ 理念仍适用 |
| **libxposed**（`io.github.libxposed:api`/`:service` 101.0.0） | 现代 Xposed API | ✅ 直接依赖 | `:app` | ✅ |
| **LSPosed** | 模块宿主框架 | ✅（真机运行环境） | 运行时 | ✅ |
| **DexKit**（`org.luckypray:dexkit` 2.0.6） | 混淆符号解析（原计划） | ❌ 宿主内已作废，仅声明未用 | — | ⚠️ 仅离线场景可考虑 |
| **JADX**（1.5.1） | 反编译 `com.miui.screenshot` 做逆向 | ✅（本地工具） | 逆向流程 | ✅ |
| **PaddleOCR / ppocr-android** | 原计划内置 OCR | ❌ 已删（改用原生 OCR） | 已删 `:ppocr-sdk` | ❌ 不再需要 |
| **compose-miuix-ui 0.4.5** | App Settings UI | ✅ 已接入（用户明确批准） | `:app` | ✅ Apache-2.0 |

---

## 19. 重要设计决策记录（ADR）

### ADR-001：Thin Hook, Thick App
- **标题**：Hook 层只做路由，重业务复用系统能力。
- **状态**：已采纳（贯穿全程）。
- **背景**：v1.0 设计文档提出「不再造一个截图 App」。
- **决定**：Hook 小米原生区域截图，100% 复用冻结/选区/裁剪/保存，只在选区→保存之间插 Action Pipeline。
- **原因**：避免自绘选区/自建截图基础设施的巨量工作与不稳定。
- **替代方案**：MediaProjection + 自绘选区（降级为未来 AOSP fallback）。
- **影响**：架构上 `hook-api`/`hook-xiaomi` 分离，宿主进程禁跑重活。

### ADR-002：libxposed 锁 101.0.0
- **标题**：现代 libxposed API 版本选型。
- **状态**：已采纳。
- **背景**：102.x 的 `:service`/`:interface` 要求 `minCompileSdk=37`。
- **决定**：锁 101.0.0。
- **原因**：compileSdk 36 / AGP 8.13.0 上限；101 已是现代 API，真机 api=102 框架能加载。
- **影响**：`libs.versions.toml` 中 `libxposed=101.0.0`。

### ADR-003：MVP 收窄为「原生 UI + 2 键」
- **标题**：2026-08-27 重构，砍掉 Thick App 路线。
- **状态**：已采纳。
- **背景**：早期 13 模块骨架含独立进程/内置 OCR/IPC 搬图。
- **决定**：MVP = 在原生动作栏加「OCR 识别」「OCR 翻译」2 键，进程内复用原生能力。
- **原因**：`Thin Hook` 原则落地；内置 native OCR/搬图 IPC 非必需且重。
- **影响**：删除 `ipc`/`ppocr-sdk`/`core-session`/`hook-bridge`/`feature-pin`/`feature-annotation`/`feature-export` 7 个空模块，`settings.gradle.kts` 仅 6 模块。

### ADR-004：OCR/翻译走小米原生
- **标题**：复用 `com.xiaomi.aiservice`（taiyi OCR）+ `com.xiaomi.aiasst.vision`（翻译卡）。
- **状态**：已采纳并真机验证。
- **背景**：原方案内置 PP-OCRv6 + 自建翻译 Provider。
- **决定**：OCR 主路径 taiyi `ocr_ner`，fallback IVisionService；翻译拉起原生翻译卡。
- **原因**：复用「识别+显示」，无模型下载、无 API key、无 native 库。
- **影响**：`feature-ocr`/`feature-translate` 均为进程内反射调用系统能力。

### ADR-005：图源同进程（H4 缓存 + H7 点击时派生）
- **标题**：裁剪 Bitmap 不搬图、不 IPC。
- **状态**：已采纳。
- **背景**：早期方案经 HardwareBuffer/SharedMemory 搬图到 App 进程。
- **决定**：H4 缓存进程内副本 + H7 捕获控制器点击时派生。
- **原因**：图已在 `com.miui.screenshot` 堆内，无需搬；且小米懒裁剪导致 H4 缓存常空，必须点击时派生。
- **影响**：`CroppedRegionCache` + `currentCrop`；删除 `:ipc`。

### ADR-006：混淆符号用「离线 RE + 版本键 profile」而非宿主内 DexKit
- **标题**：Hook 目标解析策略。
- **状态**：已采纳。
- **背景**：宿主内 DexKit 因 LSPosed 受限 linker namespace 失败。
- **决定**：离线 JADX RE 生成版本键 `.properties`（含混淆名），宿主侧 `loadClass` + 结构核验反射，失败回落原生。
- **原因**：绕过 DexKit 宿主加载限制；符合「Thin Hook」。
- **影响**：`hookprofile-hyperos3-a16.properties` + `resolveMethod`/`resolveConstructor` 结构核验；RE-004 仍 pending（离线脚本化）。

### ADR-007（进行中）：H10 区域截图路由策略
- **标题**：把全屏截图改成区域截图。
- **状态**：**进行中，方案已否定一次，待切换到新方案**。
- **背景**：用户要求电源键+音量下触发区域截图。
- **已否定的决定**：hook `TakeScreenshotService.B`（方法 B）→ 反射调 `A`（方法 A）。
- **否定原因**：`A` 非自包含入口，缺 `e.handleMessage` 的静态状态初始化，无 UI + 弹「无法保存」（§10.5）。
- **新决定（已采纳并真机验证）**：hook 内部类 `TakeScreenshotService$e#handleMessage`，把 `what==0 && obj.getType()==1` 改写成 `what=3` 放行原方法。
- **影响**：`installForcePartial` 需重写；profile 的 H10 键需相应调整。

---

## 20. Codex 接手指南

第一次进入项目，按以下顺序：

1. 读本 HANDOFF.md（尤其 §10、§21）。
2. 读 `README.md`、`AGENTS.md`（Agent 地图）。
3. 确认不是 git 仓库（无历史可查，以 docs 为准）。
4. 看 `settings.gradle.kts`（6 模块）和 `docs/TASKS.md`（任务状态）。
5. **读核心文件**：
   - `hook-xiaomi/.../HyperOS3Android16Adapter.kt`（全部 Hook 逻辑）。
   - `app/.../SnapperXModule.kt` + `SnapperXCore.kt`（入口 + 编排）。
   - `hook-xiaomi/.../resources/snapperx/hookprofile-hyperos3-a16.properties`（混淆符号）。
   - **`re-artifacts/jadx-out/screenshot/sources/com/miui/screenshot/TakeScreenshotService.java`**（H10 根因就在这）。
6. 执行构建：`/c/Android/gradle-8.13/bin/gradle :app:assembleDebug`（确认可编译）。
7. 确认当前未完成任务：**H10 force-partial**（§10.5 的明确方案）。
8. **在充分理解 `TakeScreenshotService` 的 A/B/e 三者关系之前，不要动手改 H10**。
9. **不要大规模重构**：现有 H4/H6/H7/OCR/翻译均已真机验证，改动只聚焦 H10，别动已验证的代码。

---

## 21. Context Recovery（上下文恢复 —— 最重要部分）

> 这些信息**不在源码里、不在 README 里**，但若 Codex 不知道就会做出错误判断。

1. **H10 的根因和正确方案（已解决并真机验证）**：
   - 真正的截图消息分发器是 **内部类 `TakeScreenshotService$e`**（`private static class e extends Handler`），`onBind` 返回 `new Messenger(f8385j)`，`f8385j = new e(this)`。外层 `TakeScreenshotService` **没有** `handleMessage`，只有 `v(Message)`（helper，只设 messenger + `f8373l++`）。
   - `A()` 里有 `if (f8374m)` 才上 UI；`f8374m` 是**静态**「partial 进行中」标志，只在 `e.handleMessage` 的 case 3 分支被置 true。**直接反射调 `A()` 因 `f8374m=false` 不上 UI + 弹「无法保存」**——这是此前「hook 方法 B → 反射调 A」失败的根因。
   - **已采用的正确方案**：hook `TakeScreenshotService$e#handleMessage`，before-hook 读 `msg.what`（=0）并反射读 `msg.obj.getType()`（`obj`=`com.android.internal.util.ScreenshotRequest`），若 `what==1` 或 `(what==0 && getType()==1)` 就 `msg.what = 3`，放行原方法。
   - 验证日志：`H10 handleMessage: what=0 obj=com.android.internal.util.ScreenshotRequest getType=1` → `H10 HIT: rewrote what 0→3`。

2. **消息类型不是直接 `msg.what`（最容易踩的坑）**：
   - 电源键+音量下 → `what=0` + `obj.getType()=1`（全屏）→ 方法 B。
   - 三指长按 → `what=0` + `obj.getType()=3`（普通区域）→ 方法 A（`what=3` 已被 H10 改写验证成功）。
   - `handleMessage` 开头是 `if (i5 == 0) i5 = obj.getType()`，所以把 `what` 改成非 0 就跳过这个分支直接进 switch。

3. **`f8374m` / `f8373l` 两个静态标志是状态陷阱**（H7 dismiss 已踩过一次）：
   - `f8374m` = static「partial 进行中」；`f8373l` = static runningCount。
   - `TakeScreenshotService.t()` 里：`if (controller != null && !controller.T()) f8374m = false;` 然后 `f8373l--`，`≤0` 则 `s()` 清理。
   - 所以 **任何**绕过 `e.handleMessage` 直接调 `A()`/`B()` 的尝试，都会因这两个静态状态没被正确初始化/递增而状态错乱。

4. **`d`（AnimationFinishCallback）的构造**：
   - 真实构造是 `d(TakeScreenshotService)`（私有，1 参）；另有 synthetic `d(TakeScreenshotService, a)`（2 参，丢弃第二参）。
   - 现有 `installForcePartial` 用 `declaredConstructors.firstOrNull { parameterTypes.size == 2 }` 找到 synthetic 2 参构造，传 `(service, null)` 能构造成功，但这整条路是错的（见上），**新方案不再需要构造 `d`**。

5. **主开关当前「默认 ON」是有意为之**：`isHookEnabled` 读不到 prefs 就返回 `true`（安全兜底）。用户明确接受「常开、关不掉」的现状（因为 A16 权限问题取消开关）。不要试图恢复那个读不到的开关，除非先解决跨进程 prefs 读取。

6. **已真机验证过的功能不要动**：三指长按 → 6 键注入、OCR 识别复制剪贴板、翻译拉起原生卡 + 自动关闭浮层。这些是最近一个「完美」里程碑，用户很满意。改 H10 时若破坏它们会被强烈不满。

7. **用户对「猜着做」零容忍**：历史上用户多次因我「先改代码再撞运气」而愤怒。接手后每次改 H10 前，先拿出「`e.handleMessage` 可解析 + `msg.what` 实测值」的日志证据，再改。

8. **反编译产物是权威参考**：`re-artifacts/jadx-out/screenshot/sources/` 是 `com.miui.screenshot` vc 10602018 的完整反编译，改 H10 前先在里面搜 `handleMessage`、`A(`、`B(`、`f8374m` 把关系彻底搞清。

9. **版本号门控**：profile 的 `screenshot.versionCode=10602018` 与运行时 `readOwnVersionCode` 不符时会直接回落原生。改 H10 若发现「hook 没装」，先查日志里的 `vc=` 是否匹配、`H10 ... resolved` 是否出现。

10. **`getIdentifier` 用资源名而非混淆字段**：H6 注入找原生键用 `res.getIdentifier("btn_save","id","com.miui.screenshot")`，资源名跨版本稳定，别改成按混淆字段名找。

---

*本文档整理自 2026-08-27 会话的完整上下文 + 项目源码 + `docs/` 交叉验证。所有「不确定」之处已明确标注。H10 force-partial 已真机验证通过（§10）；剩余 P1/P2/P3 收尾项见 §11。*
