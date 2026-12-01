# Android LSPosed Hook 框架与 Snapper3 类截图工具开发参考手册

> 整理时间：2026-08-25
> 适用场景：基于 LSPosed 框架开发 Android 端类似 iOS Snapper3 的截图/选区/钉图/悬浮窗工具

---

## 目录

1. [LSPosed Hook 框架示例仓库](#一-lsposed-hook-框架示例仓库)
2. [Hook 程序后台处理 / 悬浮窗参考仓库](#二-hook-程序后台处理--悬浮窗参考仓库)
3. [Snapper3 类截图工具组件库选型](#三-snapper3-类截图工具组件库选型)
4. [推荐技术组合（可直接套用）](#四-推荐的技术组合可直接套用)
5. [特别推荐的参考项目](#五-特别推荐的参考项目)
6. [后台服务架构建议](#六-后台服务架构建议)

---

## 一、LSPosed Hook 框架示例仓库

> LSPosed 是 Android 上目前最主流的 Xposed 框架分支，以下仓库按推荐度排序。

| 仓库 | 作者 | Star | 亮点 | 适用场景 |
|------|------|------|------|----------|
| [lsposed-universal-template](https://github.com/Jordan231111/lsposed-universal-template) | Jordan231111 | — | 最全面的现代 LSPosed 模板，包含引擎检测、native utilities、overlays、feature toggles，支持 ShadowHook native hook，使用现代 libxposed API（interceptor-chain based） | **首选脚手架**，适合中大型模块 |
| [EasyXposed](https://github.com/zhongqingsong/EasyXposed) | zhongqingsong | — | Xposed 项目模板 boilerplate，兼容普通 Xposed 和 LSP 版，支持字符串直接 hook，无需处理 classLoader，有 master 和 LSP 分支 | 快速起步，兼容性好 |
| [LSPosed_Demo](https://github.com/GPZhangSan/LSPosed_Demo) | GPZhangSan | — | 通用 Xposed 模块集合，包含 passHook、XDebuggable、ThrowableHook、ThreadHook 等多个示例 | 学习多种 hook 模式 |
| [ModernXposedApiNativeHookDemo](https://github.com/gauravssnl/ModernXposedApiNativeHookDemo) | gauravssnl | — | 现代 Xposed API Native Hook Demo，基于 libxposed-api，有 Java 版本示例 | 需要 Native Hook 时参考 |
| [fakevpn](https://github.com/Zennmn/fakevpn) | Zennmn | — | 简单的 LSPosed 模块示例，展示如何 hook 系统网络 API | 简单入门示例 |
| [douyinlowlikefilter](https://github.com/Dopee1129/douyinlowlikefilter) | Dopee1129 | — | 抖音视频过滤模块，展示 RecyclerView.Adapter.onBindViewHolder hook | 列表类 App hook 参考 |
| [LocusMimic](https://github.com/wchunlin1006/LocusMimic) | wchunlin1006 | — | 位置模拟模块，展示地图选点、复杂 UI、多种 hook 模式 | 需要复杂 UI 交互的模块 |
| [TrustMe](https://github.com/kirklin/TrustMe) | kirklin | — | SSL pinning bypass，展示复杂的多层 hook 架构 | 网络层 hook 参考 |

### 选型建议

- **从零开始搭建项目**：直接基于 **lsposed-universal-template** 或 **EasyXposed** 搭建项目框架。
- **学习具体 hook 模式**：参考 LSPosed_Demo、ModernXposedApiNativeHookDemo 等仓库的代码片段。
- **需要 Native Hook**：优先参考 ModernXposedApiNativeHookDemo + lsposed-universal-template 中的 ShadowHook 集成。

---

## 二、Hook 程序后台处理 / 悬浮窗参考仓库

> LSPosed 模块本身的 hook 逻辑运行在目标应用进程内（由 LSPosed 框架自动注入），但截图工具类应用通常还需要一个独立的后台服务来管理悬浮窗、截图触发、OCR 处理等。

| 仓库 | 作者 | 核心参考点 |
|------|------|-----------|
| [ScreenShotButton](https://github.com/tateisu/ScreenShotButton) | tateisu | ⭐ **最相关**。展示了悬浮按钮触发截图 → 选区裁剪 → Post View 预览的完整流程，包含 MediaProjection 使用、部分区域选择、悬浮窗管理 |
| [FloatingWeb](https://github.com/hanzlacode/FloatingWeb) | hanzlacode | 展示了 FloatingBrowserService（悬浮浏览器 Service）+ PriceAlertService（后台 WebSocket 服务），学习如何用 Service 管理悬浮窗口 |
| [ScreenshotTile](https://github.com/cvzi/ScreenshotTile) | cvzi | 截图快捷开关 + 浮动按钮 + 部分区域选择，无 root 也可使用（AccessibilityService + MediaProjection） |
| [Pikslovo](https://github.com/sebastianhaba/pikslovo) | sebastianhaba | ⭐ **最接近 Snapper3**。Android 屏幕 OCR 翻译工具：截图 → OCR → 悬浮窗显示结果，支持全屏或区域选择、悬浮触发按钮、全局热键 |

### 重要提示

- **Android 14+ 限制**：MediaProjection 加了更严格的限制，每次截图可能需要新的用户授权，ScreenShotButton 作者因此已归档项目。建议重点研究 ScreenshotTile 的兼容性处理。
- **无 root 方案**：ScreenshotTile 使用 AccessibilityService + MediaProjection，无需 root 即可实现截图快捷触发。

---

## 三、Snapper3 类截图工具组件库选型

Snapper3 的核心能力：**截图 → 选区 → 钉图（悬浮 overlay）→ OCR/扫码/历史/分享**。

### 3.1 截图触发与捕获

| 方案 | 说明 |
|------|------|
| **MediaProjection API**（Android 5.0+） | 标准录屏/截图 API |
| **AccessibilityService** | 辅助功能触发截图（无需 root，ScreenshotTile 采用此方案） |
| **LSPosed Hook** | 如果你需要 hook 系统截图快捷键或替换系统截图行为，可在 `com.android.systemui` 中 hook |

### 3.2 选区裁剪 / 遮罩层（核心交互）

Snapper3 的选区体验是**在屏幕截图上直接拖拽选区，非选区部分有半透明遮罩**。

| 方案 | 说明 | 参考库 |
|------|------|--------|
| **自研 Canvas Overlay** | 最灵活。启动一个全屏 `WindowManager` 悬浮窗（TYPE_APPLICATION_OVERLAY），在 Canvas 上绘制截图全屏背景 + 半透明遮罩 + 选区高亮框 | 参考 ScreenShotButton 的实现 |
| **CaptureView** | kingideayou 的屏幕选区视图 | 适合作为选区交互基础 |
| **EnjoyCrop** | Zhouztashin，支持遮罩层裁剪 | 如果需要更复杂的裁剪交互 |
| **SmartCropper** | pqpo，⭐ 3.2k，智能识别边框 + 手动调节选区 + 透视变换裁剪 | 适合文档/身份证类裁剪，但也可借鉴其选区交互 |

### 3.3 悬浮窗钉图（Pin to Screen）

| 库 | 说明 |
|-----|------|
| [FloatWindow](https://github.com/yhaolpz/FloatWindow) | yhaolpz，⭐ 4.2k，Android 最热门悬浮窗库，支持拖动、贴边动画、权限自动处理 |
| **自研 WindowManager** | 对于"钉图"场景（显示一张截图图片，支持拖拽、缩放、关闭），建议自研 `WindowManager` + `ImageView`，比通用悬浮窗库更轻量可控 |

### 3.4 OCR 文字识别

| 方案 | 说明 |
|------|------|
| **Google ML Kit Text Recognition** | ⭐ **强烈推荐**。设备端离线识别，支持中文，零网络依赖，集成简单 |
| **Tesseract Android** | 开源 OCR，较重，识别率一般 |
| **百度/腾讯/阿里 OCR API** | 云端识别率高，但有网络依赖和隐私问题 |

### 3.5 二维码 / 条码扫描

| 方案 | 说明 |
|------|------|
| **ML Kit Barcode Scanning** | Google 官方，支持 QR/Barcode，设备端离线 |
| **ZXing** | 经典开源方案，如果已集成 ML Kit 则无需额外引入 |

### 3.6 历史记录与数据

| 方案 | 说明 |
|------|------|
| **Room** | 本地数据库保存截图历史 |
| **Glide / Coil** | 图片加载与缩略图 |
| **Android Storage Access Framework (SAF)** | 保存到相册/指定目录 |

---

## 四、推荐的技术组合（可直接套用）

| 功能模块 | 推荐方案 |
|----------|----------|
| **LSPosed 模块框架** | lsposed-universal-template 或 EasyXposed |
| **截图触发** | MediaProjection + AccessibilityService（兼容无 root） |
| **选区遮罩** | 自研全屏 WindowManager + Canvas 绘制（参考 ScreenShotButton） |
| **图片裁剪/矫正** | SmartCropper（选区交互参考）或 EnjoyCrop |
| **悬浮窗框架** | FloatWindow（快速集成）或自研 WindowManager（钉图场景更推荐自研） |
| **OCR** | ML Kit Text Recognition |
| **扫码** | ML Kit Barcode Scanning |
| **历史记录** | Room + Glide |
| **后台服务** | ForegroundService + Notification |

---

## 五、特别推荐的参考项目

如果你只想看一个**最接近 Snapper3 完整流程**的开源实现，重点研究这两个：

### 1. ScreenShotButton（⭐ 最优先）
- **地址**：https://github.com/tateisu/ScreenShotButton
- **核心流程**：悬浮按钮 → MediaProjection 截图 → 选区裁剪 → Post View 预览
- **注意**：作者已归档，但代码结构非常清晰，MediaProjection 和选区交互的实现极具参考价值。

### 2. Pikslovo
- **地址**：https://github.com/sebastianhaba/pikslovo
- **核心流程**：触发 → 截图 → 区域选择 → OCR → 悬浮窗显示结果
- **注意**：使用 C# + Uno Platform 开发，但产品逻辑和交互设计与 Snapper3 高度一致，极具参考价值。

---

## 六、后台服务架构建议

```
ForegroundService（持久通知）
    ├── 悬浮窗管理器（WindowManager）
    │       ├── 触发按钮（悬浮球）
    │       ├── 选区遮罩层（全屏 Canvas）
    │       └── 钉图窗口（截图 Overlay）
    ├── MediaProjection 截图管理
    └── 处理队列（OCR / 保存 / 分享）
```

### 关键实现要点

1. **悬浮窗权限**：Android 6.0+ 需要 `SYSTEM_ALERT_WINDOW` 权限，使用 `Settings.ACTION_MANAGE_OVERLAY_PERMISSION` 引导用户开启。
2. **前台服务**：Android 8.0+ 必须使用 `startForeground()`，否则 Service 容易被系统杀死。
3. **MediaProjection 生命周期**：截图完成后及时释放 VirtualDisplay，避免内存泄漏。
4. **选区遮罩实现**：使用全屏 `WindowManager` + 自定义 `View`，在 `onDraw()` 中绘制：
   - 底层：截图全屏背景（Bitmap）
   - 中层：半透明黑色遮罩（非选区区域）
   - 顶层：选区高亮框（带拖拽手柄）

---

## 附录：相关仓库速查表

| 仓库名 | 地址 | 用途 |
|--------|------|------|
| lsposed-universal-template | https://github.com/Jordan231111/lsposed-universal-template | LSPosed 模块脚手架 |
| EasyXposed | https://github.com/zhongqingsong/EasyXposed | Xposed 快速模板 |
| ScreenShotButton | https://github.com/tateisu/ScreenShotButton | 截图+选区+悬浮预览 |
| ScreenshotTile | https://github.com/cvzi/ScreenshotTile | 无 root 截图工具 |
| Pikslovo | https://github.com/sebastianhaba/pikslovo | 屏幕 OCR 翻译（参考交互） |
| FloatWindow | https://github.com/yhaolpz/FloatWindow | 通用悬浮窗库 |
| SmartCropper | https://github.com/pqpo/SmartCropper | 智能图片裁剪 |
| EnjoyCrop | https://github.com/Zhouztashin/EnjoyCrop | 遮罩层裁剪 |
| ML Kit | https://developers.google.com/ml-kit | Google 官方 ML 套件 |

---

*文档由 AI 整理生成，仓库链接和 Star 数可能随时间变化，建议以 GitHub 实际页面为准。*
