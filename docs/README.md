# 文档

用户安装和功能说明见[项目 README](../README.md)。开发时先读当前设计和测试清单，再检查对应模块的源码。

| 文档 | 用途 |
|---|---|
| [DESIGN.md](DESIGN.md) | 当前产品边界、开关、缓存、Hook 与失败处理 |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 六模块与进程调用链 |
| [HOOKING.md](HOOKING.md) | Hook 约束和作用域 |
| [OCR.md](OCR.md) | 系统 OCR 与翻译调用 |
| [IPC.md](IPC.md) | 进程边界和已弃用的跨进程搬图方案 |
| [TASKS.md](TASKS.md) | 已完成事项和待补回归 |
| [TESTING.md](TESTING.md) | 工具链、自动化与历史真机记录 |
| [RELEASING.md](RELEASING.md) | 版本、签名和发行流程 |
| [1.0 发行说明](releases/v1.0.md) | 首次发行的功能、兼容范围与构建结果 |
| [适配矩阵](reverse-engineering/hyperos-3-4-profile-matrix.md) | 系统 APK 版本、哈希和 profile 证据 |
| [fuxi 逆向笔记](reverse-engineering/hyperos-3-a16-fuxi/) | 早期真机基线与调用链 |
| [逆向脚本](../scripts/re/README.md) | 设备信息和离线校验命令 |

历史方案与交接全文放在 [archive/](archive/README.md)。其中的 13 模块、内置 OCR、Bitmap IPC 等内容不代表当前实现。
