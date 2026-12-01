# `:app`

`:app` 同时承载两个互不依赖常驻状态的入口：

- `SnapperXModule` / `SnapperXCore`：在 `com.miui.screenshot` 内装配 HyperOS adapter，并实现 libxposed `HookHost`。
- `SnapperXApp` / `SettingsActivity`：MIUIx Compose 设置页，监听 libxposed service，通过 `getRemotePreferences("snapperx")` 读写 `hook_enabled`。

设置页进程不参与截图处理，也没有后台服务。service 未连接时开关禁用；旧本地同名键只迁移一次。写入使用后台线程和同步 `commit()`，失败时恢复最后确认值。

设置页使用 MIUIx 0.4.5 的 `Scaffold`、`TopAppBar`、`Card` 和 Preference 组件；“界面与显示”页提供系统/浅色/深色主题与 80%–110% 页面缩放。界面偏好保存在普通 App SharedPreferences `snapperx_ui`，不会进入 Hook 的 Remote Preferences。`defaultClassLoader` 仅在 API 29+ 访问；Hook 读取远程偏好失败时默认 ON。
