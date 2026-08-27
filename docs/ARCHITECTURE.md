# 架构 ARCHITECTURE

> 权威内容在 `DESIGN.md` Part B（§10–§16）与 Part F（§48–§55）。本文件只做导览与不变量。

## 一图流

```
com.miui.screenshot (被 Hook, 薄)  ──IPC(图像句柄)──▶  io.github.snapperx (App, 厚)
        │ 失败/熔断                                        │  ├─ 主进程: Session / Pin / 翻译路由 / 设置
        ▼                                                 │  └─ :ocr 进程: PP-OCRv6 (native 隔离)
   小米原生保存 (逃生通道)                                    └─ 翻译默认 → 小米原生识屏 (aiasst.vision 等)
```

## 分层（详见 §11）

Hook 层 → IPC 层 → 会话层 → 功能层 → 应用层 + 兼容层。

## 架构不变量（Invariants，违反即 bug）

1. Hook 层任何路径失败 → 静默放行原生（§13、§70）。
2. 系统进程内不跑 OCR/网络（§5.3）；重活只在 App 进程 / `:ocr` 进程。
3. 大图像只走 HardwareBuffer/SharedMemory/临时文件，绝不走普通 Binder（§46）。
4. 依赖方向单向：`app → features/hook`，`features → core-session/ipc`，`hook-* → hook-api`；无反向（§54）。
5. scope 最小：出厂只含 `com.miui.screenshot`（§16）。

## 模块地图

见 `DESIGN.md` §48 表 与根 `AGENTS.md`。
