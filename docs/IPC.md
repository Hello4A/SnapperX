# IPC 状态

当前 SnapperX 不传输截图 Bitmap，也没有 `:ipc` 模块。

H4/H7、OCR 和翻译调用都发生在 `com.miui.screenshot` 进程内。`CroppedRegionCache` 只保存一份缓存自有的不可变副本；每次动作再取得调用方独占快照。像素不会写入日志、磁盘、Intent 或普通 Binder。

早期 HardwareBuffer / SharedMemory / 临时文件搬图方案已随 13 模块架构一起否决。`docs/archive/` 和部分逆向文档中仍保留这条历史路线，仅用于溯源，不是实现要求。
