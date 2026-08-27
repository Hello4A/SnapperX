# 区域截图调用图（Partial）· JADX 回填（RE-003）

> 目标：定位 H3（选区确认）与 **H4（裁剪结果 = 主落点）**、H5（保存）。DESIGN §40–§41。
> 名称来自 JADX 1.5.1（`re-artifacts/jadx-out/screenshot/`），`com.miui.screenshot` vc `10602018`。
> ⚠ 混淆名跨 versionCode 会漂移 → 运行时走 DexKit（RE-004），此处仅特征锚点。**未导出任何屏幕像素。**

## 区域分支链路（已填）

```
TakeScreenshotService (收 Messenger 消息; e.handleMessage 未反编译)
  → A(int i5, float[] fArr, d dVar, Messenger)                       [H1 区域分派]
    → TakeScreenshotService.java:239
        this.f8384i = new p2.C0664o(this, i5, fArr, this.f8380e)     [H2 区域会话建立]

p2.C0664o  (区域会话控制器, 1438 LOC)
  ├─ 全屏帧: C0664o.java:860  f12327s = Q2.i.e(context)              // 抓全屏 Bitmap
  │          C0664o.java:885  f12327s = f12327s.copy(ARGB_8888,false) // 深拷贝, 原图 recycle
  ├─ 形状选择: A(C0664o) 读 prop "sys.miui.screentshot.partial.shape"
  │            ellipse→R2.C0721a.g() | rect→R2.C0723c.g() | else→R2.C0722b.h()
  │            → 赋给 f12323o (r2.AbstractViewOnTouchListenerC0724d)
  │
  ├─ 选区交互: f12323o.onTouch(...) → f12323o.d():Rect               [H3 选区确认] (§43 Q2)
  │            f12323o.e(Rect, PartialScreenshotView) 落定
  │
  └─ D(C0664o, L2.a aVar)   ["saveScreenshotInWorkerThread", worker线程]
       Bitmap b5 = f12323o.b(f12327s)                               [H4 裁剪 ★主落点] (§43 Q3)
         └─ (以矩形 R2.C0721a 为例) return this.f12559b.i(bitmap)    // f12559b = s2.C0743b
              └─ s2.C0743b.i(Bitmap) → s2.AbstractC0742a.c(w,h,mask,full,rect)  ★统一裁剪原语
                   s2/AbstractC0742a.java:123
                     Bitmap createBitmap = Bitmap.createBitmap(full, rect.left, rect.top, w, h)
                     // 非矩形: 再叠 PorterDuff DST_IN 掩膜
                     → 返回区域 Bitmap (ARGB_8888)                   (§43 Q4)
       new com.miui.screenshot.L(ctx, b5, Bitmap.CompressFormat.PNG, aVar)  [H5 保存] (§43 Q6)
         new com.miui.screenshot.O(L).execute()   // AsyncTask worker
           → MediaUtils.save2MediaStore(...)  // MediaStore.Images.Media.EXTERNAL_CONTENT_URI
           → 完成: L2.a.b(Uri) → TakeScreenshotService.z(Uri, Messenger)
```

## 已回填字段

- **区域会话入口类/方法**：`TakeScreenshotService.A(int, float[], d, Messenger)` → `new p2.C0664o(...)`（`TakeScreenshotService.java:239`）。
- **选区确认输出类型（§43 Q2/Q8）**：`r2.AbstractViewOnTouchListenerC0724d.d()` 返回 `Rect`；形状产物 `s2.f`（持 `Rect f12697d`）；形状枚举来自 prop `sys.miui.screentshot.partial.shape`（ellipse/rect/free）。
- **裁剪方法签名 + 产物类型 + 生命周期（§43 Q3/Q4/Q5）★**：`p2.C0664o.D(C0664o, L2.a)` 内 `Bitmap b5 = f12323o.b(f12327s)`；底层 `s2.AbstractC0742a.c(int,int,Bitmap,Bitmap,Rect)`。产物 = `android.graphics.Bitmap`（ARGB_8888，堆内）。生命周期：生成后同一 worker 线程立即被 `L`/`O` 消费保存 → **安全读取窗口在消费前**。
- **保存方法签名 + 是否 MediaStore（§43 Q6）**：`MediaUtils.save2MediaStore(...)`，是 MediaStore（`EXTERNAL_CONTENT_URI`）；完成回调 `L2.a.b(Uri)`。
- **长截图/滚动分支是否共用此链（§43 Q7）**：**不共用**。滚动/长截图走 `accessibility.ScreenshotAccessibilityService`+`ScreenshotScrollView`+`ScreenView`+`C0435n`，与本区域链分离。
- **与原生识屏/翻译对接点（§43 Q12）**：见 `native-translation.md`（原生 SDK 仅文本/音频，需自行 OCR）。

## H4 安全读取窗口（结论）

- **何时/何线程**：`C0664o.D()` 内 `b5 = f12323o.b(f12327s)` 返回后、`new L(...).execute()` 之前，处于 `O`/worker 线程（非主线程，非 system_server）。此刻只读 `b5` 不阻塞原生保存路径。
- **零拷贝 handle？**：静态阶段确认产物是**堆内 `Bitmap`（拷贝）**，非 HardwareBuffer。跨进程搬运需自行转 HardwareBuffer/SharedMemory（DESIGN §46）——原生链未提供零拷贝 handle。
- **注入策略**：Hook `C0664o.D()`（或 `AbstractViewOnTouchListenerC0724d.b(Bitmap)` 返回后）只读取 `b5`，try/catch 回落；**绝不阻塞/篡改**原生 `L`/`O` 保存。

## 证据来源

JADX（RE-003，本机 `C:\Android\jadx` v1.5.1）+ 待 DexKit（RE-004，需 on-device debug 构建）。候选卡见 `hook-candidates.md`。
