# :app

**职责**：三合一容器 ——
1. **LSPosed 模块宿主**：声明现代 libxposed 元数据（`META-INF/xposed/*`），入口 `SnapperXModule`。
2. **Settings / 控制台 App**：Compose（Miuix 风格）设置界面：开关拦截、选引擎、看兼容状态、看熔断日志。
3. **装配层**：把 hook / session / features 组装起来，注入依赖。

## Xposed 元数据（`src/main/resources/META-INF/xposed/`）

- `module.prop` —— 模块 id / 名称 / 描述 / 作用域说明 / minVersion。
- `scope.list` —— **首发只含 `com.miui.screenshot`**。`system` / `com.android.systemui` 以注释保留，
  待 Phase 0 证明确需再放开（最小作用域原则，见 `docs/HOOKING.md`）。
- `java_init.list` —— 入口类 `io.github.snapperx.hook.SnapperXModule`。

## 进程模型

- Xposed 入口在**被 Hook 的宿主进程**（`com.miui.screenshot`）里被加载，只做**薄** Hook：
  抓选区/裁剪结果 → 经 `:hook-bridge` + `:ipc` 抛给我们**自己的应用进程**做重活。
- OCR 在独立 `:ocr` 进程（见 `:feature-ocr`）。
- **系统进程内禁跑 OCR/网络；大 Bitmap 禁走普通 Binder；Hook 失败必回落原生截图。**

## 关键类型（骨架，待实现）

- `SnapperXModule`（`io.github.libxposed.api.XposedModule` 子类；fail-safe：任何异常都放行原生）
- `SettingsActivity` + Compose 屏 · `SnapperXApp`（Application，装配 + Timber 初始化）

## 构建前置（本机无工具链）

需 JDK 17+ 与 Android SDK（compileSdk 36）。首个真机验证前，`libs.versions.toml` 所有版本为**未核实**。

参见 `AGENTS.md`、`docs/DESIGN.md` §52–55、`docs/HOOKING.md`。
