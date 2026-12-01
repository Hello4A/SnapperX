# 构建与测试

## 1.0 发布构建（2026-12-01）

- JDK 17、Gradle 8.13、Android SDK/Build Tools 36 下，`lint test :app:assembleDebug :app:assembleRelease --no-configuration-cache` 通过，共 537 tasks。
- JVM Debug/Release 共 76 次测试执行，0 failures、0 errors、0 skipped。
- 六模块 Debug Lint 均为 0 errors；warnings 为 app 34、compatibility 1、hook-xiaomi 6，其余模块 0。
- Release 包名为 `io.github.snapperx`，versionName `1.0`、versionCode `2`，minSdk 26、targetSdk 36；适配器运行范围仍以 README 的 API 34+ 门禁为准。
- 正式 Release 已使用本机 RSA 4096 密钥签名，`apksigner verify` 通过，APK Signature Scheme v2 有效。证书 SHA-256 为 `67189c0fdaa9f04a5adbc9527d76de77c51171f05066925103aef0b589dd9694`。
- 已核对新入口文档的本地链接和 PowerShell 核验脚本语法。此次未安装到手机，也未重跑 instrumentation 或人工交互回归；下面的真机结果属于历史记录。
- 搬移本机 APK 后，默认路径下 `10602030/34/36/10603037` 四个目标 APK 的 profile 描述符与资源核验均通过；三个旧版 APK 仅作演变参考。

## 历史测试记录

更新时间：2026-09-24。

## 工具链

- JDK 17：`C:\Android\jdk-17.0.20.1+1`
- Gradle 8.13：`C:\Android\gradle-8.13`
- Android SDK / Build Tools：36
- 测试设备：Xiaomi 13（fuxi），Android 16，设备 id `3313dc5e`

```powershell
$env:JAVA_HOME='C:\Android\jdk-17.0.20.1+1'
$env:Path="$env:JAVA_HOME\bin;C:\Android\gradle-8.13\bin;$env:Path"
gradle.bat lint test :app:assembleDebug :app:assembleRelease --no-configuration-cache
gradle.bat :hook-api:connectedDebugAndroidTest --no-configuration-cache
git diff --check
```

受限环境中 Kotlin daemon 可能无法写用户目录并自动回退到 in-process 编译；这不是源码失败，仍需以最终 `BUILD SUCCESSFUL/FAILED` 为准。设备测试需要访问用户级 debug keystore，因此沙箱外执行时必须获得授权。

## 自动化覆盖

- `compatibility` JVM：阈值、latch、reset、新进程新实例、安装/回调失败共享计数、熔断后 gate no-op。
- `hook-xiaomi` JVM：H3 原生命中区分类、新建/边框/角点/整框磁吸、释放滞回与整框尺寸保持；H10 `what=1`、`what=0/getType=1`、其他消息不改写；H11 一次性旁路；五个 schema-v2 profile 的精确选择、结构别名、部分匹配/歧义拒绝；七键横排、八键竖排及 Hook 类型名归一。
- `hook-api` instrumentation：防御性复制、替换回收旧槽、复制失败清空、快照跨 `clear()` 有效、`clear()` 幂等且不回收调用方快照。

`ForegroundTestRunner` 只存在于 androidTest APK，用 AndroidX Test 自带空 Activity 保持 Xiaomi 设备上的测试进程前台；它不进入生产 APK。

## 本轮结果

- Lint：0 errors；`app` 报告 34 warnings、`hook-xiaomi` 报告 3 warnings。主要为本轮明确不升级的依赖版本、设置页硬编码文案，以及 Hook 所需反射/宿主资源 `getIdentifier`；均保留记录，未全局 suppress。
- JVM tests：通过；`hook-xiaomi` Debug/Release 各 18/18 通过。
- `:hook-api:connectedDebugAndroidTest`：Xiaomi 13 Android 16 上 4/4 通过。
- 七键文字化构建：`lint test :app:assembleDebug :app:assembleRelease` 共 536 tasks 通过，Lint 0 errors；Debug APK `10,647,487` bytes，Release unsigned APK `7,172,718` bytes。Xiaomi 13 上 `:hook-api:connectedDebugAndroidTest` 4/4 通过；文字居中和加载环切换仍待安装后的人工视觉复核。
- 关闭键移入右栏阶段：同一全量命令共 536 tasks 通过，Lint 0 errors；Debug APK `10,658,589` bytes，Release unsigned APK `7,172,718` bytes。无选区双键、操作中全隐藏、有效选区八键、重画回落和原生关闭链已有 JVM 覆盖，仍需安装后按下表做真机交互复核。
- 关闭键首轮真机反馈发现：操作选区时关闭/截图动画重叠，竖栏只呈现七格完整高度并裁掉翻译键。八格高度和父级裁剪修复已由用户确认解决翻译显示；反编译当前 `com.miui.screenshot` 后确认原 `btn_cancel` 被单独注册为 Folme target，因此改为关闭代理镜像 `btn_save`，点击仍委托真实 `btn_cancel.performClick()`。代理首轮复测不再重叠，但关闭/截图始终可见；日志与源码顺序确认 H6 在 controller 构造期间创建状态后，H7 constructor capture 又把它清空。当前 H7 新 controller 只清裁剪缓存和磁吸手势，不再销毁 H6 状态。修复版已在 Xiaomi 13 上以 3 秒拖拽并分别于拖动中、松手后抓屏验证：拖动中右栏八键全部不可见，松手后八键完整恢复；日志同步出现 `gesture started` 与 `gesture ended; validSelection=true`。
- 选区教学动画：当前 Xiaomi APK 的 `partial_screenshot.xml` 将循环 Lottie 单独放在 `lottie_ellipse`，矩形模式加载 `raw/rect`（composition 名“方框引导”）；真实选区为独立的 `partial_screenshot_selector`。修复版安装后分别在首次进入 250/1150/2950ms、重画后 350/2050ms、无效点按后 300/2000ms 抓屏，均无教学层；随后拖拽仍能创建矩形选框并显示完整八键，logcat 无宿主崩溃。
- 2026-09-25 教学动画修复后的 `lint test :app:assembleDebug :app:assembleRelease` 共 536 tasks 通过，Lint 0 errors（app 34 warnings、hook-xiaomi 3 warnings）；`:hook-api:connectedDebugAndroidTest` 在 Xiaomi 13 / Android 16 上 4/4 通过。Debug APK `10,665,349` bytes，Release unsigned APK `7,189,102` bytes。

## 真机矩阵

| 场景 | 结果 |
|---|---|
| 设置页连接 libxposed service | 开关可用并读取 Remote Preferences |
| OFF 后重启 `com.miui.screenshot` | 日志 `Main switch OFF; staying fully native`，普通原生截图 |
| ON 后重启截图进程 | H3/H4/H6/H7/H9/H10 安装，H10 打开 PartialScreenshot |
| 七键基线（2026-08-28） | 重画/分享/编辑/保存/识别/翻译/截图底部单排同尺寸且不越界 |
| 竖屏右栏 | 八键顺序为关闭/截图/重画/分享/编辑/保存/识别/翻译；Xiaomi 13 已验证操作选区时八键全隐藏、有效选区静止时八键完整恢复；无选区双键、重画回落及原生关闭链仍列入完整手工回归；按钮保持 132×132px、间距 16px、8dp 基础边距加系统实际 Insets |
| 加载状态 | 识别/翻译运行时按钮文字应临时切换为白色旋转环；无文字结果显示“无”两秒且禁止重复点击，随后恢复原文字与点击能力；其他成功、失败或取消路径立即恢复；待本轮真机复核 |
| 矩形选框 | 原生 shape 属性保持 `rect`；UI hierarchy 中 `rg_shape`/三个形状按钮全部消失；实际拖拽显示矩形边框与八个原生控制点，右侧操作栏按三态显隐 |
| 选区教学 | 首次进入、重画、无效点按后均不显示中央循环教学动画；窗口淡入、真实框选和操作栏动画不受影响 |
| H3 四边磁吸 | 12dp 进入、18dp 释放；距左边约 20px 新建时左边贴到 0；上边框约 20px 时贴到 0；整框移开再靠近顶部时贴回 0，宽高保持不变 |
| 横屏底栏 | 方向分流和原七键横排 JVM 回归通过；当前 MIUI 拒绝 ADB 强制物理旋转，仍需人工旋转复核 |
| H11 截图键 | 控制器窗口快速透明且无退出动画；detach 后约 100ms 注入系统截图键；请求携带有效 `ScreenshotRequest`/Messenger；预览进入编辑器后 `ScreenshotAnimation` 移除；下一次外部 H10 仍生效 |
| 连续不同选区 | 935×805→OCR len 254；947×221→len 69，无旧缓存复用 |
| OCR | 原生 OCR 成功，结果复制，截图层关闭并清缓存 |
| 翻译 | OCR len 201，原生翻译卡成功显示，截图层关闭并清缓存 |
| 关闭路径 | 原生取消、返回键、OCR/翻译主动 dismiss 均清理会话 |
| 稳定性 | 无 `com.miui.screenshot` Java/native 崩溃 |

SnapperX 自身日志只记录尺寸和长度，不记录像素/OCR/译文。小米翻译服务自身可能在系统 logcat 输出它收到的文本，这属于系统组件行为，不是 SnapperX 日志；发布诊断时仍应避免收集或分享这类全量系统日志。
