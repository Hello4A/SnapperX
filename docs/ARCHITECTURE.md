# 当前架构

```text
SnapperX App 进程
  SettingsActivity ── XposedService Remote Preferences ── snapperx/hook_enabled

com.miui.screenshot 进程
  SnapperXModule
    └─ SnapperXCore
       └─ HyperOsScreenshotAdapter → HyperOs3Strategy / HyperOs4Strategy
          ├─ H3 原生矩形触摸坐标变换与磁吸
          ├─ H10 请求路由：fullscreen → 小米原生 partial dispatcher
          ├─ H7 controller 捕获与 dismiss 清理
          ├─ H6 原生 ActionBar 注入“识别 / 翻译 / 截图”（竖屏右栏 / 横屏底栏）
          ├─ H9 小米原生按钮模糊样式
          ├─ H11 截图键：关闭 partial → 原生全屏请求 / 单次 H10 旁路
          └─ H4 实时裁剪与 CroppedRegionCache 兜底
                ├─ XiaomiTaiyiOcr / XiaomiVisionOcr
                └─ NativeTranslateLauncher → 小米原生翻译卡
```

这是 6 模块、进程内 Thin Hook 架构。SnapperX App 只承载设置页和 libxposed 服务监听，不常驻；截图功能不依赖 App 进程。没有 Bitmap IPC、独立 OCR 进程、自带 ONNX/OpenCV 或自绘截图 UI。

失败路径统一为：恢复被临时改写的宿主参数（如 H10 `Message.what`）→ 记录 Hook 完整性错误 → 达到 3 次后当前截图进程熔断 → 已安装回调 no-op → 小米原始方法继续。

H11 不直接抓屏。HyperOS 3 策略修改控制器实际持有的 `WindowManager.LayoutParams`（`alpha=0`、`windowAnimations=0`），再沿小米原生 `deactivate + dismiss` 清理；窗口 detach 后发送小米原生全屏截图广播。HyperOS 4 策略复用控制器的原生全屏回调。一次性限时旁路只覆盖随后的首条 fullscreen 请求，外部全屏请求仍由 H10 转为区域截图。
