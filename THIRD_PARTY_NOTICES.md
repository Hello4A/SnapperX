# Third-Party Notices

SnapperX 本体采用 **Apache-2.0**。本文件记录参考/集成的第三方项目及其许可证义务。
**在开发阶段持续维护本文件，不要等发布前再补。**

## 直接集成（需保留 LICENSE / NOTICE）

| 组件 | 许可证 | 义务与注意 |
|---|---|---|
| PaddleOCR / ppocr-android (PP-OCRv6) | Apache-2.0 | 保留 NOTICE/LICENSE；随 APK 或下载分发模型时附带来源说明 |
| ONNX Runtime (onnxruntime-android) | MIT | 保留版权声明 |
| OpenCV | Apache-2.0 | 保留 NOTICE；若使用预编译 AAR 注意其打包声明 |
| DexKit | Apache-2.0（`Core/` 为 **LGPL-3.0**） | Core 为 LGPL：动态链接使用即可，**不要静态改写 Core 源码并闭源**；保留声明 |
| libxposed api / service | Apache-2.0 | 可自由使用 |
| compose-miuix-ui (Miuix) | Apache-2.0 | 仅用于 Settings UI；API 实验性，不绑定 Hook 关键路径 |
| PhotoEditor | MIT | 若直接引入组件，保留 MIT 声明 |
| Timber / OkHttp / Retrofit / kotlinx.* / AndroidX | Apache-2.0 (等) | 常规保留 |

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
