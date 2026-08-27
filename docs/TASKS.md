# 任务 Backlog（一任务一 Issue，文档驱动）

> 每条含 **Definition of Done (DoD)**。通用 DoD 见 `DESIGN.md` §64（回落原生已手测 / 不碰红线 §5 / 有最小验证 / 不入库密钥·模型·APK·像素 / 更新 docs）。
> 状态：☐ 待办 · ◐ 进行中 · ☑ 完成。
> **MVP 路线（2026-08-27 重构后）**：在小米原生"区域截图"底部动作栏（重画/分享/编辑/保存）旁**加 2 键**——**OCR 识别** 与 **OCR 翻译**，复用原生 UI，进程内 `addView` 直改布局。OCR = 进程内直调小米原生 `IVisionService`；翻译 = 拉起原生翻译词典卡。**不新起进程、不搬图 IPC、不自带 native OCR、不自绘选区。** 任何环节失败必回落原生。

## 里程碑

- **M0 文档 + 骨架** · ☑：设计文档 + 多模块骨架 + RE 模板/脚本。
- **M1 打通 H4（只读命中）** · ☑：真机 6 次 `H4 HIT` 确认能安全拿到裁剪 Bitmap（HOOK-001）。
- **M2 UI 注入 + 图源缓存** · ◐：ActionBar 加 2 键（缩原 4 键腾位）+ 缓存 H4 裁剪 Bitmap 作 OCR 输入。
- **M3 接线 OCR + 翻译** · ☐：OCR 键调 `XiaomiVisionOcr`；翻译键 OCR 后拉 `NativeTranslateLauncher`。
- **M4 兼容 + 打磨** · ☐：熔断 + 回落三态手测 + 主开关设置。

---

## Phase 0 · 逆向（只读）

### RE-001 采集设备/包基线 · ☑
- DoD：`scripts/re/device-facts.sh` 只读跑通；回填 `package-info.md` 与 DESIGN §14。**已完成**（真机 fuxi / OS3.0.307 / A16）。

### RE-002 拉取 APK · ☑
- DoD：`pull-miuiscreenshot.sh` 只读 pull base.apk 到 `re-artifacts/`（git-ignored）。**已完成**：`com.miui.screenshot-10602018` / `com.xiaomi.aiasst.vision-540120420` / `com.miui.contentcatcher-320260204`。

### RE-003 JADX 反编译 + 区域截图链 · ☑
- DoD：回填 `screenshot-callgraph.md` / `partial-callgraph.md`。**已完成**：H4 裁剪 choke point `s2.AbstractC0742a.c()` / 会话 `p2.C0664o.D()` 已定位。

### RE-004 DexKit 离线 profile 生成器（「只扫描不 Hook」）· ◐
- DoD：debug 生成器按 versionCode 产出版本键 profile（**不注入宿主**）；回填 `hook-candidates.md`。
- 进度：宿主内 DexKit **作废**（LSPosed 受限 linker 命名空间加载不了 `libdexkit.so`——见 HOOK-001 与记忆 [[dexkit-in-host-dead-end]]）。改**离线 JADX RE** 定位混淆描述符 → 版本键 `.properties`（vc 10602018 → `s2.a#c(int,int,Bitmap,Bitmap,Rect):Bitmap`），宿主侧只 `loadClass`+结构核验。真机 6 次 `H4 HIT` 已验证。**pending**：把离线解析脚本化（新 versionCode APK → 自动出 profile），供 COMPAT-001 跨版本扩展。

### RE-005 原生翻译 SDK 契约 · ☑
- DoD：`native-translation.md` 六问有结论。**已完成**：确认原生翻译 SDK 仅文本/音频、无图像入口；图像翻译内部自走 MediaProjection。→ 结论被 **RE-007** 的路线取代（见下），但事实仍有效。

### RE-006 ActionBar 注入点 · ☑（静态定位，2026-08-27）
- DoD：定位加键的容器/绑定/控制器/hook 点，回填 `hook-candidates.md`（H6 卡片）。
- **已完成**：布局 `R.layout.partial_screenshot`（`N.f12289a`）；底部动作栏容器 `Q2.C0713a.f12509d`（`M.f12265c` 的 `RelativeLayout`）；原生 4 键 `btn_repaint/btn_share/btn_edit/btn_save`；控制器 `p2.C0664o`（900 addView / ~1071 接线）。**hook 点**：推荐 after `Q2.C0713a#c(LayoutInflater,ViewGroup,boolean)`（binding 工厂，每次 inflate 必调）。**稳健要点**：注入用稳定资源 id（`getIdentifier("btn_save","id",…)` + `findViewById`）克隆样式，不依赖混淆字段。待真机注入验证。

### RE-007 OCR + 翻译 调起契约 · ☑（已验证，2026-08-27）
- DoD：`native-translation.md` 记录两条已验证进程内契约。
- **已完成**：
  - **OCR**：`com.xiaomi.aicr.vision.VisionManager(Context)` 构造即绑 `AiCrCoreService` → 私有 `mService` = `IVisionService`；`setImage(Bitmap)`（TX1）+ `doOCRRecognize(int)`（TX4）→ 公有 `total_text`。native 跑独立 `com.xiaomi.aicr` 进程，崩溃杀不到宿主 → 进程内直调安全。
  - **翻译**：拉 `com.xiaomi.aiasst.vision/.intent.IntentAiTranslateServiceActivity`（action `miui.intent.action.IntentAiTranslateServiceActivity`，extras `from=contentextension`/`floatingWindowType=startDictionaryTranslationWindow`/`text`/`sourceLang`/`destLang`）→ `b.w0()` → 悬浮词典卡。真机验证 + 交叉核对 `control/translation/b.java`。

---

## Phase 1 · Hook 打通

### HOOK-001 H4 观察落点（不改行为）· ☑（真机确认命中 2026-08-26）
- 内容：裁剪结果处注入**只读观察**，确认能安全拿到产物与类型/时机（DESIGN §41）。
- DoD：真机日志（**不含像素**）确认命中；关开关=全程原生；异常静默放行；R8 keep 初稿。**已达成**。
- 要点存档：
  - `SnapperXModule : XposedModule(), HookHost`（现代 libxposed 101.0.0）；`onPackageLoaded` 仅 `isFirstPackage && pkg==com.miui.screenshot`；`HyperOS3Android16Adapter.resolve()`（版本键 profile + 宿主侧结构核验反射）→ `host.observe()` 装 `PROTECTIVE` around-hook：`proceed()` 后只读 `宽x高/config/mutable` 打日志，原样返回。
  - 关开关 `getRemotePreferences("snapperx").getBoolean("hook_enabled", true)`；异常/熔断（3 次失败）全程原生。
  - **纠错记忆**：现代 libxposed `log()` 走 tag **`LSPosedFramework`** 而非 `SnapperX`（[[lsposed-framework-logcat-tag]]）——最初按 `SnapperX` 过滤误判未注入。
  - 真机：6 次区域截图 → 6 × `H4 HIT: Bitmap <w>x<h> config=ARGB_8888 mutable=true`（不同选区，无像素入日志）。
- ☐ 仍待补：关开关 / 版本不匹配 / 构造崩溃三条回落路径逐条真机手测（并入 COMPAT-001）。

### IMG-CACHE-001 缓存 H4 裁剪 Bitmap 作 OCR 输入 · ◐（代码完成，待真机验证）
- 内容：H4 around-hook 把裁剪产物 Bitmap 的**引用**存进进程内单槽缓存（弱引用/`SessionHolder`），供同进程 UI 注入的 OCR 键读取。**不搬图、不 IPC、不拷贝像素到日志/磁盘**。
- DoD：OCR 键点击时能取到"当前这次截图"的裁剪 Bitmap；新截图覆盖旧缓存；产物被原生消费/回收后不再持有（避免泄漏）；取不到 = 键 no-op。
- 进度（2026-08-27，`:hook-api:compileDebugKotlin` + `:hook-xiaomi:compileDebugKotlin` **BUILD SUCCESSFUL**）：`hook-api/CroppedRegionCache`（单槽，`put` 存**不可变 ARGB_8888 副本**——原生裁剪 Bitmap 是 `mutable=true` 且随后被 save AsyncTask 消费/可能回收，故必须防御性 copy 而非持原引用；`put` 时回收旧副本防泄漏；`peek` 只读不回收；`clear` 供 UI dismiss 时清；线程安全 `synchronized`）。H4 observer 命中即 `CroppedRegionCache.put(bmp)`（像素只进本进程堆、绝不入日志）。**待真机验证**：连点两次截图确认缓存刷新 + 无泄漏（接 WIRE-OCR-001 一并测）。

### UI-INJECT-001 ActionBar 加 2 键（缩 4 + 加 2）· ☑（真机验证，2026-08-27）
- 依赖 RE-006。内容：after-hook `Q2.C0713a#c(...)`（或 `p2.C0664o` 接线方法）→ 从根视图用稳定资源 id 定位 `btn_save` 所在容器 → 克隆键样式 `addView` 2 个新键（OCR/翻译）+ 原 4 键缩位重排。
- DoD：真机区域截图后底部出现 6 键且布局不错位；注入失败静默 no-op（原生 4 键与截图流程不受影响，红线 §5）；不依赖混淆字段（仅资源名）；扩展 `hook-api` 支持"变异 after-hook"（`addView` 而不改返回值）。
- **已完成**：`[ 重画 分享 编辑 保存 | 识别 翻译 ]` 真正同排，接入原生 `layout_toEndOf` 链、缩位重排、无漂移；克隆 `btn_save`/`text_save` 样式；`mirrorReveal` 逐帧镜像原生进出场动画（六键同步显隐）；两新键复用原生磨砂模糊 **H9 `C2.d.h(View[])`**（按形状解析，仅类名入 profile），未解析/特性关时回落克隆 `icon_bg`。图标：识别=白色取景框扫描线；翻译=白色 中/A 字形。

### COMPAT-001 熔断器 + 版本探测 + 回落手测 · ☐
- DoD：同 boot 3 崩溃 → 停用拦截 + 恢复原生 + 写保护存储标志；关开关 / 版本不匹配 / 构造崩溃 / 注入失败四态均等同原生（逐条真机手测，见 `TESTING.md`）；Settings 可一键恢复（§70）。

---

## Phase 2 · 两个功能键

### WIRE-OCR-001 OCR 识别键接线 · ☐
- 依赖 IMG-CACHE-001 + UI-INJECT-001 + RE-007。内容：OCR 键点击 → 取缓存裁剪 Bitmap → `feature-ocr` `XiaomiVisionOcr.recognize(ctx, bitmap)`（后台线程）→ 结果落"复制到剪贴板 / toast / 交分享"。
- DoD：真机对含文字选区识别出 `total_text`；首用模型下载中或服务缺失 → 优雅 no-op（不崩、不卡主线程）；**OCR 文本绝不入日志**（红线）。

### WIRE-TRANS-001 OCR 翻译键接线 · ☐
- 依赖 WIRE-OCR-001 + RE-007。内容：翻译键 → OCR 出文本 → `feature-translate` `NativeTranslateLauncher.translate(ctx, text)` 拉起原生翻译词典卡。
- DoD：真机点翻译键弹出原生悬浮翻译卡且带入 OCR 文本；文本为空或目标 Activity 缺失 → no-op；翻译内容不入日志。

### SETTINGS-001 主开关设置（最小面板）· ☐
- 内容：`:app` 一个最小 Settings（Compose+Miuix）——主开关（写 `snapperx` remote prefs `hook_enabled`）+ 状态/熔断显示 + 一键恢复原生。**MVP 不做**引擎选择/Pin/标注等重面板。
- DoD：真机切主开关后重启作用域即生效（ON=注入 2 键，OFF=全程原生）；写 prefs 异常默认 ON。

---

## 工程

### BUILD-001 真机构建验证（重构后重跑）· ◐
- DoD：`gradle help` 与 `:app:assembleDebug` 通过；核实并 pin `libs.versions.toml`；更新 `TESTING.md`。
- 进度：重构前（13 模块 + 内置 native OCR）曾 `:app:assembleDebug` **BUILD SUCCESSFUL**（~227MB APK）。**2026-08-27 重构后**：模块降为 6（见"已裁剪"）、移除 onnxruntime/opencv 内置 native OCR、`feature-ocr`/`feature-translate` 换真码——**需按新结构重跑 `gradle projects` / `:app:assembleDebug` 核验**（APK 体积应大幅下降，无 native OCR 运行时）。工具链在 `C:\Android`（JDK 17 + Gradle 8.13 + JADX 1.5.1）。
- ⚠️ libxposed 锁 101.0.0（102.x 要 `minCompileSdk=37` > 本项目 36）。⚠️ Gradle wrapper 自下载被代理破坏，用本地 `gradle` 绕过（见 `TESTING.md`）。

---

## 已裁剪（2026-08-27 重构，MVP 收窄至"原生 UI + 2 键"）

> 下列均属旧"Thick App / 独立进程 / 自研引擎"路线，与新的"进程内复用原生"MVP 冲突或非必需，已删除模块或降级为 backlog 之外。

- **删除模块**（均为空骨架，0 代码）：`ipc`（HardwareBuffer/SharedMemory 搬图）、`core-session`（CaptureSession 状态机）、`ppocr-sdk`（PP-OCRv6 内置引擎）、`hook-bridge`、`feature-pin`、`feature-annotation`、`feature-export`。
- **裁剪任务**（原 backlog，MVP 不做）：
  - HOOK-002 搬图到 App 进程（`:ipc`）→ **删**：图源同进程（H4 缓存 Bitmap），无需搬。
  - SESSION-001 CaptureSession 状态机 → **删**：无独立 App 进程会话，键点击即用即走。
  - BRIDGE-001 独立 `:hook-bridge` → **并入** HOOK-001/UI-INJECT-001 的注入+回落封装。
  - OCR-001 PP-OCRv6（`:ocr` 进程 + 模型下载）→ **删**：OCR 改用原生 `IVisionService`（RE-007）。
  - PIN-001 / ANNOT-001 / EXPORT-001 / UI-001 重面板 → **移出 MVP**（未来可选，非本轮）。
- **保留红线**（仍全部生效）：不 hook 原始 KeyEvent；不在 `system_server`/`systemui`/`com.miui.screenshot` 跑**自带** native OCR·网络·重 Compose；不绕 `FLAG_SECURE`；不硬编码混淆名（走 profile/资源名解析）；不替换 `MIUIScreenshot.apk`；像素/OCR 文本/译文**绝不入日志**；hook 失败必回落原生。
