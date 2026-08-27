# 跨进程传输 IPC

> 权威内容在 `DESIGN.md` §46–§47。本文件是 `:ipc` 模块速查。

## 铁律

**绝不**把大 Bitmap 作为普通 Binder 事务参数（`TransactionTooLargeException` / 泄露 / 慢）。

## 图像传输优先级

```
HardwareBuffer   >   SharedMemory (ashmem)   >   临时文件(fd/路径, 用后即删)
   (零拷贝首选)          (次选)                    (兜底; 只写 App 私有目录)
```

- 控制消息（小、结构化）→ 普通 AIDL/Binder。
- 图像（大）→ 上面三选一，传 **句柄**，不传像素数组。

## 生命周期

每个 handle 有明确 owner 与释放时机；App 进程消费完**立即释放**，避免 GraphicBuffer 泄露（§47）。

## 参与进程

`com.miui.screenshot`（Hook 端，生产者）→ `io.github.snapperx` 主进程（消费者）→ 视需要再转 `:ocr` 进程。

## 计划类型（骨架）

- AIDL：`ISnapperXImageChannel`（send handle + metadata）
- `ImageHandle`（buffer 类型标记 + 尺寸 + 释放回调）
- 传输失败 → 上抛，Hook 端据 §13 回落原生。
