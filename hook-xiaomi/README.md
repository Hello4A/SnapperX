# `:hook-xiaomi`

HyperOS 3 / HyperOS 4 的 profile 驱动 adapter：

- H3：在小米矩形 `onTouch` 原方法之前复制并变换触点坐标，四边 12dp 进入磁吸、18dp 释放；支持新建、八个缩放把手和整框移动，原方法始终继续执行；
- H4：观察裁剪结果并更新缓存；
- H6：在小米原生 ActionBar 注入“识别 / 翻译 / 截图”；竖屏使用原生样式“关闭”代理与其余七键组成右侧栏，点击仍委托原 `btn_cancel.performClick()` 进入小米关闭链。代理与截图共同镜像 `btn_save` 动画，原 `btn_cancel` 留在顶部层级供小米绑定监听但不参与绘制，避免两套 Folme 同时写动画属性；顺序为“关闭 / 截图 / 重画 / 分享 / 编辑 / 保存 / 识别 / 翻译”，无选区时仅关闭/截图可见、操作时全隐藏、有效选区静止时八键显示；横屏保留左上角关闭和底部七键；识别/翻译运行时文字切换为白色旋转加载环，无文字结果显示“无”两秒后恢复；安全高度不足时事务式恢复并回退横排；
- H6 同一绑定链隐藏原生 `rg_shape`，并在原生监听器就绪后通过 `RadioGroup.check(rbtn_rect)` 固定使用小米矩形选框；不自行构造选框或裁剪对象；
- H6 同一绑定链抑制独立的 `lottie_ellipse` 循环选区教学层；以透明防闪和当前根 View 的 pre-draw 可见性守卫抵抗首次进入、重画及无效手势后的原生重启，不隐藏或替换真正的 `partial_screenshot_selector`；
- H7：捕获 controller、实时推导选区和监听原生 dismiss；
- H9：复用小米原生模糊样式；
- H10：把 fullscreen 请求改写到原生 partial dispatcher。
- H11：HyperOS 3 原生关闭 partial 后发送小米 capture broadcast；HyperOS 4 调用 `i1.w$a#i()` 原生回调；两者都只旁路一次 H10。

混淆符号来自 `snapperx/profiles.index` 所列 schema-v2 profile。精确 versionCode 优先；未知补丁必须在同一系统家族内完整且唯一地匹配关键方法、构造器和资源指纹，否则零 Hook、保持原生。

新截图请求、新 controller 和所有 dismiss 路径都会清理上一会话。OCR/翻译优先使用 H7 实时裁剪，H4 缓存仅作兜底。H10 异常会先恢复原始 `Message.what` 再报告 Hook 完整性失败。

H11 会修改控制器实际持有的窗口参数（全透明、无退出动画），再沿原生 `deactivate + dismiss` 清理；root detach 后注入 `KEYCODE_SCREENSHOT`，由系统 `ScreenshotHelper` 重新绑定小米服务并提供 `replyTo`/完成握手。一次性限时标记只旁路随后的首条 fullscreen 请求；快速参数不可解析时使用 700ms 保守回落，不直接抓屏、不重试失败请求。

`HookDecisions.kt` 保存可在 JVM 上验证的 H3 磁吸状态机、竖屏常驻双键显隐状态、H10/H11 决策、横排几何、竖排安全区定位、profile 和类型归一逻辑。
