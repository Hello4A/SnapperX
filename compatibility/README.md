# :compatibility

**职责**：让「兼容性」成为一等公民（DESIGN §40–41、§38–39）。缓存 Hook 解析结果、记录设备指纹、
在连续崩溃时自动熔断并恢复原生截图。**存到 device protected storage**，避免用户卡在「截图必崩」。

## 计划的关键类型（骨架，待实现）

- `DeviceProfile`：`Build.FINGERPRINT / SDK_INT / hyperOsVersion / screenshotVersionCode / systemUiVersionCode / resolverVersion`
- `HookCache`：解析出的 descriptor 持久化 + 校验；fingerprint/versionCode 变化 → invalidate → 重新 resolve
- `CircuitBreaker`：同一 boot session 连续 crash ≥3 → 禁用 interception，回落原生；写 protected storage

## 缓存流程

```
Package Load → 读 cache → verify → (无效则 DexKit) → 缓存 descriptor → 本进程复用
```

禁止每次截图都跑 DexKit。

参见 `docs/DESIGN.md` §38–41。
