# Hook 候选卡片 · hyperos-3-a16-fuxi（JADX 回填 · RE-003）

> 每个候选一张卡（格式见 DESIGN §44）。状态流转：候选 → 已验证 → 已废弃。
> 绑定 `com.miui.screenshot` versionCode `10602018`（versionName `RELEASE-1.6.2.18`）。
> 名称来自 JADX 1.5.1 静态反编译（`re-artifacts/jadx-out/screenshot/`）。**混淆名**（如 `p2.C0664o`）为该 APK 内的稳定符号，但**跨 versionCode 会漂移**。当前实现把离线结果写入 version-keyed profile，宿主只做 `loadClass` + 结构核验；宿主内 DexKit 路线已否决。
> 2026-09-23 校准：H3/H4/H6/H7/H9/H10 均已在 vc `10602018` 真机验证；H3 当前落点是具体矩形监听器真实二进制名 `r2.c#onTouch`，只变换临时事件坐标以实现四边磁吸。H6 当前已从历史六键扩展为七键。H11 已由早期的 dispatcher 空消息改为 Android 16 系统截图键，以保留 framework Messenger 生命周期和原生预览→编辑退出链。下文“加 2 键”和较早的“待真机”字样属于当时逆向记录，不表示当前功能状态。
> ⚠ 全程未导出任何屏幕像素；以下仅类/方法结构。

## §43 十四问回答区

1. **区域截图入口类/方法 & 触发方**：入口 `com.miui.screenshot.TakeScreenshotService`（Service，收 `Messenger` 消息）。内部 `Handler`（`TakeScreenshotService.e.handleMessage(Message)`，**JADX 未能反编译**，"instructions count: 322"）按消息分派到 `A(int, float[], d, Messenger)`（区域）或 `B(boolean, Messenger)`（全屏）。触发方经 SystemUI/系统侧通过 Messenger 投递（非本进程直接调用）。→ H1 候选。
2. **选区确认类/方法 & 输出类型**：抽象控制器 `r2.AbstractViewOnTouchListenerC0724d`（目录 `R2/`，`package r2;`），`onTouch()` 处理拖拽，`abstract Rect d()` 返回选区矩形，`abstract void e(Rect, PartialScreenshotView)` 落定选区。输出 = `Rect` + 形状产物 `s2.f`（持 `Rect f12697d`）。→ H3 候选。
3. **裁剪位置 & 输入输出类型（H4 关键）**：`p2.C0664o.D(C0664o, L2.a)`（worker 线程"saveScreenshotInWorkerThread"）内 `Bitmap b5 = f12323o.b(f12327s)` —— 输入=全屏 `Bitmap f12327s` + 选区控制器 `f12323o`，输出=裁剪后 `Bitmap`。真正裁剪原语 `s2.AbstractC0742a.c(int w, int h, Bitmap mask, Bitmap full, Rect rect)`（`s2/AbstractC0742a.java:123`）：`Bitmap.createBitmap(full, rect.left, rect.top, w, h)` + 非矩形走 PorterDuff `DST_IN` 掩膜。→ **H4 主落点**。
4. **裁剪产物类型**：`android.graphics.Bitmap`（`ARGB_8888`；`f12327s` 在 `C0664o.java:885` 被 `copy(ARGB_8888, false)` 深拷贝）。**非** HardwareBuffer/文件——静态阶段确认产物是堆内 Bitmap。
5. **产物生命周期 & 安全读取时刻**：`f12323o.b(f12327s)` 返回的 `b5` 在 `C0664o.D()` 内立即交给 `new com.miui.screenshot.L(ctx, b5, PNG, aVar)`，由 `com.miui.screenshot.O`（AsyncTask）在 worker 线程压缩保存。**安全读取窗口 = `b5` 生成后、`L`/`O` 消费前**，同一 worker 线程。此刻可只读拿到裁剪 Bitmap（H4 观察点）。
6. **保存方法签名 & 是否 MediaStore**：是。`com.miui.screenshot.util.MediaUtils.save2MediaStore(...)` 用 `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`；`MediaUtils.m(Context, S)` 收尾通知，`S` = `NotifyMediaStoreData(filePath, fileName, w, h, time, totalFinisher)`。保存完成经 `L2.a.b(Uri)` 回调 → `TakeScreenshotService.z(uri, messenger)`。→ H5 候选。
7. **长截图/滚动分支 & 共用代码**：**不共用**区域裁剪链。长截图/滚动走独立组件：`com.miui.screenshot.accessibility.ScreenshotAccessibilityService`（+`q`/`r`/`s`）、`ScreenshotScrollView`、`ScreenView`、`C0435n`（全屏）。区域链（`C0664o`+`AbstractViewOnTouchListenerC0724d`+`s2.*`）与之分离 → SnapperX 首发只 Hook 区域链，长截图不受影响（回落安全）。
8. **形状截图表示 & 裁剪应用**：形状由系统属性 `sys.miui.screentshot.partial.shape` 选择（`C0664o.A(C0664o)`）：`ellipse`→`R2.C0721a`、`rect`→`R2.C0723c`、其它/自由→`R2.C0722b`。每个 `AbstractViewOnTouchListenerC0724d.b(Bitmap)` 委派到对应 `s2.f` 产物（`C0721a`→`s2.C0743b.i()`；矩形/自由类似 `s2.g.i()`/`s2.C0744c.o()`），最终都汇聚到 `s2.AbstractC0742a.c(...)`：矩形直接 `createBitmap` 裁剪，椭圆/自由再叠 `DST_IN` 掩膜。→ **`s2.AbstractC0742a.c()` 是所有形状的统一裁剪 choke point**。
9. **截图流程所在进程**：`com.miui.screenshot`（独立进程，非 system_server/systemui）。→ scope 首发只需 `com.miui.screenshot`；OCR/网络/重活**禁**在此进程（DESIGN §5），必须搬到 App/`:ocr`。
10. **FLAG_SECURE 特殊处理**：裁剪链（`C0664o`/`s2.*`/`r2.*`/`MediaUtils`）内**未见** `FLAG_SECURE`/`setSecure`/`isSecure` 引用。全屏帧 `f12327s` 由 `Q2.i.e(context)` 提供（见 partial-callgraph.md），FLAG_SECURE 由更上游的抓帧层处理。→ SnapperX **只消费系统合法给到的像素，绝不绕过**（DESIGN §5 硬约束）；若上游给的是被遮挡帧，我们照单全收。
11. **是否经 systemui**：截图请求经 `Messenger` 从系统侧投递到 `TakeScreenshotService`，但**裁剪/保存全在 `com.miui.screenshot` 进程内**。→ scope 无需放开到 `com.android.systemui`（scope.list 保持仅 `com.miui.screenshot`）。
12. **与原生识屏/翻译对接点**：`com.miui.screenshot` 持 `com.miui.voiceassist.READ_SCREEN_RECOGNITION_PROVIDER`；对接细节见 `native-translation.md`（结论：原生 SDK 只吃文本/音频，不吃图像 → SnapperX 需自行 OCR 后喂文本）。
13. **对 versionCode 敏感的签名**：**全部混淆名**（`p2.C0664o`、`s2.AbstractC0742a`、`r2.AbstractViewOnTouchListenerC0724d`、`R2.C0721a/b/c`、`com.miui.screenshot.L/O`）跨版本必漂移。**稳定锚点**（DexKit 特征）：系统属性串 `sys.miui.screentshot.partial.shape`、日志 tag `"PartialScreenshot"`、`MediaStore.Images.Media.EXTERNAL_CONTENT_URI` 调用、`Bitmap.createBitmap(Bitmap, int, int, int, int)` + `PorterDuff.Mode.DST_IN` 的组合、`Messenger` handler 分派。
14. **可注入的无害观察点**：H4 首选——`p2.C0664o.D()` 内 `f12323o.b(f12327s)` 返回后只读观察裁剪 Bitmap 的尺寸/时机（**不落像素日志**）。次选 H3——`AbstractViewOnTouchListenerC0724d.d()` 读选区 `Rect`。均先"观察不改"（HOOK-001）。

---

## 候选卡片

### 候选：裁剪结果发射点（H4 · 主落点）
- **Hook 代号**：H4
- **类**：`p2.C0664o`（区域会话控制器；混淆名，DexKit 解析）
- **方法**：`D(p2.C0664o, L2.a)` —— worker 线程裁剪+保存编排（"saveScreenshotInWorkerThread"）
- **裁剪原语**：`s2.AbstractC0742a.c(int, int, Bitmap, Bitmap, Rect)`（`s2/AbstractC0742a.java:123`）= 所有形状统一 choke point
- **依据**：`Bitmap b5 = f12323o.b(f12327s)`（`f12323o`=`r2.AbstractViewOnTouchListenerC0724d`，`f12327s`=全屏 Bitmap）→ 紧接 `new com.miui.screenshot.L(ctx, b5, PNG, aVar)`；`AbstractC0742a.c` 内 `Bitmap.createBitmap(full, rect.left, rect.top, w, h)` + `DST_IN` 掩膜
- **产物**：`android.graphics.Bitmap`（ARGB_8888，堆内）；生命周期 = 生成后同 worker 线程即被 `L`/`O` 消费；安全读取窗口在消费前
- **风险**：类/方法名 versionCode 敏感（必走 DexKit）；不触及 FLAG_SECURE（链内无引用）；大 Bitmap **禁走普通 Binder**，搬运用 HardwareBuffer>SharedMemory>file（DESIGN §46）
- **回落**：`try { snapper(b5) } catch { log; 原生继续走 L/O 保存 }`（DESIGN §13）
- **状态**：候选（待 HOOK-001 真机只读命中确认）

### 候选：选区确认（H3）
- **Hook 代号**：H3
- **类/方法**：`r2.AbstractViewOnTouchListenerC0724d`（`R2/`，`package r2;`）· `d()`→`Rect`、`e(Rect, PartialScreenshotView)` 落定、`onTouch()` 交互；具体形状 `R2.C0721a`(椭圆)/`C0722b`(自由)/`C0723c`(矩形)
- **产物**：`Rect`（选区）+ 形状产物 `s2.f`（持 `Rect f12697d`，`b(Canvas)` 绘制）
- **依据**：`abstract Bitmap b(Bitmap)` / `abstract Rect d()` / `abstract void a(PartialScreenshotView)` 抽象契约；`PartialScreenshotView` 持 `s2.f f8136b` + `setProduct()`
- **当前用途**：固定矩形后，Hook 具体类真实二进制名 `r2.c#onTouch(View, MotionEvent)`；读取同类唯一 `(): Rect` 方法做原生命中区镜像，仅复制并变换 `MotionEvent` 坐标，实现 12dp 进入/18dp 释放的四边磁吸
- **状态**：已验证（2026-09-23，Xiaomi 13；新建、边框缩放、整框移动）

### 候选：保存（H5）
- **Hook 代号**：H5
- **类/方法**：`com.miui.screenshot.util.MediaUtils.save2MediaStore(...)`（`MediaStore.Images.Media.EXTERNAL_CONTENT_URI`）；`MediaUtils.m(Context, S)` 收尾；压缩保存 `com.miui.screenshot.L`（Runnable，PNG）经 `com.miui.screenshot.O`（AsyncTask）执行
- **完成回调**：`L2.a.b(Uri)` → `TakeScreenshotService.z(Uri, Messenger)`
- **依据**：`C0664o.D()` 内 `new L(ctx, b5, Bitmap.CompressFormat.PNG, aVar)`；`S`=`NotifyMediaStoreData(filePath, fileName, w, h, time, totalFinisher)`
- **用途**：EXPORT-001 优先复用原生保存；SnapperX 可在此拿到最终 `Uri`
- **状态**：候选

> **H1/H2 观察点**（暂不独立立卡，先"观察不改"）：
> - H1 = `TakeScreenshotService.A(int,float[],d,Messenger)`（区域）vs `B(boolean,Messenger)`（全屏）分派；顶层 `handleMessage` **JADX 未反编译**，路由判定需 DexKit 或运行时观察。
> - H2 = `p2.C0664o`（区域会话，持全屏 `Bitmap f12327s`、形状控制器 `f12323o`、`M2.a f12325q` 计时）。会话建立 = `TakeScreenshotService.java:239` `this.f8384i = new C0664o(this, i5, fArr, this.f8380e)`。全屏帧来源 `f12327s = Q2.i.e(context)`（`C0664o.java:860`）后深拷贝 ARGB_8888。

---

## 候选：ActionBar 注入点（H6 · UI-INJECT）— 已定位（RE-006，静态确认，待真机注入验证）

> MVP 核心：在小米原生底部动作栏（重画/分享/编辑/保存 4 键）旁**加 2 键**（OCR 识别、OCR 翻译），复用原生 UI，`addView` 直改布局。**不新起进程、不搬图、不自绘选区。**

- **Hook 代号**：H6（UI 注入）
- **布局**：`R.layout.partial_screenshot`（jadx `N.f12289a` = `0x7f0d00d0`）；根 `com.miui.screenshot.PartialScreenshotRootView`。
- **ViewBinding**：`Q2.C0713a`
  - `f12506a` = 根 `PartialScreenshotRootView`（`b()` 返回它）
  - `f12508c` = 顶部 `RelativeLayout`（`M.f12264b`，遮罩区）
  - **`f12509d` = 底部动作栏 `RelativeLayout`（`M.f12265c`）← 注入目标容器**
  - `c(LayoutInflater, ViewGroup, boolean)` = ViewBinding 工厂，`inflate(N.f12289a)` 后返回已绑定的 `C0713a`
- **原生 4 键**（都在 `f12509d` 内，`layout_toEndOf` 链式排列，尺寸 `screenshot_ball_width_height_frame`）：`btn_repaint` / `btn_share` / `btn_edit` / `btn_save`（`ImageView`）+ 各自 `text_*`（`MarqueeTextView` 标签，位于键下方）。
- **控制器**：`p2.C0664o` —— `C0664o.java:900` `addView(binding.b(), …)` 上屏；`~1071` 行接线 6 个监听（`binding = this.f12312d.getValue()`，`T3.d` Lazy@字段 72；`viewmodel = this.f12318j.getValue()`，`T3.d` Lazy@字段 90）。

### Hook 策略（两选一，推荐 A）
- **A（推荐，版本稳健）**：after-hook `Q2.C0713a#c(LayoutInflater, ViewGroup, boolean) : C0713a`。它是 ViewBinding 工厂，每次 UI inflate **必调一次**、返回已绑定 binding；hook 返回后拿到 `C0713a`，向其 `f12509d`（或直接 `root.findViewById(btn_save 的父)`）注入 2 键。语义干净、不依赖控制器混淆方法名。
- **B（备选）**：after-hook `p2.C0664o` 的接线方法（~1071）。能同时拿到 `viewmodel`（`f12318j`）以复用原生点击派发，但外层方法名混淆、未 pin，稳健性次于 A。

### 稳健要点（降低跨 versionCode 漂移）
- 注入**不依赖混淆字段**：从根视图用**稳定资源 id** 定位——`res.getIdentifier("btn_save","id","com.miui.screenshot")` → `root.findViewById(id)`，取 `btn_save` 的 `LayoutParams`/父容器/尺寸 dimen 克隆样式，`addView` 2 个同规格新键并重排（原 4 键缩位 + 新 2 键）。资源**名**比混淆**符号**稳定得多。
- **图源**：OCR 输入 = 复用 **H4 缓存的裁剪 Bitmap**（同进程堆内对象，`ARGB_8888`），无需 IPC/搬图。
- **点击处理**：
  - OCR 键 → `feature-ocr` `XiaomiVisionOcr.recognize(ctx, croppedBitmap)`（后台线程）→ 结果落原生"复制/分享"或 toast。
  - 翻译键 → OCR 出文本后 `feature-translate` `NativeTranslateLauncher.translate(ctx, text)` 拉起原生翻译卡。
- **回落**：注入/OCR/翻译任一失败 = 静默 no-op，原生 4 键与截图流程**完全不受影响**（红线 DESIGN §5）。

- **状态**：已定位（静态 JADX，RE-006）；真机注入 + 缩位重排 + 点击接线待 Phase-2 迭代验证。

---

## 候选：区域会话控制器 + 即时裁剪 + 关闭（H7 · 已真机验证）

> 小米**懒裁剪**：`s2.AbstractC0742a.c()`（H4 裁剪）在选区 UI 打开期间**根本不跑**，只在保存/分享路径里才被调（`p2.C0664o.D()`）。所以 H4 缓存到点击时仍是空的——这是"点键时没有裁剪图"的原 bug。改为：捕获控制器实例，**点击时**按需派生出选区图。关闭路径也走控制器自己的静态方法。

- **Hook 代号**：H7
- **类（真实二进制名）**：`p2.o` —— ⚠ jadx 显示为 `p2.C0664o`（文件头 `renamed from: p2.o, reason: case insensitive filesystem`，`p2.o` 与 `p2.O` 在 Windows 大小写不敏感文件系统上碰撞）。`loadClass("p2.C0664o")` 会抛异常，**profile 必须载真实名 `p2.o`**。
- **构造函数**：`p2.o(Context, int, float[], Handler)`（`TakeScreenshotService.A()` 里 `new C0664o(this, i5, fArr, f8380e)`）。Hook 它只为 `captureThis` 拿实例。
- **控制器持有的两半**（运行时按**类型**唯一解析，绝不按 jadx 名）：
  - 全屏源 `Bitmap`：控制器唯一 `Bitmap` 字段（jadx `f12327s`，真实名 `s`）。
  - 选区触摸监听器：唯一 `View.OnTouchListener` 字段（jadx `f12323o`，真实名 `o`，类型 `r2.AbstractViewOnTouchListenerC0724d`），暴露 `b(Bitmap):Bitmap`（裁剪，含形状掩膜）与 `d():Rect`（选区矩形）。
- **即时裁剪**：点击键时 `listener.b(source)` 取裁剪图；`b` 漂移则回退 `d()` 矩形 + `Bitmap.createBitmap`；再回退 H4 缓存。返回 null 一律提示"请先框选区域"，原生流程不受影响。

### 关闭（dismiss）—— 两个方法，缺一不可

- **dismiss 静态**：`p2.o.C(p2.o)`（void）。是原生 BACK 键最终汇入的清理函数（`p2.o$b#d(KeyEvent)` → `b#a(int)` 队列 `C()`）：移除根 View、注销广播、跑 shot/save finisher、发 `C2.j.a()`（`ACTION_TAKE_SCREENSHOT` + `EXTRA_IS_FINISHED=true` 通知 SystemUI）。**该类共有 5 个 `(p2.o)->void` 静态（A/C/N/a/c），必须按名称 `C` + 形状解析。**
- **deactivate 实例**：`p2.o.c0(boolean)`（void）。**唯一** `(boolean)->void` 实例方法，把控制器"存活"标志 `f12333y`（`T()` 读取）置 false，按形状即可唯一解析。

### ⚠ 状态依赖陷阱（真机踩过：只调 `C()` 会导致"无法再次呼出区域截图"）

`TakeScreenshotService.t()`（finishTotal）里：

```java
if (controller != null && !controller.T()) { f8374m = false; }   // f8374m = static "partial 进行中"
f8373l--;                                                        // f8373l = static runningCount
if (f8373l <= 0) s();                                            // 收尾清理
```

- `f8374m` 是**静态**"区域截图进行中"标志，只在 `!controller.T()` 时才会复位；`T()` 返回 `f12333y`，只有 `c0(false)` 能置 false。
- 原生 BACK 路径 `b.a(int)` **先 `c0(false)`、再（post）`C()`**。若只调 `C()` 跳过 `c0(false)`，`f8374m` 卡 true，下次触发被 `TakeScreenshotService` 拒绝：`Partial Screenshot is running Please waiting`。
- **正确顺序（主线程）**：`c0(false)` → `C()`。二者都用反射调用、分别 try/catch，deactivate 失败不得阻断 dismiss。收尾后 `runningCount` 回 0，进程可连续服务多轮截图。

- **状态**：已真机验证（OCR 键 + 翻译键 + 翻译后自动关闭 + 可重复呼出）。
