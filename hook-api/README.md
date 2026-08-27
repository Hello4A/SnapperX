# :hook-api

**职责**：定义 Hook 层与适配层之间的**纯接口契约**。不含任何小米私有类引用、任何 Xposed 依赖、任何 UI。
这样 `hook-xiaomi` 的多版本适配、`hook-bridge` 的桥接、以及未来 `AospFallbackAdapter` 都编译到同一组抽象上。

## 计划的关键类型（骨架，待实现）

```kotlin
interface ScreenshotHookAdapter {
    fun canHandle(env: RomEnvironment): Boolean
    fun resolve(classLoader: ClassLoader): HookPoints
    fun install(points: HookPoints)
}

data class RomEnvironment(
    val fingerprint: String,
    val sdkInt: Int,
    val hyperOsVersion: String?,     // e.g. "OS3.0"
    val screenshotVersionCode: Long, // com.miui.screenshot
    val systemUiVersionCode: Long,
)

data class HookPoints(
    val screenshotDispatcher: Executable?,
    val fullScreenshotEntry: Executable?,
    val partialScreenshotEntry: Executable?,
    val partialController: Class<*>?,
    val selectionChanged: Executable?,
    val selectionConfirmed: Executable?,
    val cropResult: Executable?,     // ★ 最值钱的 Hook 点
    val saveMethod: Executable?,
    val toolbarBuilder: Executable?,
)
```

## 设计约束

- 接口不得泄漏具体反射签名到调用方之外；解析结果通过 `HookPoints` 统一承载。
- 任何 `Executable?` 为 null 表示「该 Hook 点在当前 ROM 未解析成功」→ 调用方须据此降级（禁用该 hook，保留原生截图）。

参见 `docs/HOOKING.md`、`docs/DESIGN.md` §9–10。
