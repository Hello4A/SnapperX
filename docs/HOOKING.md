# Hook 实现速查

入口 adapter 为 `HyperOsScreenshotAdapter`，按 schema-v2 catalog 选择 `HyperOs3Strategy` 或 `HyperOs4Strategy`。已收录 screenshot vc `10602018/30/34/36/10603037`；运行时用宿主 classloader 做结构核验，不在宿主加载 DexKit。未知补丁只有完整指纹唯一匹配时才采用结构别名。

| 代号 | 当前用途 |
|---|---|
| H3 | before 矩形监听器 `onTouch`，以临时 `MotionEvent` 坐标完成四边 12dp 吸附/18dp 释放；原监听器继续负责命中、绘制、尺寸约束和裁剪 |
| H4 | 观察小米裁剪结果并把不可变副本写入单槽缓存 |
| H6 | after ActionBar inflate，按稳定资源 id 注入“识别 / 翻译 / 截图”；竖屏用原生样式关闭代理组成右侧八键栏，代理点击委托原 `btn_cancel.performClick()`，视觉只镜像 `btn_save` 动画；无选区仅关闭/截图可见，选区操作时全隐藏；横屏保留左上角关闭和底部七键；识别/翻译运行时显示旋转加载环；隐藏形状栏并以原生回调固定矩形选框 |
| H7 | 捕获 partial controller、按当前选区实时裁剪、观察原生 dismiss |
| H9 | 给新键复用小米原生模糊样式 |
| H10 | before dispatcher，把 fullscreen message 路由到原生 partial case |
| H11 | 截图键快速隐藏并原生 dismiss partial，随后以系统截图键和单次旁路进入完整 native fullscreen 生命周期 |

H10 不 Hook Power/Volume KeyEvent。它只处理系统已经发送到 `TakeScreenshotService` 的消息；改写异常必须恢复原始 `Message.what`。

H11 不直接抓屏，也不静默保存。HyperOS 3 预检完整链路，修改控制器实际持有的窗口参数以关闭淡出残影，按小米原生 `c0(false) → C/D(controller)` 清理，并在 root detach 后发送 APK 自己使用的 `android.intent.action.CAPTURE_SCREENSHOT`。HyperOS 4 直接调用 `i1.w$a#i()`，由小米代码排除 partial 浮层、关闭窗口并发送同一截图广播。一次性限时标记仅旁路随后的首条 fullscreen 请求。

所有回调先检查进程内熔断 gate。Hook 安装、回调、反射裁剪、注入和 dismiss 调用链异常走 `reportHookFailure`；阈值 3 后当前截图进程内回调 no-op。版本/profile 不匹配或可选 Hook 点缺失不计数，直接保持原生。

修改后至少验证：profile 结构核验、H3 新建/单边/角点/整框移动及释放滞回、H10 两类 fullscreen 输入与其他消息不改写、H11 单次旁路复位、系统请求的 Messenger/URI/完成回调、预览进入编辑器后浮窗移除、连续不同选区、竖屏右侧纵栏与横屏底栏、实际相册原图、所有 dismiss 路径、OFF/ON 重启截图进程和无宿主崩溃。
