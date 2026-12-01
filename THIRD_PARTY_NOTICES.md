# Third-Party Notices

SnapperX 本体采用 **Apache-2.0**。本文件记录参考/集成的第三方项目及其许可证义务。
**在开发阶段持续维护本文件，不要等发布前再补。**

## 当前直接集成（需保留 LICENSE / NOTICE）

| 组件 | 许可证 | 义务与注意 |
|---|---|---|
| libxposed api / service | Apache-2.0 | 可自由使用 |
| Kotlin / kotlinx.coroutines / AndroidX | Apache-2.0 (等) | 常规保留 |
| compose-miuix-ui / MIUIx 0.4.5 | Apache-2.0 | App 设置页直接集成；保留许可证与上游归属 |
| Timber | Apache-2.0 | 常规保留 |

## 历史或未接线坐标

PaddleOCR、ONNX Runtime、OpenCV、DexKit、PhotoEditor、OkHttp、Retrofit 等曾出现在早期方案或版本目录中，但当前 6 模块生产依赖没有接线或打包它们。若未来重新引入，必须在实际接线时重新核对版本与许可证，不能把旧表当成批准。

## 仅参考思路（**不复制代码**，因许可证传染）

| 项目 | 许可证 | 处理方式 |
|---|---|---|
| HyperCeiler | AGPL-3.x | **只参考** `com.miui.screenshot` 作用域划分与兼容思路；本项目 Apache-2.0，**禁止**复制其实现 |
| DisableFlagSecure (Enable Screenshot) | GPL-3.0 | **只参考** Hook 策略与进程边界；**禁止**复制代码（否则本项目须转 GPL） |
| overlay-translator | Apache-2.0 | 可参考 OCR/翻译架构；若复制代码保留 Apache 声明 |
| Floating Ghost Image | MIT | Pin overlay 思路参考 |
| screen-trans | (以仓库为准) | overlay lifecycle 参考 |
| 优雅翻译.js (userscript) | MIT | 翻译 Provider（Edge/OpenAI/DeepSeek 端点、批处理/缓存）思路参考；作为 fallback provider 时保留出处 |

## 说明

- 由于本项目为 **Apache-2.0**，任何 GPL/AGPL 项目一律「参考不复制」。若确需复用其代码，
  必须先重新评估整体许可证策略（见 `docs/DESIGN.md` 许可证一节）。
- 小米私有 API（`com.miui.screenshot` / `com.xiaomi.aiasst.vision` / `com.miui.contentcatcher` 等）
  通过运行时 Hook / IPC 调用，不分发其二进制，不反编译分发其源码。
