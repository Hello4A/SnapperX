# 当前任务状态

## 1.0 发布整理（2026-12-01）

- 版本设为 `1.0` / versionCode `2`；加入可选本机 Release 签名配置。
- 当前说明与历史设计分开，文档入口为 `docs/README.md`，历史全文位于 `docs/archive/`。
- 系统 APK、反编译文件、日志和截图归入本机忽略目录。
- 全量构建、JVM 测试、Lint 与正式 APK 签名核验通过，具体结果见 [TESTING.md](TESTING.md)。签名与发行方式见 [RELEASING.md](RELEASING.md)。

以下保留功能阶段的验收与待办；真机结果仍以对应记录为准。

更新时间：2026-09-23。状态以当前源码、构建和 Xiaomi 13 真机结果为准。

## 已完成

- ☑ H3 矩形四边磁吸、H4 裁剪捕获、H6 七键注入、H7 controller/dismiss、H9 原生模糊、H10 fullscreen→partial 路由。
- ☑ H11 “截图”键：快速透明/禁用退出动画、原生 dismiss、detach 后以系统截图键进入完整原生请求生命周期；单次 H10 旁路、原图无区域 UI 残影、预览→编辑退出链均已真机验证。
- ☑ OCR 复制与原生翻译卡接线，复用小米 taiyi/`IVisionService`。
- ☑ 主开关改为 libxposed Remote Preferences；服务断开时禁用 UI；旧本地键一次性迁移；后台 `commit()` 失败回滚。
- ☑ App 设置页迁移到 MIUIx 0.4.5 Compose；增加主题与页面缩放，本地 `snapperx_ui` 与远程 Hook 偏好完全隔离。
- ☑ 裁剪缓存改为明确所有权：缓存副本、动作快照、新会话/所有 dismiss 清理、复制失败清空旧槽。
- ☑ Hook 完整性失败独立计数；阈值 3 后当前截图进程 latch，回调 no-op；H10 异常先恢复原始 `what`。
- ☑ minSdk 26 Lint 错误修复；设置页使用 Window/View Insets compat；`defaultClassLoader` 有 API 29 门禁。
- ☑ JVM 测试覆盖熔断、H10 决策、profile 版本门禁和类型归一；设备测试覆盖 Bitmap 所有权与缓存生命周期。
- ☑ 6 模块文档、构建事实和历史方案状态统一。
- ☑ H6 方向分流已实现：竖屏关闭代理委托原 `btn_cancel.performClick()`，并与截图键共同镜像 `btn_save` 的单一动画源；无选区仅关闭/截图可见、操作选区时全隐藏、有效选区静止时八键显示；横屏保留左上角关闭和底部七键；识别/翻译运行时切换为旋转加载环；实际安全高度不足时事务式回退。
- ☑ 选区形状固定为小米原生矩形：`rg_shape` 完全隐藏，并通过原生 RadioGroup 回调清除历史椭圆/自由形状状态。
- ☑ 去除原生循环选区教学动画：只抑制 `lottie_ellipse`，首次进入、重画、无效点按均已在 Xiaomi 13 抓屏验证无残留，真实矩形选区仍可正常创建。
- ☑ H3 磁吸使用坐标参数变换增量实现：12dp 进入、18dp 释放，覆盖新建、边/角缩放和整框移动，不接管原生选框、绘制或裁剪。

## 本轮验收结果

- 接入 MIUIx 前 `lint test :app:assembleDebug :app:assembleRelease`：530 tasks 通过；Debug APK `3,856,643` bytes，Release unsigned APK `2,930,079` bytes。
- MIUIx UI 本轮：全项目 `lint test :app:assembleDebug :app:assembleRelease` 共 536 tasks 通过，App Lint 0 errors；Debug APK `10,562,200` bytes，Release unsigned APK `7,156,082` bytes。
- `:app:lintDebug`：0 errors。
- JVM tests：通过；`hook-xiaomi` Debug/Release 各 18 项（合计 36 次执行）。
- `:hook-api:connectedDebugAndroidTest`：4/4 通过。
- MIUIx 真机：主页面、LSPosed 已连接/远程开关状态、浅色/深色、系统主题、缩放松手应用、四个精确缩放刻度、页面返回与重启恢复均通过；最终恢复为跟随系统 + 100%。
- MIUIx 0.4.5 滚动优化：固定 `SmallTopAppBar`，使用普通 `verticalScroll`，移除逐帧更新标题栏的 `MiuixScrollBehavior/nestedScroll`。
- 真机：OFF 全原生；ON 安装 H4/H6/H7/H9/H10；七键、OCR、翻译卡、H11 连续全屏截图、连续不同选区及四类关闭路径通过。
- H3 真机：距左边约 20px 新建自动贴到 0；上边框拖到约 20px 自动贴到 0；整框移开再靠近顶部自动贴回 0 且宽高不变。

## 后续任务

- ☑ Xiaomi 13 真机完成竖屏右栏视觉、触摸边界、Insets、截图键及预览→编辑器回归；按钮 132px、间距 16px，右侧使用 8dp 基础边距加系统实际 Insets，不额外猜测手势区宽度。
- ☑ Xiaomi 13 已通过长拖拽中途/松手后抓屏确认：操作选区时右栏八键完整隐藏且不重叠，松手后八键完整恢复。
- ☐ 继续手工回归无选区双键、重画回落和原生关闭链；物理旋转复核横屏仍为左上角关闭和底部七键。
- ☑ schema-v2 catalog 已覆盖 `10602018/30/34/36/10603037`，并提供 APK/Dex 离线校验脚本；未知补丁仅完整结构指纹唯一匹配时启用，否则原生。
- ☐ 在可控测试宿主中增加 H10 改写后抛异常、恢复原始 `Message.what` 的端到端回归。
- ☐ 补设置页 libxposed service 断开/重连和 Remote Preferences 写失败的 UI 自动化测试。
- ☐ Release 前补 R8 反射 keep 规则、签名和发布流程；本轮不启用混淆。

## 已否决/移出 MVP

13 模块、Bitmap IPC、PP-OCR/ONNX/OpenCV、自建 OCR 进程、自绘选区、重型设置控制台、第三方翻译 Provider、Pin/标注/导出均不是当前任务。当前轻量 MIUIx 设置页不代表恢复上述历史架构；保留逆向资料也不等于恢复这些方案。
