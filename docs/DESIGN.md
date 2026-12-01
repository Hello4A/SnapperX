# SnapperX for HyperOS — 当前设计 v3.0

本文记录当前实现。旧版 v2.0 已移至 [历史归档](archive/DESIGN-v2.md)，其中的 13 模块、Bitmap IPC、内置 OCR 和旧设置控制台不代表当前架构。

## 1. 产品边界

SnapperX 是 `com.miui.screenshot` 原生区域截图的增强层，不是独立截图 App。它通过 LSPosed/libxposed 101 Hook 已形成的截图请求和小米原生区域截图 UI：H10 把普通截图路由到 partial dispatcher，H6 在原生四键后追加“识别 / 翻译 / 截图”，OCR 与翻译继续复用小米系统能力；H11 的“截图”键关闭 partial 后进入小米原生全屏截图流程。

当前支持 HyperOS 3 的 screenshot vc `10602018/30/34/36`，以及试验支持 HyperOS 4 `10603037`；Xiaomi 13 fuxi / `10602018` 是已真机验证基线。未知补丁仅在完整结构指纹唯一匹配时启用；结构不匹配时保持原生。

H6 继续复用同一个小米原生 `RelativeLayout`，不改动关闭业务监听。竖屏在右侧栏创建原生样式“关闭”代理，点击通过 `btn_cancel.performClick()` 进入小米原关闭链；真实 `btn_cancel` 留在顶部层级供控制器绑定监听和私有 Folme 状态，但顶部层不绘制。关闭代理与截图键只镜像 `btn_save` 的同一套显隐变换，避免原关闭键独立 Folme 与操作栏动画竞争。右栏顺序为“关闭 / 截图 / 重画 / 分享 / 编辑 / 保存 / 识别 / 翻译”；无选区时仅关闭和截图可见，新建/移动/缩放选区时八键全隐藏，有效选区静止时八键共同显示，重画清空后回到双键状态。横屏完整保留左上角关闭和底部七键。识别/翻译运行时文字临时清空，由原 `ImageView` 显示白色旋转加载环；无文字结果停止加载环并在原按钮显示“无”两秒，期间禁止重复点击，随后恢复原文字。定位结合 system bars、display cutout 与 system gesture Insets；实际安全高度不足或布局事务失败时恢复原 View、图标和 LayoutParams，并回退横排或原生四键。

选区交互当前只保留矩形：H6 绑定后把 `rg_shape` 设为 `GONE`，再 post 到原生监听器完成安装之后执行 `clearCheck → check(rbtn_rect)`。这会沿小米自己的 checked-change 链更新控制器与持久化 shape，避免仅隐藏 UI 却继续沿用上次椭圆/自由形状；矩形绘制、控制点、裁剪仍全部由小米实现。

同一绑定链只抑制独立的 `lottie_ellipse` 教学层，不触碰真正接收触摸并绘制选框的 `partial_screenshot_selector`。教学 View 以 `alpha=0` 防止原生延迟启动造成闪帧，并在当前截图根 View 的 pre-draw 阶段保持 `GONE`、停止 drawable；根 View detach 时移除监听。这样首次进入、重画和无效手势后都不再播放 `raw/rect` 的循环“方框引导”，窗口淡入、选区和操作栏动画保持原生。

H3 磁吸不修改小米的 `Rect` 或产品对象。adapter 对已核验的矩形监听器 `r2.c#onTouch(View, MotionEvent)` 做参数变换，复制当前事件并只调整本地 `x/y`，随后始终执行原方法；临时事件在调用结束后回收。12dp 进入、18dp 退出的独立阈值防止边缘抖动，状态机覆盖新建、四条边、四个角和整框平移。反射、profile 或事件变换失败时使用原参数继续，避免破坏原生操作。

## 2. 进程与模块

- SnapperX App 进程：仅 MIUIx Compose 设置页和 libxposed service listener，不常驻，不参与截图会话。
- `com.miui.screenshot`：`SnapperXModule → SnapperXCore → HyperOsScreenshotAdapter → HyperOs3Strategy/HyperOs4Strategy`，以及 H3/H4/H6/H7/H9/H10/H11、OCR、翻译 launcher。
- 6 个模块：`app`、`hook-api`、`hook-xiaomi`、`feature-ocr`、`feature-translate`、`compatibility`。

没有 Bitmap IPC、独立 OCR 进程、自带模型/native runtime 或自绘选区。Compose 只存在于 App 设置页，不进入截图宿主进程的 Hook 调用链。

## 3. 主开关

`SnapperXApp` 按 libxposed 官方 service 模式注册 `XposedServiceHelper.OnServiceListener`。设置页只把 `XposedService.getRemotePreferences("snapperx")` 中的 `hook_enabled` 当事实来源：未连接时禁用；旧 App SharedPreferences 同名键仅迁移一次；后台 `commit()` 失败回滚。Hook 侧读取异常默认 ON，值在重启 `com.miui.screenshot` 后生效。这里不新增 Android Service 或通知栏常驻进程。

设置页使用 MIUIx 0.4.5 Compose。主题模式与页面缩放分别写入 App 私有 `snapperx_ui/theme_mode` 和 `snapperx_ui/page_scale`；缩放只替换 Compose density 并保留系统 fontScale。该文件与远程 `snapperx/hook_enabled` 完全隔离。

## 4. 裁剪与所有权

- H7 实时裁剪优先，H4 单槽缓存兜底。
- 缓存持有自己的不可变副本；`snapshot()` 返回动作独占副本。
- 新 H10 请求、新 H7 controller、原生取消/返回和 SnapperX 主动关闭都会清理会话。
- 缓存替换复制失败必须清空旧槽；动作协程在 `finally` 回收自己的快照。
- 复制、替换和清理在同一锁内，避免下一截图与异步 OCR 产生 recycle 竞态。

## 5. Fail-safe 与熔断

Hook 安装、H4/H6/H7/H10 回调、裁剪反射和 dismiss 调用链异常走 `reportHookFailure`。版本不匹配、Hook 点缺失、无选区/文字、服务或翻译卡不可用、用户取消只做普通状态处理。

当前截图进程累计 3 次完整性失败后 latch；已安装回调先检查 gate 并 no-op，小米原始方法继续。H10 改写异常必须先恢复原始 `Message.what`。熔断不持久化，不跨截图进程，不在设置页展示或重置。

## 6. H11 原生全屏回路

- 预检 dispatcher、controller、deactivate 与 dismiss，缺失时保持区域界面并提示不可用。
- 操作栏中的“截图”防重复点击；先结构化定位控制器实际持有的窗口参数，保存可恢复副本并设置 `alpha=0`、`windowAnimations=0`，避免小米 dismiss 前的最后一次 `updateViewLayout` 恢复 300ms 退出动画。
- 严格沿原生 BACK 顺序调用 `c0(false)` 和 `C(controller)`；失败时恢复窗口参数，不触发全屏截图。
- HyperOS 3 在 root detach 后保留 100ms 合成器余量，再发送小米原生 capture broadcast；HyperOS 4 调用控制器原生 fullscreen callback。`OneShotForcePartialBypass` 在 3 秒窗口内只消费首条 fullscreen 请求，失败不重试，防止截图循环。
- 原生预览点击后继续使用小米 `ActivityOptions` 进入编辑器；真机已确认 `ScreenshotAnimation` 随 `quitThumbnail` 移除，而不是靠 SnapperX 延时强制隐藏。
- 找不到控制器持有的窗口参数时仍走原生 dismiss，但使用 700ms 保守等待。当前 Xiaomi 13 真机快速路径无区域 UI 残影，且连续触发通过。

## 7. 隐私与安全

不 Hook 原始按键，不扩大 LSPosed scope，不替换系统 APK，不绕 `FLAG_SECURE`。SnapperX 日志只记录 Bitmap 尺寸/config、OCR 长度和状态，绝不记录像素或正文。

## 8. 已否决路线

早期 13 模块、HardwareBuffer/SharedMemory 搬图、PP-OCR/ONNX/OpenCV、独立 `:ocr`、第三方翻译 Provider、Pin/标注/导出，以及包含引擎选择和熔断控制台的重型 Compose 方案均移出当前 MVP。2026-08-28 经用户明确批准，App 设置页以轻量 MIUIx Compose 重新实现，但没有恢复任何被否决的底层功能或控制项。
