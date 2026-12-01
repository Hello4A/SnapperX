# `:hook-api`

框架无关的 Hook 接缝，主源码不依赖 libxposed：

- `HookHost`：安装观察/注入/拦截回调，区分 `logError` 与计入熔断的 `reportHookFailure`；
- `HookPoints` / `HookMethod`：结构核验后的 Hook 描述；
- `CroppedRegionCache`：缓存自有不可变副本，并通过 `snapshot()` 返回调用方独占快照；
- adapter 与 ROM 环境契约。

缓存的 `put/snapshot/clear` 都在同一锁内。新图复制失败会回收并清空旧槽；`clear()` 不会回收已交给调用方的快照。

设备 instrumentation 测试位于 `src/androidTest`。测试 Runner 只存在于测试 APK，用于避免 Xiaomi 系统回收无前台组件的测试进程。
