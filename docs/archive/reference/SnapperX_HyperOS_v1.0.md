# SnapperX for HyperOS：基于小米原生区域截图的系统级截图增强模块开发文档

> 文档版本：v1.0  
> 研究基线：2026-08-26  
> 目标形态：Android / HyperOS 系统级截图增强，交互理念对标 iOS 越狱插件 Snapper 3  
> 首发平台：Xiaomi HyperOS 3（Android 15/16 优先）+ Root + LSPosed/libxposed  
> 核心原则：**不重造截图底层，不重造小米已有的区域选择器；Hook 原生区域截图工作流，在其上增加 Pin、OCR、翻译、标注等能力。**

---

## 0. 文档摘要

本项目不应被设计成一个普通的“截图 App”，也不应从 `MediaProjection + 无障碍 + 自绘选区` 开始重新造轮子。

更合理的方案是：

1. **保留 Xiaomi `com.miui.screenshot` 原生截图组件；**
2. **将普通系统截图入口重定向到小米原生“区域截图”工作流；**
3. **复用小米已经完成的屏幕冻结、区域框选、形状选择、坐标变换、裁剪和保存基础设施；**
4. **在“选区完成 → 保存”之间插入 SnapperX Action Pipeline；**
5. 将复杂功能放入模块自身进程，而不是塞进 `system_server`、`SystemUI` 或 `com.miui.screenshot`：
   - Pin 贴图
   - PP-OCRv6 small OCR
   - 翻译
   - 标注
   - 历史/缓存
   - 设置
6. Hook 层只做：
   - 路由
   - 状态观察
   - 结果截获
   - UI 注入/事件桥接
   - IPC
   - Fail-safe

最终体验目标：

```text
电源键 + 音量减
        ↓
小米原本的“普通截图”请求
        ↓
SnapperX Hook Router
        ↓
重定向为“小米原生区域截图”
        ↓
小米原生冻结画面 + 原生选区 UI
        ↓
用户完成选区
        ↓
SnapperX Action Bar
        ↓
┌──────┬──────┬──────┬──────┬──────┬──────┐
│ Pin  │ OCR  │ 翻译 │ 标注 │ 保存 │ 分享 │
└──────┴──────┴──────┴──────┴──────┴──────┘
```

项目定位可以概括为：

> **Xiaomi Partial Screenshot + Snapper Engine，而不是另一个 Screenshot App。**

---

# 1. 产品目标

## 1.1 第一目标

实现一个真正“系统级”的 Android 截图增强：

- 不需要每次弹 MediaProjection 授权；
- 不使用悬浮球作为主入口；
- 不使用无障碍模拟“三指长按”；
- 不 Hook 物理按键的底层 KeyEvent 作为第一选择；
- 直接复用 Xiaomi Screenshot 的特权截图能力和区域截图 UI；
- 原来的系统截图快捷键即为 SnapperX 的入口。

---

## 1.2 核心使用逻辑

建议默认：

```text
电源 + 音量减
→ SnapperX 区域截图

三指下滑
→ 普通全屏截图

三指长按
→ SnapperX / 小米区域截图

控制中心“截屏”
→ 用户可配置：普通 / SnapperX
```

所有入口最终通过“截图请求路由层”处理，而不是分别 Hook 每一种物理手势。

用户可配置：

| 系统触发入口 | 默认行为 | 可选行为 |
|---|---|---|
| 电源 + 音量减 | SnapperX | 原生全屏 / SnapperX / 直接全屏 Pin |
| 三指下滑 | 原生全屏 | 原生全屏 / SnapperX |
| 三指长按 | SnapperX | 原生区域 / SnapperX |
| 控制中心截屏 | 原生全屏 | 原生全屏 / SnapperX |
| 其它 ROM 内部入口 | 保持原样 | 以后适配 |

---

# 2. 为什么必须复用小米原生区域截图

Xiaomi 官方目前明确提供两条截图路径：

- 普通截图：
  - 电源键 + 音量减；
  - 三指下滑；
  - 控制中心截图；
- 区域截图：
  - 三指长按；
  - 支持调整覆盖范围；
  - 支持形状选择；
  - 部分设备还支持其它区域截图手势。

官方资料：

- https://www.mi.com/global/support/article/KA-33132/
- https://www.mi.com/sg/support/article/KA-33147/
- https://www.mi.com/global/support/article/KA-33146/

这意味着 Xiaomi 已经替我们解决了很多最难且最容易产生 ROM 兼容问题的部分：

```text
截图权限
屏幕冻结
显示尺寸
显示旋转
状态栏 / 导航栏
高分辨率设备
区域拖拽
触摸手势
多种选区形状
选区坐标
裁剪
保存
系统动画
部分折叠屏适配
```

如果重新实现这些功能，会人为扩大项目的 Bug 面。

因此开发原则：

> **能让 Xiaomi 做的事情就让 Xiaomi 做。SnapperX 只接管 Xiaomi 没有提供的工作流。**

---

# 3. AOSP 截图架构对本项目的启示

AOSP 的 SystemUI 截图链路本身就把“截图请求”和“实际处理”分开。

历史和现行实现中都能看到：

```text
TAKE_SCREENSHOT_FULLSCREEN
TAKE_SCREENSHOT_SELECTED_REGION
TAKE_SCREENSHOT_PROVIDED_IMAGE
```

AOSP `TakeScreenshotService` 曾明确将：

```text
TAKE_SCREENSHOT_FULLSCREEN
→ takeScreenshotFullscreen()

TAKE_SCREENSHOT_SELECTED_REGION
→ takeScreenshotPartial()
```

分发到不同路径。

参考：

- https://android.googlesource.com/platform/frameworks/base/+/a1ca66fe75837d5f7c39aa57d3dc99705576221f/packages/SystemUI/src/com/android/systemui/screenshot/TakeScreenshotService.java
- https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android11-release/packages/SystemUI/src/com/android/systemui/screenshot/TakeScreenshotService.java

现代 AOSP `ImageCaptureImpl` 本身也支持按 `Rect` crop：

```text
captureDisplay(displayId, crop)
```

并在底层构造 `SurfaceControl`/`ScreenCapture` 请求。

参考：

- https://android.googlesource.com/platform/frameworks/base/+/a8af3fe996c3/packages/SystemUI/src/com/android/systemui/screenshot/ImageCaptureImpl.kt

这并不能证明 HyperOS 内部仍然使用完全相同的类和字段，但证明：

> “普通截图”和“区域截图”在系统级架构上本来就适合通过请求类型/控制器路由进行切换。

因此 SnapperX 的第一优先级不是 Hook `KEYCODE_POWER`，而是寻找 Xiaomi 的：

```text
Screenshot Request
        ↓
Dispatcher / Router
        ↓
Full Screenshot
Partial Screenshot
```

然后在这一层改路由。

---

# 4. 目标架构

## 4.1 总体结构

```text
┌─────────────────────────────────────────────┐
│               Android / HyperOS             │
│                                             │
│  Power+Vol- / 3-finger / Control Center     │
│                      │                      │
│                      ▼                      │
│             Screenshot Request              │
│                      │                      │
│              SnapperX Hook Router           │
│                      │                      │
│                      ▼                      │
│           Xiaomi Partial Screenshot         │
│                      │                      │
│        Frozen Screen + Selection UI         │
│                      │                      │
│               Selection Result              │
│                      │                      │
└──────────────────────┼──────────────────────┘
                       │
              SnapperX Hook Bridge
                       │
           ┌───────────┴───────────┐
           │ metadata / frame IPC  │
           ▼                       ▼
┌─────────────────────────────────────────────┐
│              SnapperX App Process           │
│                                             │
│  Session Manager                            │
│        │                                    │
│        ├── Pin Engine                       │
│        ├── OCR Engine (PP-OCRv6 small)      │
│        ├── Translation Engine               │
│        ├── Annotation Engine                │
│        ├── Export / Share                   │
│        └── History / Cache                  │
└─────────────────────────────────────────────┘
```

---

## 4.2 “Thin Hook, Thick App”

Hook 进程中禁止直接运行：

- PaddleOCR；
- ONNX Runtime 推理；
- OpenCV 大规模处理；
- DeepL / OpenAI / Gemini 网络请求；
- 图片编辑器；
- 数据库；
- 下载器；
- 模型管理；
- 大型 Compose UI。

Hook 进程只做：

```text
Hook
Routing
Method/Field Resolution
Small state machine
Selection result observation
Action callbacks
IPC
Fail-safe
```

理由：

`com.miui.screenshot` 一旦因为我们自身业务逻辑崩溃，系统截图会直接失效。

如果将复杂逻辑错误地塞到：

```text
system_server
```

风险更高。

---

# 5. 进程设计

建议使用以下进程模型：

```text
进程 1：目标系统进程
- system_server（只在确实需要时）
- com.android.systemui（只在确实需要时）
- com.miui.screenshot（核心 Hook 目标）

进程 2：SnapperX 主应用进程
- 设置 UI
- 会话管理
- 保存/分享
- 权限管理
- 模型状态

进程 3：SnapperX OCR Worker（推荐）
android:process=":ocr"
- ONNX Runtime
- PP-OCRv6 small
- OpenCV
- OCR preprocessing/postprocessing

进程 4：可选的 Pin 前台服务
可与主进程合并，MVP 阶段不需要单独进程
```

推荐把 OCR 单独进程化，理由：

1. ONNX Runtime + OpenCV + 模型会占用较多内存；
2. OCR native crash 不应该拖死主 UI；
3. 可以在 OCR 闲置后杀掉 `:ocr` 进程释放模型内存；
4. 后续可做模型热加载和按需回收。

---

# 6. IPC 设计

## 6.1 不要用 Intent extras 直接传 Bitmap

Android Binder transaction buffer 当前仍然只有约 1 MB，并且是进程级共享。

官方说明：

- https://developer.android.com/guide/components/activities/parcelables-and-bundles
- https://developer.android.com/reference/android/os/TransactionTooLargeException

所以禁止：

```kotlin
intent.putExtra("bitmap", hugeBitmap)
```

也不建议 AIDL 直接塞普通 `ByteArray` 图像。

---

## 6.2 图像传输优先级

### 第一优先：HardwareBuffer

`HardwareBuffer`：

- API 26+
- `Parcelable`
- 支持进程间共享
- Android NDK 文档明确说明跨进程共享可保持底层 buffer 的 shared view
- 可通过 `Bitmap.wrapHardwareBuffer()` 包装

官方资料：

- https://developer.android.com/reference/android/hardware/HardwareBuffer
- https://developer.android.com/ndk/reference/group/a-hardware-buffer
- https://developer.android.com/reference/android/graphics/Bitmap

推荐数据对象：

```kotlin
data class CaptureFrameDescriptor(
    val sessionId: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val displayId: Int,
    val colorSpaceName: String?,
    val selection: SelectionDescriptor?,
    val hardwareBuffer: HardwareBuffer?
)
```

注意：

- 传递 `HardwareBuffer` 后必须定义清晰 ownership；
- 需要谁负责 `close()` 必须写进协议；
- wrapped Bitmap 使用期间不要修改 backing buffer。

---

### 第二优先：SharedMemory

如果 Xiaomi 内部只能拿到软件 Bitmap：

```text
Bitmap
 ↓
RGBA copy
 ↓
SharedMemory
 ↓
AIDL
 ↓
consumer mmap
```

官方：

- https://developer.android.com/reference/android/os/SharedMemory

---

### 第三优先：临时文件

仅作为兼容兜底：

```text
cache/sessions/<sessionId>.png
```

再通过 `ParcelFileDescriptor` / FileProvider 使用。

不要作为默认路径，因为会增加：

- 编码延迟；
- IO；
- 闪存写入；
- 临时文件清理复杂度。

---

## 6.3 AIDL 建议

```text
ISnapperBridge.aidl

beginSession(...)
updateSelection(...)
submitFrame(...)
performAction(...)
cancelSession(...)
getCapabilities(...)
```

协议必须版本化：

```kotlin
const val IPC_PROTOCOL_VERSION = 1
```

每次连接先完成 capability handshake。

---

# 7. Hook 技术路线

## 7.1 使用 modern libxposed API

当前 libxposed 官方 API：

- https://github.com/libxposed/api
- https://github.com/libxposed/example
- https://github.com/libxposed/service

当前 README 给出的集成方式包括：

```kotlin
compileOnly("io.github.libxposed:api:102.0.0")
implementation("io.github.libxposed:service:102.0.0")
```

modern API 使用：

```text
META-INF/xposed/java_init.list
META-INF/xposed/scope.list
META-INF/xposed/module.prop
```

而不是旧时代 `assets/xposed_init`。

官方 Wiki/资料：

- https://github.com/LSPosed/LSPosed/wiki/Develop-Xposed-Modules-Using-Modern-Xposed-API
- https://github.com/libxposed/api

第一版建议：

> modern libxposed 为主，不要同时混用 legacy Xposed API。

---

## 7.2 推荐作用域

首发版本：

```text
com.miui.screenshot
```

如果 Phase 0 证明确实需要，再加入：

```text
system
com.android.systemui
```

不要一上来就把三者全部 Hook。

HyperCeiler 当前明确把：

```text
Screenshot → com.miui.screenshot
```

作为独立作用域。

参考：

- https://github.com/ReChronoRain/HyperCeiler

---

# 8. 可参考 Hook 项目

## 8.1 HyperCeiler

仓库：

https://github.com/ReChronoRain/HyperCeiler

用途：

- HyperOS 15/16 Hook 结构；
- `com.miui.screenshot` 作用域；
- DexKit 封装；
- ROM/版本兼容思路；
- hook rule 分层；
- 异常处理；
- Context 获取；
- 线程管理；
- Xiaomi 私有类适配。

其 release 记录中已经存在：

- 截屏相关功能修改；
- “移除最小裁切图片限制”；
- “解锁截图自动写入剪切板”。

这说明：

> 对 `com.miui.screenshot` 内部裁切、保存和行为层进行 Xposed 修改是现实路径，不是理论猜想。

### 许可证注意

HyperCeiler 为 AGPL 系许可证项目。

**建议参考设计与定位方法，不直接复制大段实现到一个闭源项目。**

如果直接复用其代码，需要严格评估 AGPL 义务。

---

## 8.2 Enable Screenshot / DisableFlagSecure

仓库：

https://github.com/LSPosed/DisableFlagSecure

用途：

- modern libxposed 真实工程；
- Android 12-16；
- Xiaomi HyperOS；
- `system_server`；
- `com.android.systemui`；
- `com.miui.screenshot`；
- SurfaceControl / ScreenCapture / WindowManager Hook；
- deoptimize；
- 跨 ROM 分支处理；
- fail-safe try/catch。

源码里明确包含：

```text
MIUI_SCREENSHOT = "com.miui.screenshot"
```

并同时处理：

```text
SystemUI
HyperOS
OPlus
OneUI
```

这是 Hook 系统截图相关私有实现的重要参考项目。

许可证：GPL-3.0。

同样建议：

> 借鉴 Hook 策略与进程边界；复制代码前先处理许可证问题。

---

## 8.3 DexKit

仓库：

https://github.com/LuckyPray/DexKit

DexKit 2.x 适合：

- 混淆类搜索；
- 混淆方法搜索；
- 字段搜索；
- 字符串交叉定位；
- 方法调用关系定位；
- 批量查询。

许可证：

- 大部分代码 Apache-2.0；
- `Core/` 为 LGPL-3.0。

### 为什么 SnapperX 必须用 DexKit

不要写死：

```text
com.miui.screenshot.foo.Bar
methodName = "abc"
```

因为 HyperOS 更新后极容易失效。

正确方法：

```text
已知 ROM
→ 直接匹配 Adapter

未知 ROM
→ DexKit structural resolver

解析成功
→ 缓存

解析失败
→ 禁用该 Hook + 原生截图降级
```

---

# 9. Hook Point Resolver 设计

建议抽象：

```kotlin
interface ScreenshotHookAdapter {
    fun canHandle(env: RomEnvironment): Boolean
    fun resolve(classLoader: ClassLoader): HookPoints
    fun install(points: HookPoints)
}
```

实现：

```text
HyperOS3Android16Adapter
HyperOS3Android15Adapter
HyperOS2LegacyAdapter
AospFallbackAdapter（后期）
```

`HookPoints`：

```kotlin
data class HookPoints(
    val screenshotDispatcher: Executable?,
    val fullScreenshotEntry: Executable?,
    val partialScreenshotEntry: Executable?,
    val partialController: Class<*>?,
    val selectionChanged: Executable?,
    val selectionConfirmed: Executable?,
    val cropResult: Executable?,
    val saveMethod: Executable?,
    val toolbarBuilder: Executable?
)
```

---

# 10. Hook 点优先级

## 10.1 Hook 1：截图请求路由

目标：

```text
FULL_SCREEN
→ PARTIAL_SCREENSHOT
```

优先级：

### A. 修改 Screenshot Request mode

★★★★★

如果 Xiaomi 存在统一 Request：

```text
request.type
request.mode
captureType
```

就在 dispatch 前修改。

---

### B. Dispatcher 层改分支

★★★★☆

例如：

```text
if full:
    调 partial controller
```

---

### C. 拦截 full entry 后主动调用 partial entry

★★★☆☆

---

### D. 启动 Xiaomi Partial Screenshot Activity/Service

★★☆☆☆

只有在内部 Controller 无法调用时使用。

---

### E. 模拟三指手势

☆☆☆☆☆

禁止作为正式方案。

---

# 11. 不要 Hook 物理按键本身

不推荐：

```text
PhoneWindowManager
KEYCODE_POWER
KEYCODE_VOLUME_DOWN
```

原因：

- 电源菜单；
- 音量控制；
- SOS；
- OEM 按键策略；
- 折叠屏；
- 锁屏；
- 组合键冲突；
- Xiaomi 后续版本变化。

应该在系统已经判定：

```text
“这是 Screenshot Request”
```

之后再接管。

---

# 12. Hook 2：区域截图会话建立

需要观察：

```text
Partial screenshot UI created
Screen frame ready
Selection mode ready
```

建立：

```text
SnapperSession
```

状态机：

```text
IDLE
 ↓
ROUTED_TO_PARTIAL
 ↓
PARTIAL_UI_READY
 ↓
SELECTING
 ↓
SELECTION_READY
 ↓
ACTION_PENDING
 ↓
PROCESSING
 ↓
FINISHED / CANCELLED
```

每次截图只有一个 `sessionId`。

---

# 13. Hook 3：选区变化

如果能稳定找到：

```text
Rect
Path
selection shape
```

则监听：

```text
onSelectionChanged()
```

用途：

- ActionBar 跟随选区；
- 实时显示尺寸；
- 后续 OCR 预热；
- Pin 预览；
- 智能边缘吸附扩展。

但是：

> 这一 Hook 不是 MVP 必需。

MVP 只需要最终确认后的 Rect / Bitmap。

---

# 14. Hook 4：选区确认

这是关键 Hook 点之一。

目标逻辑：

```text
用户选择完成
      ↓
Xiaomi Crop
      ↓
★ SnapperX 拦截
      ↓
Action Pipeline
```

最好不要在“用户画完 Rect”就立刻自己 crop。

优先继续使用 Xiaomi 原生 crop。

---

# 15. Hook 5：Crop Result

理想 Hook 点：

```text
Xiaomi 原图
   ↓
Selection
   ↓
Xiaomi Crop
   ↓
Bitmap / HardwareBuffer
   ↓
★ SnapperX
   ↓
Xiaomi Save
```

这是全项目最值得寻找的位置。

如果成功拿到裁剪后的原始图：

- OCR 不需要再 crop；
- Pin 不需要再 crop；
- 分享不需要再 crop；
- 标注不需要再 crop；
- 不会产生 Xiaomi 坐标系和我们坐标系不一致的问题。

---

# 16. Hook 6：保存流程

必须识别：

```text
自动保存？
确认后保存？
保存按钮？
临时文件？
MediaStore？
```

SnapperX 的理念应该是：

> 截图后不一定保存。

例如：

```text
区域截图
→ OCR
→ 复制
→ 退出
```

不应该污染相册。

因此需要实现：

```text
savePolicy
```

选项：

```text
ALWAYS_SAVE
SAVE_ON_ACTION
MANUAL_ONLY
PRESERVE_XIAOMI_DEFAULT
```

默认建议：

```text
MANUAL_ONLY
```

但首个 PoC 阶段先保留 Xiaomi 默认行为，避免同时改太多链路。

---

# 17. UI 总体策略

## 17.1 原生区域选择 UI：优先 100% 延用 Xiaomi

以下 UI 不重写：

- Screen freeze；
- 选区层；
- 形状切换；
- selection handles；
- crop gesture；
- cancel；
- 原生区域视觉。

这是本项目最大的架构优势。

---

## 17.2 ActionBar 有两种实现

### 路线 A：Overlay ActionBar

第一版推荐。

```text
Xiaomi Partial Screenshot UI
        +
SnapperX Toolbar Overlay
```

优点：

- 不依赖 Xiaomi toolbar hierarchy；
- 不需要 hook View ID；
- 更抗版本变化；
- SnapperX UI 完全可控。

缺点：

- 视觉融合需要打磨。

---

### 路线 B：Inject into Xiaomi Toolbar

成熟后再做。

优点：

- 最像系统原生；
- 动画与布局融合最好。

缺点：

- 每次 HyperOS UI 重构都可能失效；
- 需要资源和 View hierarchy 定位；
- 更容易产生 UI hook crash。

---

# 18. SnapperX ActionBar

首版保持简单：

```text
[📌] [OCR] [翻译] [标注] [保存] [分享]
```

不要第一版加入：

- AI 搜图；
- QR；
- 取色；
- 上传图床；
- GIF；
- 滚动截图；
- 端侧 LLM；
- 云同步；
- 自动化。

这些以后做成 Action Plugin。

---

# 19. UI 技术栈

## 19.1 设置 App

建议：

```text
Kotlin
Jetpack Compose
```

如果希望视觉与 HyperOS 接近，可以参考：

### Miuix Compose

https://github.com/compose-miuix-ui/miuix

特点：

- Compose Multiplatform；
- Miuix 风格；
- preference；
- icons；
- blur；
- navigation；
- Apache-2.0；
- 当前仍在维护。

注意：

项目 README 明确标注 API 仍具有实验性质。

因此：

> 可以用于 Settings UI，但不要把 Hook 关键 UI 绑定到它。

---

## 19.2 ActionBar / Pin

推荐：

```text
原生 View + WindowManager
```

而不是强制 Compose。

原因：

- 需要极低延迟；
- WindowManager Overlay 更直接；
- 手势控制更容易；
- 更容易处理 touch passthrough；
- 不需要在系统截图上下文里维护 Compose Runtime。

---

# 20. Pin Engine

Pin 是 SnapperX 的核心功能。

如果没有 Pin，这个项目只是一款区域截图增强器。

---

## 20.1 基本行为

```text
选区
 ↓
Pin
 ↓
关闭区域截图 UI
 ↓
截图作为悬浮贴图显示
```

支持：

- 拖动；
- 双指缩放；
- 透明度；
- 锁定；
- 点击穿透；
- OCR；
- 翻译；
- 标注；
- 保存；
- 分享；
- 关闭。

---

## 20.2 Android 实现

第一版：

```text
TYPE_APPLICATION_OVERLAY
```

配合：

```text
WindowManager
ForegroundService
```

用户首次使用 Pin 时请求：

```text
SYSTEM_ALERT_WINDOW
```

参考 Android 浮层实现：

### Floating Ghost Image

https://github.com/rvoidex7/floating-ghost-image

可参考：

- image overlay；
- opacity；
- lock；
- passthrough；
- drag；
- zoom；
- rotate；
- foreground service。

许可证：MIT。

---

### screen-trans

https://github.com/Yellow4Submarine7/screen-trans

可参考：

- Compose overlay；
- `SYSTEM_ALERT_WINDOW`；
- 前台服务；
- foldable / orientation metrics；
- overlay lifecycle；
- selection box；
- translation overlay。

---

## 20.3 点击穿透

Pin Lock 模式：

```text
FLAG_NOT_TOUCHABLE
```

或者动态修改 window flags。

必须明确状态：

```text
EDIT
LOCKED
INTERACTIVE
```

避免“贴图挡住底层 App 无法点击”。

---

# 21. OCR：PP-OCRv6 small

用户指定：

https://github.com/PaddlePaddle/PaddleOCR

第一版明确采用：

```text
PP-OCRv6_small
```

而不是 ML Kit。

---

## 21.1 官方 Android 路线已经存在

PaddleOCR 官方已经提供：

```text
deploy/ppocr-android
```

当前 Android Demo：

- 基于 ONNX Runtime；
- SDK / Demo 分离；
- 支持 AAR；
- 文本检测 + 识别；
- PP-OCRv6；
- 支持 PP-OCRv6_small；
- minSdk 26；
- ONNX Runtime；
- OpenCV；
- Jetpack Compose demo。

官方文档：

https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/inference_deployment/cross_platform/android_deployment.md

官方推荐工程结构本身就非常适合 SnapperX：

```text
ppocr-sdk/
    PaddleOCR.kt
    PaddleOCRConfig.kt
    models/
        det/
        rec/
```

因此：

> SnapperX 不应该重新实现 PP-OCRv6 preprocessing/postprocessing，第一版应直接以官方 `ppocr-sdk` 为基线抽成独立 Android library。

---

## 21.2 为什么不用旧 Paddle-Lite Demo 作为首选

Paddle-Lite：

https://github.com/PaddlePaddle/Paddle-Lite

和旧 OCR Android Demo：

https://github.com/PaddlePaddle/Paddle-Lite-Demo

仍然有参考意义，尤其是：

- ARM 推理；
- FP16；
- thread tuning；
- 移动端性能优化。

但是对于 **PP-OCRv6 small + 2026 Android 项目**：

> 优先官方新 `ppocr-android + ONNX Runtime`，Paddle-Lite 仅作为性能优化备选研究路径。

---

# 22. OCR Engine 抽象

不要让项目绑死 PP-OCR 的具体实现。

```kotlin
interface OcrEngine {
    suspend fun recognize(
        source: OcrInput,
        options: OcrOptions
    ): OcrResult
}
```

实现：

```text
PpOcrV6SmallEngine
```

后续可扩展：

```text
PpOcrV6TinyEngine
PpOcrV6MediumEngine
MLKitFallbackEngine
CloudOcrEngine
```

虽然第一版 UI 可以只暴露 PP-OCRv6 small。

---

# 23. OCR 输入

不要 OCR 全屏。

优先：

```text
Xiaomi Crop Result
      ↓
PP-OCRv6 small
```

如果只能拿到全屏 + Rect：

```text
Frame
 ↓
Selection Rect
 ↓
Crop ROI
 ↓
OCR
```

---

# 24. OCR 结果模型

禁止只返回：

```text
String
```

必须保存 geometry：

```kotlin
data class OcrBlock(
    val text: String,
    val confidence: Float,
    val polygon: List<PointF>,
    val lineIndex: Int,
    val blockIndex: Int
)
```

`OcrResult`：

```kotlin
data class OcrResult(
    val fullText: String,
    val blocks: List<OcrBlock>,
    val elapsedMs: Long
)
```

这样以后才能做：

- Live Text 风格；
- 点击文字；
- 区域翻译；
- OCR overlay；
- 保持原布局翻译。

---

# 25. OCR 进程

推荐：

```xml
<service
    android:name=".ocr.OcrWorkerService"
    android:process=":ocr"
    android:exported="false" />
```

主进程：

```text
选区 Bitmap
 ↓
OCR IPC
 ↓
:ocr
 ↓
PP-OCRv6 small
 ↓
geometry + text
 ↓
主进程
```

注意：

OCR 输出只有文本和坐标，体积很小，可以普通 Parcelable/AIDL。

---

# 26. OCR 模型加载策略

三种模式：

### 方案 A：模型直接打包 APK

优点：

- 第一次就可用；
- 离线；
- 无模型下载器。

缺点：

- APK 大。

---

### 方案 B：首次下载

推荐长期方案。

```text
App
 ↓
Model Manager
 ↓
Download
 ↓
checksum
 ↓
filesDir/models/ppocrv6-small
```

需要：

- SHA-256；
- 断点续传；
- 模型版本；
- 原子替换；
- 下载失败回滚。

---

### 方案 C：拆分 model APK / asset pack

以后考虑。

---

# 27. OCR 性能原则

参考 Paddle-Lite 老 Demo 的移动端经验：

- thread 数量与大核数量相关；
- FP16 可显著改善部分 ARMv8.2+ 设备表现；
- 不应盲目用所有 CPU 核。

第一版 ONNX Runtime：

```text
threads = Auto
```

设计：

```text
low-end → 2
mid → 4
high-end → 4~6
```

不要默认 8/10/12 线程。

后续 benchmark 决定。

---

# 28. 可参考 OCR/翻译 Android 项目

## 屏译 / overlay-translator

https://github.com/ciddwd/overlay-translator

该项目目前已经实际支持：

- PaddleOCR v5/v6；
- v6 tiny / small / medium；
- 端侧 OCR；
- 多线程动态选择；
- OCR 方向处理；
- Overlay；
- 翻译；
- Shizuku；
- ONNX Runtime。

非常适合参考：

```text
OCR model manager
OCR runtime abstraction
线程选择
方向识别
translation overlay
模型下载
```

许可证：Apache-2.0。

这是本项目 OCR/翻译子系统最值得深入研究的开源参考之一。

---

# 29. 翻译架构

翻译不应该绑死某一服务。

```kotlin
interface TranslationProvider {
    suspend fun translate(
        request: TranslationRequest
    ): TranslationResult
}
```

建议 Provider：

```text
OfflineTranslationProvider（以后）
DeepLProvider
GoogleProvider
MicrosoftProvider
OpenAICompatibleProvider
GeminiProvider
CustomHttpProvider
```

MVP：

```text
OpenAI-compatible
+
DeepL
```

即可。

---

# 30. 翻译数据流

默认：

```text
截图
 ↓
PP-OCRv6 small 本地 OCR
 ↓
纯文本
 ↓
翻译 API
```

而不是：

```text
截图
 ↓
把图片上传给 Vision API
```

默认只上传 OCR 文本。

优点：

- 隐私；
- 速度；
- API 成本；
- 流量。

用户手动开启：

```text
Vision Translation
```

再允许上传图片。

---

# 31. 翻译模式

## 31.1 Translation Card

```text
原文
译文

复制 | 替换 | Pin | 分享
```

MVP 优先。

---

## 31.2 Overlay Translation

利用 OCR polygon：

```text
Screenshot
 ↓
OCR Blocks
 ↓
Translate blocks
 ↓
render translated blocks back
```

适合：

- 漫画；
- 游戏；
- GitHub 文档；
- 外语 App。

---

# 32. 标注模块

MVP 功能：

```text
画笔
直线
箭头
矩形
圆
文字
马赛克
撤销
重做
```

---

## 32.1 可参考 PhotoEditor

https://github.com/burhanrashid52/PhotoEditor

当前 3.x：

- Kotlin；
- Paint；
- Text；
- basic shapes；
- pinch scale / rotate；
- undo/redo；
- save；
- MIT。

可以：

> 先复用其部分编辑思路/组件快速做 MVP。

但 SnapperX 长期建议做自己的 annotation model，而不是完全绑死 `PhotoEditorView`。

---

# 33. Annotation Model

正确架构：

```text
Original Bitmap
      +
Annotation Scene
```

而不是：

```text
每画一笔都修改 Bitmap
```

模型：

```kotlin
sealed interface AnnotationElement

data class PenStroke(...)
data class Arrow(...)
data class RectShape(...)
data class Ellipse(...)
data class TextElement(...)
data class MosaicRegion(...)
```

最终导出时：

```text
flatten()
```

这样才能：

- undo；
- redo；
- 重新选中；
- 移动；
- 改颜色；
- 改粗细；
- 删除。

---

# 34. 原生 Xiaomi UI 与 SnapperX UI 的边界

建议：

```text
Xiaomi:
- Frozen screen
- Selection
- Shape
- Crop
- Basic cancel/save

SnapperX:
- ActionBar
- Pin
- OCR result
- Translation
- Annotation
- Settings
- History
```

不要一开始修改 Xiaomi：

- 字体；
- toolbar icon；
- selection handle；
- mask；
- 动画。

这些属于高维护成本的美化。

---

# 35. Save / Share

保存统一走：

```text
MediaStore
Pictures/Screenshots
```

尽量沿用 Android scoped storage。

所有动作统一基于：

```text
CaptureSession
```

而不是先保存图片再重新读取。

```text
CaptureSession
 ├── originalFrame
 ├── selection
 ├── croppedFrame
 ├── annotations
 ├── ocrResult
 └── translationResult
```

---

# 36. 长截图

第一版不要重新实现。

Xiaomi 已有：

```text
普通截图
→ Scroll
→ 长截图
```

SnapperX MVP：

```text
长截图
→ 保持原生
```

第二阶段再研究：

```text
Xiaomi long screenshot output
        ↓
SnapperX CaptureSession
```

AOSP 参考：

- `ScrollCaptureController`
- `ScrollCaptureSession`

后期目标：

```text
长截图
→ Pin
→ OCR
→ 翻译
→ 标注
```

---

# 37. FLAG_SECURE

SnapperX 默认：

> 尊重系统/应用现有 secure capture policy。

不要把：

```text
绕过 FLAG_SECURE
```

和 SnapperX 绑定。

理由：

- 产品边界清晰；
- 稳定；
- DRM；
- 安全；
- 兼容性。

如果用户另外使用 Enable Screenshot：

> SnapperX 只消费最终获得的图像。

---

# 38. Fail-safe

系统级模块必须满足：

```text
SnapperX 失败
≠
系统截图失败
```

任何 Hook：

```kotlin
try {
    snapperPath()
} catch (t: Throwable) {
    log(t)
    return originalPath()
}
```

modern Xposed release hook 推荐 protective exception 模式。

参考 modern libxposed 示例/社区模板：

https://github.com/Jordan231111/lsposed-universal-template

---

# 39. 自动熔断

建议：

```text
同一 boot session
Snapper hook 连续 crash 3 次
        ↓
自动禁用 interception
        ↓
恢复 Xiaomi 原生截图
```

写入：

```text
device protected storage
```

避免用户卡在“截图必崩”状态。

---

# 40. 兼容数据库

保存：

```text
Build.FINGERPRINT
SDK_INT
HyperOS version
MIUIScreenshot versionCode
SystemUI versionCode
resolved hook signature
resolver version
```

例如：

```json
{
  "fingerprint": "...",
  "miuiScreenshotVersion": 123456,
  "adapter": "hyperos3_a16",
  "resolverVersion": 4
}
```

系统更新后 fingerprint/version 变化：

```text
invalidate hook cache
→ 重新 resolve
```

---

# 41. DexKit 查询缓存

禁止每次截图跑 DexKit。

正确：

```text
Package Load
 ↓
读取 cache
 ↓
verify
 ↓
无效则 DexKit
 ↓
缓存 descriptor
 ↓
本次进程复用
```

---

# 42. Phase 0：Reverse Engineering

这是 Codex 真正开始开发前必须完成的阶段。

需要从目标设备提取：

```text
MIUIScreenshot.apk
可能的 split APK
versionCode / versionName
Build fingerprint
Android version
HyperOS version
```

必要时：

```text
framework.jar / framework-res
SystemUI.apk
```

---

# 43. Phase 0 需要回答的问题

必须定位：

1. 普通截图入口；
2. 区域截图入口；
3. 两者是否有统一 dispatcher；
4. 区域 screenshot Controller；
5. Selection View；
6. 当前 selection Rect/Path；
7. selection confirm；
8. crop 方法；
9. crop result；
10. save；
11. share；
12. toolbar；
13. long screenshot；
14. bitmap / hardware buffer 生命周期。

---

# 44. Phase 0 输出物

不要直接写 Hook。

先输出：

```text
docs/reverse-engineering/
    hyperos-3-a16-<device>/
        package-info.md
        screenshot-callgraph.md
        partial-callgraph.md
        hook-candidates.md
        jadx-notes.md
```

`hook-candidates.md` 示例：

```text
Candidate H1
Role: screenshot dispatch
Confidence: 0.92
Reason:
- called by screenshot service
- enum-like mode arg
- branches into full/partial controllers

Candidate H2
Role: crop result
Confidence: 0.86
Reason:
- returns Bitmap
- caller immediately invokes save
```

---

# 45. Phase 1：只重定向截图

唯一功能：

```text
电源 + 音量减
→ Xiaomi Partial Screenshot
```

不要实现：

- Pin；
- OCR；
- 翻译；
- 标注。

验收：

```text
连续 100 次
无 SystemUI crash
无 screenshot crash
取消可正常恢复
横竖屏正常
锁屏行为正常
```

---

# 46. Phase 2：捕获 Selection Result

目标：

```text
selection:
rect/path/shape

crop:
bitmap/hardwareBuffer
```

只打印 metadata：

```text
session=...
shape=RECT
x/y/w/h
bitmap=...
```

禁止保存用户图像到 log。

---

# 47. Phase 3：ActionBar

加入：

```text
Pin
OCR
Translate
Annotate
Save
Share
```

此时 action 先可以 stub。

---

# 48. Phase 4：Pin

完成：

- 单 Pin；
- drag；
- scale；
- lock；
- opacity；
- close。

验收后再做多 Pin。

---

# 49. Phase 5：PP-OCRv6 small

直接将 PaddleOCR 官方 `ppocr-android/ppocr-sdk` 作为技术基线。

步骤：

```text
1. 独立 :ocr-sdk module
2. 集成 ONNX Runtime
3. 集成 OpenCV
4. PP-OCRv6_small det
5. PP-OCRv6_small rec
6. Bitmap input
7. geometry output
8. benchmark
9. :ocr process
```

---

# 50. Phase 6：翻译

先：

```text
OCR
→ text
→ API
→ card
```

再：

```text
OCR blocks
→ translations
→ overlay
```

---

# 51. Phase 7：标注

先参考 PhotoEditor 快速打通。

后续逐步替换为自身 annotation scene graph。

---

# 52. Phase 8：原生融合

只有核心功能稳定后再：

- 注入 Xiaomi toolbar；
- HyperOS blur；
- Xiaomi icon 风格；
- 原生 haptic；
- 原生 animation timing。

---

# 53. 推荐工程结构

```text
snapperx/
│
├── app/
│   ├── settings/
│   ├── permissions/
│   ├── session/
│   └── modelmanager/
│
├── hook-api/
│   ├── HookAdapter.kt
│   ├── HookPoints.kt
│   └── RomEnvironment.kt
│
├── hook-xiaomi/
│   ├── HyperOS3Android16Adapter.kt
│   ├── HyperOS3Android15Adapter.kt
│   ├── resolver/
│   └── rules/
│
├── hook-bridge/
│   ├── ScreenshotRouter.kt
│   ├── SelectionBridge.kt
│   └── ResultBridge.kt
│
├── ipc/
│   ├── aidl/
│   ├── HardwareBufferTransport.kt
│   └── SharedMemoryTransport.kt
│
├── core-session/
│   ├── CaptureSession.kt
│   ├── SessionState.kt
│   └── SessionRepository.kt
│
├── feature-pin/
│   ├── PinService.kt
│   ├── PinWindow.kt
│   └── PinGestureController.kt
│
├── feature-ocr/
│   ├── OcrEngine.kt
│   ├── PpOcrV6SmallEngine.kt
│   ├── OcrWorkerService.kt
│   └── model/
│
├── ppocr-sdk/
│
├── feature-translate/
│   ├── TranslationProvider.kt
│   ├── DeepLProvider.kt
│   └── OpenAICompatibleProvider.kt
│
├── feature-annotation/
│   ├── AnnotationScene.kt
│   ├── element/
│   └── renderer/
│
├── feature-export/
│
├── compatibility/
│   ├── HookCache.kt
│   ├── DeviceProfile.kt
│   └── CircuitBreaker.kt
│
└── docs/
    ├── ARCHITECTURE.md
    ├── HOOKING.md
    ├── OCR.md
    ├── IPC.md
    ├── TESTING.md
    └── reverse-engineering/
```

---

# 54. 技术栈

| 模块 | 推荐 |
|---|---|
| 主语言 | Kotlin |
| 构建 | Gradle Kotlin DSL |
| Hook | libxposed modern API |
| 混淆定位 | DexKit 2.x |
| 设置 UI | Jetpack Compose |
| HyperOS 风格 UI | compose-miuix-ui（可选） |
| 系统覆盖 UI | Android View + WindowManager |
| IPC | AIDL/Binder |
| Frame | HardwareBuffer |
| Fallback Frame | SharedMemory |
| OCR | PP-OCRv6 small |
| OCR Runtime | 官方 Android Demo 的 ONNX Runtime 路线 |
| OCR CV | OpenCV |
| 异步 | Coroutines |
| 状态 | StateFlow |
| 设置 | DataStore |
| 网络 | OkHttp/Retrofit |
| JSON | kotlinx.serialization |
| 日志 | Timber + Xposed log bridge |
| DI | Hilt/Koin 可选；MVP 不强制 |
| 测试 | JUnit + instrumentation + 真机回归 |

---

# 55. 性能预算

从一开始制定预算。

## 触发到区域 UI

目标：

```text
P50 < 150 ms
P95 < 250 ms
```

尽量完全依赖 Xiaomi 原生路径。

---

## ActionBar

selection confirmed 后：

```text
< 100 ms
```

---

## OCR

目标不是写死时间，而是：

```text
区域 1080p 内常见 UI 文本
P50 尽量 < 700 ms
P95 < 1.5 s
```

实际需要按目标 SoC benchmark。

---

# 56. 内存预算

禁止同时长期持有：

```text
full screenshot Bitmap
cropped Bitmap
annotated Bitmap
OCR resized Bitmap
Pin Bitmap
```

应该通过：

- shared buffer；
- crop view；
- lazy materialization；
- release ownership；

减少复制。

---

# 57. 隐私

默认：

```text
截图不上传
OCR 本地
标注本地
Pin 本地
```

只有用户明确触发在线翻译：

```text
只发送 OCR 文本
```

Vision 模式单独开关。

日志禁止记录：

- OCR 全文；
- 翻译全文；
- Bitmap；
- API Key。

---

# 58. API Key

不要明文 DataStore。

使用：

```text
Android Keystore
+
Encrypted storage
```

Debug 版本也不要 commit key。

---

# 59. 开源许可证策略

建议项目本体：

```text
Apache-2.0
```

或：

```text
GPL-3.0
```

需在开发前决定。

参考项目许可证不同：

| 项目 | 许可证 | 建议 |
|---|---|---|
| PaddleOCR | Apache-2.0 | 可集成，保留 NOTICE/license |
| DexKit | Apache-2.0 + Core LGPL-3.0 | 注意 Core |
| libxposed/api | Apache-2.0 | 可用 |
| HyperCeiler | AGPL-3.x | 主要参考思路；直接复制需遵守 AGPL |
| DisableFlagSecure | GPL-3.0 | 参考 Hook 策略；复制需处理 GPL |
| overlay-translator | Apache-2.0 | OCR/翻译架构可参考 |
| PhotoEditor | MIT | 易于集成 |
| compose-miuix-ui | Apache-2.0 | UI 可参考/集成 |
| Floating Ghost Image | MIT | Pin overlay 可参考 |

开发时建立：

```text
THIRD_PARTY_NOTICES.md
```

不要等发布前再补许可证。

---

# 60. Codex 开发方式

本项目非常适合 Codex，但必须“文档驱动”。

OpenAI 当前官方建议：

- 用 `AGENTS.md` 提供持续上下文；
- Prompt 尽量像 GitHub Issue；
- 明确文件路径、组件、参考实现；
- 对复杂任务拆分；
- 仓库文档作为 source of truth。

参考：

- https://openai.com/business/guides-and-resources/how-openai-uses-codex/
- https://openai.com/index/harness-engineering/
- https://openai.com/codex/

---

# 61. AGENTS.md 不要写成百科全书

推荐：

```text
AGENTS.md
≈ 80~120 行
```

只告诉 Codex：

```text
项目是什么
模块地图
关键设计原则
绝对禁止事项
测试入口
文档索引
```

详细内容放：

```text
docs/
```

OpenAI 公开的 harness engineering 实践也建议：

> AGENTS.md 更像地图，而不是把全部知识塞在一个巨大文件中。

---

# 62. 推荐 AGENTS.md 内容

```markdown
# SnapperX Agent Guide

## Goal
Enhance Xiaomi partial screenshot, do not replace Xiaomi screenshot APK.

## Core constraints
- Never hook raw Power/Volume KeyEvent unless a design doc explicitly requires it.
- Prefer Xiaomi partial screenshot path.
- No OCR/network work inside system_server/SystemUI/com.miui.screenshot.
- Hook failure must fall back to original Xiaomi screenshot.
- Do not bypass FLAG_SECURE.
- Do not pass large Bitmaps through ordinary Binder payloads.
- Use HardwareBuffer/SharedMemory transport.

## Docs
- Architecture: docs/ARCHITECTURE.md
- Hook research: docs/HOOKING.md
- OCR: docs/OCR.md
- IPC: docs/IPC.md
- Testing: docs/TESTING.md

## Commands
./gradlew test
./gradlew lint
./gradlew assembleDebug
...
```

---

# 63. Codex 任务拆分

不要：

```text
“帮我把整个 SnapperX 写完”
```

应该一个任务一个 Issue。

例如：

### Task 001

```text
Reverse engineer MIUIScreenshot.apk.
Do not modify app code.
Output screenshot-callgraph.md and hook-candidates.md.
```

### Task 002

```text
Implement only the Full -> Partial routing Hook.
No OCR, no UI, no Pin.
Add fail-safe and logs.
```

### Task 003

```text
Resolve crop-result Bitmap/HardwareBuffer.
Do not save pixels to logs.
```

---

# 64. Codex Definition of Done

每个任务都必须：

```text
[ ] 编译
[ ] lint
[ ] unit tests
[ ] 静态检查
[ ] 设备测试步骤
[ ] 变更文档
[ ] Fail-safe 检查
[ ] 无无关重构
[ ] git diff review
```

---

# 65. 测试矩阵

## 截图入口

```text
Power + Vol-
3-finger down
3-finger hold
Control Center
```

---

## 屏幕

```text
portrait
landscape
auto rotate
1080p
1.5K
high DPI
navigation gestures
3-button nav
```

---

## 页面

```text
Launcher
Settings
Chrome/WebView
RecyclerView
Video
Game
Floating window
PiP
Keyboard
Notification shade
```

---

## 异常

```text
SnapperX app killed
OCR process killed
IPC disconnect
overlay permission revoked
model missing
translation timeout
DexKit fail
Xiaomi class missing
system update
```

所有异常要求：

```text
系统原生截图仍可用
```

---

# 66. 真机自动回归

建议做一个 debug-only test console：

```text
Compatibility Status
- screenshot dispatcher: OK
- partial entry: OK
- crop result: OK
- save hook: OK
- toolbar hook: unavailable
- IPC: OK
- OCR model: ready
```

以及：

```text
Run Self Test
```

但不要自动截取其它 App 敏感内容。

---

# 67. 日志设计

统一：

```text
SnapperX/Hook
SnapperX/Resolver
SnapperX/IPC
SnapperX/OCR
SnapperX/Pin
SnapperX/Translate
```

默认 release：

```text
INFO/WARN/ERROR
```

debug 才开启：

```text
method signature
timing
state transition
```

---

# 68. 可观测性

每个 Capture Session 可记录：

```text
sessionId
trigger
route
selectionLatency
cropLatency
ocrLatency
translationLatency
result
```

但不记录用户内容。

---

# 69. 不建议做的事情

## 不替换 MIUIScreenshot.apk

不要：

```text
/system/product/app/MIUIScreenshot/...
```

直接覆盖。

原因：

- OTA；
- platform signature；
- SELinux；
- privapp；
- 系统依赖；
- 版本更新风险。

---

## 不使用 MediaProjection 作为主截图路径

它只应是：

```text
AOSP/non-Xiaomi fallback（未来）
```

不是 HyperOS 主路径。

---

## 不模拟手势

不要：

```text
Power+Vol-
→ inject three-finger hold
```

---

## 不全局 Hook SurfaceControl.captureDisplay

这个 API 可能被：

- screenshot；
- screen record；
- cast；
- system internal；

共同使用。

Hook 面太大。

---

## 不在系统进程运行 OCR

这是必须遵守的红线。

---

# 70. MVP 定义

`v0.1`

```text
✓ HyperOS 3
✓ Android 16 目标机
✓ libxposed
✓ Full Screenshot → Xiaomi Partial Screenshot
✓ Xiaomi 原生 Selection UI
✓ Crop Result 获取
✓ SnapperX ActionBar
✓ Save
✓ Share
✓ Fail-safe
```

---

`v0.2`

```text
✓ Pin
✓ 单贴图
✓ 缩放
✓ 移动
✓ 锁定
✓ 透明度
```

---

`v0.3`

```text
✓ PP-OCRv6 small
✓ OCR geometry
✓ 复制
✓ 文字选择
```

---

`v0.4`

```text
✓ DeepL
✓ OpenAI-compatible
✓ Translation Card
```

---

`v0.5`

```text
✓ Annotation
✓ Undo/Redo
```

---

`v0.6`

```text
✓ 多 Pin
✓ OCR Overlay
✓ Translation Overlay
```

---

`v0.7`

```text
✓ 长截图接入
✓ 兼容更多 HyperOS build
```

---

# 71. 第一轮实操任务清单

## RE-001：获取目标系统信息

```text
adb shell getprop ro.build.fingerprint
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
```

再取得 Xiaomi/HyperOS 版本和 `com.miui.screenshot` package version。

---

## RE-002：提取 MIUIScreenshot

通过设备实际安装路径提取 APK/split。

---

## RE-003：JADX 分析

关键词搜索：

```text
partial
screenshot
crop
save
bitmap
capture
rect
path
shape
long
scroll
```

---

## RE-004：DexKit PoC

写 debug resolver：

```text
只扫描
不 Hook
```

输出候选类/方法。

---

## RE-005：调用图

人工/Codex 联合确认：

```text
Trigger
 ↓
Dispatcher
 ↓
Partial Controller
 ↓
Selection
 ↓
Crop
 ↓
Save
```

---

## HOOK-001：Full → Partial

只完成一件事。

---

## HOOK-002：Fail-safe

任何异常恢复 original chain。

---

## SESSION-001：Capture Session

建立 session state machine。

---

## BRIDGE-001：Crop result IPC

HardwareBuffer 优先。

---

## UI-001：Overlay ActionBar

先 stub。

---

## PIN-001

完成 single pin。

---

## OCR-001

将官方 PaddleOCR Android SDK 独立拉入 `ppocr-sdk`。

---

# 72. 参考项目优先级

## S 级：必须读

### PaddleOCR

https://github.com/PaddlePaddle/PaddleOCR

重点：

```text
deploy/ppocr-android
docs/version3.x/inference_deployment/cross_platform/android_deployment.md
```

---

### HyperCeiler

https://github.com/ReChronoRain/HyperCeiler

重点：

```text
com.miui.screenshot
DexKit wrapper
hook architecture
version compatibility
```

---

### DexKit

https://github.com/LuckyPray/DexKit

---

### libxposed

https://github.com/libxposed/api

https://github.com/libxposed/example

https://github.com/libxposed/service

---

## A 级：强烈参考

### Enable Screenshot

https://github.com/LSPosed/DisableFlagSecure

参考系统截图 Hook。

---

### overlay-translator

https://github.com/ciddwd/overlay-translator

参考：

- PaddleOCR v6 Android；
- model manager；
- translation；
- overlay；
- OCR threads；
- ONNX。

---

### screen-trans

https://github.com/Yellow4Submarine7/screen-trans

参考：

- selection mode；
- overlay lifecycle；
- translation provider；
- Foldable metrics。

---

## B 级：功能参考

### PhotoEditor

https://github.com/burhanrashid52/PhotoEditor

标注。

---

### Floating Ghost Image

https://github.com/rvoidex7/floating-ghost-image

Pin overlay。

---

### compose-miuix-ui

https://github.com/compose-miuix-ui/miuix

设置 UI。

---

### CanHub Android Image Cropper

https://github.com/CanHub/Android-Image-Cropper

只作为 fallback crop UI 思路参考。

由于项目主路线复用 Xiaomi crop，不应该成为核心依赖。

---

# 73. 开发理念总结

整个项目应长期坚持下面九条。

## ① Xiaomi First

能复用 Xiaomi 就不重写。

---

## ② Hook 最少化

Hook 越接近业务边界越好。

---

## ③ Hook 层不能承载业务

系统进程只做桥。

---

## ④ 截图是 Session，不是文件

```text
Capture
→ Action
```

而不是：

```text
Capture
→ PNG
→ 再处理 PNG
```

---

## ⑤ Save 只是一个 Action

OCR 后复制可以完全不保存图片。

---

## ⑥ Local First

截图和 OCR 默认不出设备。

---

## ⑦ Frame 尽量 Zero-Copy

HardwareBuffer > SharedMemory > file。

---

## ⑧ Compatibility 是一等公民

不是功能写完后再“补兼容”。

---

## ⑨ 原生截图永远是逃生通道

SnapperX 可以坏，但不能把系统截图一起带走。

---

# 74. 最终理想形态

```text
                 Xiaomi Screenshot System
                         │
                  Screenshot Request
                         │
                 SnapperX Router
                         │
                 Xiaomi Partial UI
                         │
                    Selection
                         │
                       Crop
                         │
            ┌────────────┴────────────┐
            │     Snapper Session     │
            └────────────┬────────────┘
                         │
        ┌────────┬───────┼────────┬─────────┐
        ▼        ▼       ▼        ▼         ▼
       Pin      OCR   Translate  Annotate   Save
        │        │
        │        ▼
        │   PP-OCRv6 small
        │        │
        │    OCR geometry
        │        │
        └────────┴──→ Translation Overlay
```

最终用户感知应该是：

> “小米自带区域截图突然变成了 Snapper 3。”

而不是：

> “我安装了另一个截图软件。”

这才是本项目真正的产品价值。

---

# 75. 资料来源

## Xiaomi

- Xiaomi Screenshot gesture  
  https://www.mi.com/global/support/article/KA-33132/

- Xiaomi Partial Screenshot  
  https://www.mi.com/sg/support/article/KA-33147/

- Xiaomi Screenshot shortcut  
  https://www.mi.com/global/support/article/KA-33146/

---

## Android / AOSP

- AOSP TakeScreenshotService  
  https://android.googlesource.com/platform/frameworks/base/+/master/packages/SystemUI/src/com/android/systemui/screenshot/TakeScreenshotService.java

- AOSP ImageCaptureImpl  
  https://android.googlesource.com/platform/frameworks/base/+/a8af3fe996c3/packages/SystemUI/src/com/android/systemui/screenshot/ImageCaptureImpl.kt

- HardwareBuffer  
  https://developer.android.com/reference/android/hardware/HardwareBuffer

- AHardwareBuffer  
  https://developer.android.com/ndk/reference/group/a-hardware-buffer

- SharedMemory  
  https://developer.android.com/reference/android/os/SharedMemory

- Binder transaction limits  
  https://developer.android.com/guide/components/activities/parcelables-and-bundles

---

## Xposed / Hook

- libxposed API  
  https://github.com/libxposed/api

- libxposed example  
  https://github.com/libxposed/example

- libxposed service  
  https://github.com/libxposed/service

- LSPosed modern API documentation  
  https://github.com/LSPosed/LSPosed/wiki/Develop-Xposed-Modules-Using-Modern-Xposed-API

- Enable Screenshot  
  https://github.com/LSPosed/DisableFlagSecure

- HyperCeiler  
  https://github.com/ReChronoRain/HyperCeiler

- DexKit  
  https://github.com/LuckyPray/DexKit

---

## OCR

- PaddleOCR  
  https://github.com/PaddlePaddle/PaddleOCR

- PP-OCRv6 Android deployment  
  https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/inference_deployment/cross_platform/android_deployment.md

- Paddle-Lite  
  https://github.com/PaddlePaddle/Paddle-Lite

- Paddle-Lite Demo  
  https://github.com/PaddlePaddle/Paddle-Lite-Demo

---

## OCR / Translation reference apps

- overlay-translator  
  https://github.com/ciddwd/overlay-translator

- screen-trans  
  https://github.com/Yellow4Submarine7/screen-trans

---

## UI / Pin / Annotation

- Miuix  
  https://github.com/compose-miuix-ui/miuix

- PhotoEditor  
  https://github.com/burhanrashid52/PhotoEditor

- Floating Ghost Image  
  https://github.com/rvoidex7/floating-ghost-image

- CanHub Android Image Cropper  
  https://github.com/CanHub/Android-Image-Cropper

---

## Codex

- OpenAI — How OpenAI uses Codex  
  https://openai.com/business/guides-and-resources/how-openai-uses-codex/

- OpenAI — Harness engineering  
  https://openai.com/index/harness-engineering/

- OpenAI Codex  
  https://openai.com/codex/

---

# 76. 下一步

正式开发不要直接进入 UI。

建议下一步固定为：

```text
Phase 0
↓
提取目标设备 MIUIScreenshot.apk
↓
JADX + DexKit
↓
输出真实调用链
↓
确定 4 个 Hook 点：

H1 Screenshot Router
H2 Partial Screenshot Session
H3 Selection Confirm / Crop Result
H4 Save

↓
只实现：
Power + Vol- → Xiaomi Partial Screenshot
```

只要这一条链稳定，后面的 Pin、PP-OCRv6 small、翻译、标注全部可以作为相对独立的功能模块向上叠加。

---

**End of document**
