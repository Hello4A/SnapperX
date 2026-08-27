# 截图调用图（全屏/总入口）· JADX 回填（RE-003）

> 目标：`com.miui.screenshot` 从"请求截图"到"分发"的顶层链，定位 H1/H2（DESIGN §40）。
> 名称来自 JADX 1.5.1（`re-artifacts/jadx-out/screenshot/`），`com.miui.screenshot` vc `10602018`。
> ⚠ 混淆名跨 versionCode 漂移 → 运行时走 DexKit（RE-004），此处仅特征锚点。**未导出任何屏幕像素。**

## 顶层入口（已填）

```
<系统侧 (SystemUI/系统截图路由)>  ──Messenger 消息──▶  com.miui.screenshot.TakeScreenshotService
  └─ TakeScreenshotService.e.handleMessage(Message)      [H1 请求路由 · JADX 未反编译]
        │  "instructions count: 322" → 顶层分派逻辑静态不可见 (需 DexKit/运行时观察)
        ├─▶ A(int i5, float[] fArr, d dVar, Messenger)     [区域分支]  → 见 partial-callgraph.md
        │      TakeScreenshotService.java:239
        │        this.f8384i = new p2.C0664o(this, i5, fArr, this.f8380e)  [H2 区域会话]
        └─▶ B(boolean z5, Messenger)                       [全屏分支]
               new com.miui.screenshot.C0435n(...)          // 全屏会话控制器
  SaveFinishCallback f implements L2.a:  void b(Uri) → z(Uri, Messenger)   // 保存完成回执
```

## 待回填字段（已填）

- **入口类/方法签名**：`com.miui.screenshot.TakeScreenshotService`（Service，收 `Messenger`）；顶层 `TakeScreenshotService.e.handleMessage(Message)`（**JADX 未能反编译**，"instructions count: 322"）。可见分派方法：区域 `A(int, float[], d, Messenger)`（`TakeScreenshotService.java:239`）、全屏 `B(boolean, Messenger)`。
- **触发进程（§43 Q9）**：截图请求经 `Messenger` 从**系统侧**（SystemUI/系统截图路由）投递到 `com.miui.screenshot` 进程；裁剪/保存全程在 `com.miui.screenshot` 进程内（非 system_server/systemui）。
- **Full→Partial 路由点（§43 Q1）**：`handleMessage` → `A()`（区域）vs `B()`（全屏）。区分入参：区域路径带 `float[] fArr`（选区几何）+ `d dVar`；全屏路径仅 `boolean`。**顶层判定条件 JADX 不可见** → DexKit 按 `A/B` 特征（`new C0664o` vs `new C0435n`）或运行时观察确定。
- **是否经 `com.android.systemui`（§43 Q11 · 决定 scope）**：请求虽从系统侧来，但**全部裁剪/保存在 `com.miui.screenshot` 内** → **scope.list 首发只需 `com.miui.screenshot`**，无需放开 `com.android.systemui`。
- **`FLAG_SECURE` 处理点（§43 Q10）**：区域裁剪链（`C0664o`/`s2.*`/`r2.*`/`MediaUtils`）**无** `FLAG_SECURE`/`setSecure`/`isSecure` 引用；全屏帧 `f12327s = Q2.i.e(context)`，FLAG_SECURE 由更上游抓帧层处理。SnapperX **只消费系统合法给到的像素，绝不绕过**（DESIGN §5 硬约束）。

## H1/H2 观察点（先"观察不改"）

- **H1** = `TakeScreenshotService.A(...)`（区域）/ `B(...)`（全屏）分派边界。顶层 `handleMessage` 未反编译 → 路由判定需 DexKit（RE-004）或运行时观察，**不硬编码**。
- **H2** = `p2.C0664o`（区域会话；持全屏 `Bitmap f12327s`、形状控制器 `f12323o`、`M2.a f12325q` 计时）。会话建立点 `TakeScreenshotService.java:239`。区域链细节 → `partial-callgraph.md`；候选卡 → `hook-candidates.md`。

## 证据来源

JADX（RE-003，本机 `C:\Android\jadx` v1.5.1）+ 待 DexKit（RE-004，需 on-device debug 构建）。
