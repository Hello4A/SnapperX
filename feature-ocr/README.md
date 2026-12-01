# `:feature-ocr`

在 `com.miui.screenshot` 进程内复用小米 OCR：

- `XiaomiTaiyiOcr` 优先调用 profile 指定的 taiyi `ocr_ner` 客户端；
- `XiaomiVisionOcr` fallback 到 `com.xiaomi.aicr.vision.IVisionService`；
- 输入是调用方独占 Bitmap 快照，生命周期由 adapter 在 `finally` 回收；
- 日志只记录支持状态、耗时和文字长度。

本模块不包含 PP-OCR、ML Kit、ONNX Runtime、OpenCV、模型下载或独立 `:ocr` 进程。系统 OCR 服务自己的内部实现不属于 SnapperX 打包内容。
