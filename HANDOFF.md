# 开发交接

从 [README](README.md)、[Agent 约束](AGENTS.md)、[当前设计](docs/DESIGN.md)、[任务清单](docs/TASKS.md)和[测试记录](docs/TESTING.md)开始。文档与源码冲突时，以源码、Git 和实际验证为准。

## 当前入口

- 项目有六个 Gradle 模块，截图功能运行在 `com.miui.screenshot` 进程内。
- 调用链为 `SnapperXModule → SnapperXCore → HyperOsScreenshotAdapter → HyperOs3Strategy / HyperOs4Strategy`。
- 主开关使用 libxposed Remote Preferences，UI 主题和缩放使用 App 私有偏好。
- 真机基线为 Xiaomi 13 / Android 16 / 截图组件 `10602018`。其他 profile 和试验状态见[适配矩阵](docs/reverse-engineering/hyperos-3-4-profile-matrix.md)。
- 1.0 的发布与签名方式见 [RELEASING.md](docs/RELEASING.md)。当前未提交内容必须通过 Git 检查，不沿用历史交接中的状态描述。

## 本机材料

`re-artifacts/apks/` 保存用于离线核验的系统 APK，`re-artifacts/` 其余目录保存拉取和反编译结果。`scratch/device-diagnostics/` 保存整理前工作区中的设备日志与截图。这些目录均被忽略。

## 历史记录

原交接全文已保留在 [docs/archive/HANDOFF-2026-09.md](docs/archive/HANDOFF-2026-09.md)，包括旧架构、试错过程和当时的真机结果。旧设计和参考材料见[归档索引](docs/archive/README.md)，不要据此恢复已否决的模块。
