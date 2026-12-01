# SnapperX Agent Guide

本项目是已有实现，不是新项目。修改前先读 `HANDOFF.md`、本文件、`docs/DESIGN.md`、`docs/TASKS.md`、`docs/TESTING.md`，再沿实际调用链检查源码和 Git 状态。HANDOFF 与源码冲突时，以源码、构建和 Git 为准。

遇到不确定问题，不猜测；先查官方文档、官方源码和相关 GitHub 仓库，再结合本项目版本与真机证据判断。

## 当前目标与架构

SnapperX 增强 `com.miui.screenshot` 的原生区域截图。当前架构是 6 模块 Thin Hook：所有功能都在截图宿主进程中复用小米现有能力，不启动 SnapperX 后台服务，不搬运 Bitmap 到 App 进程，不内置 OCR runtime。

| 模块 | 当前职责 |
|---|---|
| `app` | `SnapperXModule`、`SnapperXCore`、libxposed Remote Preferences 设置页 |
| `hook-api` | `HookHost`、`HookPoints`、`CroppedRegionCache` 等框架无关契约 |
| `hook-xiaomi` | HyperOS 3/4 adapter、直板机门禁与版本 profile |
| `feature-ocr` | 小米 taiyi / `IVisionService` OCR 客户端 |
| `feature-translate` | 小米原生翻译卡 launcher |
| `compatibility` | 进程内 `CircuitBreaker` |

已删除的 `ipc`、`core-session`、`ppocr-sdk`、`hook-bridge`、Pin/Annotation/Export 等模块属于历史设计。不要恢复 13 模块、Bitmap IPC、PP-OCR/ONNX/OpenCV 或重型设置控制台，除非用户明确批准新的架构决策。当前轻量 MIUIx Compose 设置页属于已有实现。

## 不可违反的约束

- 不 Hook 原始 `KEYCODE_POWER` / `KEYCODE_VOLUME_DOWN`；H10 只改写已进入小米 dispatcher 的截图消息。
- 不硬编码混淆类/方法到业务逻辑；使用 version-keyed profile，并在运行时结构核验。
- H3 磁吸只能变换传入小米矩形 `onTouch` 的临时 `MotionEvent` 坐标；不得接管选框对象、绘制、最小尺寸或裁剪。进入阈值 12dp、释放阈值 18dp。
- 所有 Hook 回调必须先检查熔断 gate；异常通过 `reportHookFailure` 计数并让原生方法继续。
- 版本不匹配、Hook 点未解析、无选区、无文字、服务/模型/翻译卡不可用和用户取消不是熔断错误。
- 熔断仅在当前 `com.miui.screenshot` 进程有效，阈值 3；不持久化、不提供设置页重置按钮。
- H10 改写失败必须先恢复原始 `Message.what`。
- H11 内部全屏请求只能一次性旁路本次 H10；HyperOS 3 点击“截图”必须先走原生 deactivate/dismiss，并确认区域窗口 detach 后再派发；HyperOS 4 复用控制器原生全屏回调。快速关闭修改控制器实际持有的窗口参数，失败时恢复参数或走延时回落。
- 缓存只持有自己的不可变 Bitmap 副本；动作读取独占快照并在 `finally` 回收。新请求、新控制器和所有 dismiss 路径都要清理会话。
- 不扩大 LSPosed scope，不替换系统 APK，不绕 `FLAG_SECURE`，不记录像素/OCR 正文/译文。
- 不因实现复杂而重写、删功能、做占位或假实现；优先在现有调用链增量修复。

## 主开关

设置页只能通过 `XposedService.getRemotePreferences("snapperx")` 读写 `hook_enabled`。`SnapperXApp` 监听 libxposed service；未连接时开关禁用并说明原因。旧 App SharedPreferences 中同名键只允许迁移一次，成功后删除。Hook 侧读取失败仍默认 ON，开关变化需重启 `com.miui.screenshot`。

## 验证命令

```powershell
$env:JAVA_HOME='C:\Android\jdk-17.0.20.1+1'
$env:Path="$env:JAVA_HOME\bin;C:\Android\gradle-8.13\bin;$env:Path"
gradle.bat lint test :app:assembleDebug :app:assembleRelease --no-configuration-cache
gradle.bat :hook-api:connectedDebugAndroidTest --no-configuration-cache
git diff --check
```

修改 Hook 后还要检查 ON/OFF、H3/H4/H6/H7/H9/H10/H11、进入/重画/无效点按后均不再出现选区教学动画、磁吸的新建/边框缩放/整框移动、竖屏右侧八键顺序与“无选区双键/操作中全隐藏/有效选区八键”状态、横屏左上角关闭与底部七键、OCR/翻译的文字→旋转环→文字状态及无文字时“无”两秒回落、连续不同选区、OCR、翻译卡、截图键相册原图、原生取消/返回/主动 dismiss 和 logcat。Kotlin daemon 在受限环境可能因用户目录访问失败后自动回退 in-process；以最终 Gradle 结果为准。

## 文档事实层级

当前事实优先级：源码与 Git → 本文件/`README.md`/`docs/DESIGN.md`/`docs/TASKS.md`/`docs/TESTING.md` → `HANDOFF.md` 导航 → `docs/archive/` 历史设计与参考材料。

文档入口为 `docs/README.md`，旧设计和原交接全文位于 `docs/archive/`。系统 APK/反编译材料集中在 `re-artifacts/`，设备日志/临时截图集中在 `scratch/`，发布签名只保存在本机 `.signing/` 与 `keystore.properties`；这些内容不得提交。
