# Hook 设计 HOOKING

> 权威内容在 `DESIGN.md` Part D（§30–§44）。本文件是实现者速查。

## 适配器契约（`:hook-api`）

```
ScreenshotHookAdapter
  canHandle(env: RomEnvironment): Boolean      // 认 ROM×版本
  resolve(classLoader): HookPoints             // DexKit 只扫描不 Hook
  install(points: HookPoints)                  // 经 :hook-bridge 注入，含 try/catch 回落
```

一个 ROM×大版本 = 一个 Adapter。首个：`HyperOS3Android16Adapter`（绑定 `com.miui.screenshot` 10602018）。

## Hook 点优先级（§40）

| 代号 | 位置 | 价值 | 首发策略 |
|---|---|---|---|
| H1 | 请求路由 Full→Partial | 中 | 观察不改 |
| H2 | 区域会话入口 | 中 | 观察不改 |
| H3 | 选区确认 | 中高 | 取 Rect/形状 |
| **H4** | **裁剪结果** | **最高** | **主落点，接管其后分发** |
| H5 | 保存 | 中 | 落盘前插入导出 |

## 硬规则

- ❌ 原始 KeyEvent（Power/Volume） ❌ 绕过 FLAG_SECURE ❌ 系统进程内 OCR/网络
- ✅ 失败静默放行原生 ✅ 3 崩溃/boot 熔断（§70） ✅ scope 最小

## DexKit 使用（§31）

只做类/方法**解析**，不改其源码；按 versionCode 缓存解析结果；LGPL-3.0，仅依赖方式引入。

## 落地顺序

见 `TASKS.md` HOOK-001（H4 观察落点）→ HOOK-002（搬出到 App 进程）。逆向问题清单见 `DESIGN.md` §43。
