# `:compatibility`

当前只提供进程内 `CircuitBreaker` 等兼容性基础类型。

- Hook 完整性失败累计 3 次后 latch；
- latch 后 `callbacksAllowed=false`，已安装 Hook 回调必须 no-op；
- 状态不写磁盘、不跨 `com.miui.screenshot` 进程；进程重启即新实例；
- 版本不匹配、Hook 点未解析和普通业务不可用不计数。

JVM 测试覆盖阈值、latch、reset、新实例以及 callback gate。旧 README 中的 descriptor 持久化缓存不是当前实现。
