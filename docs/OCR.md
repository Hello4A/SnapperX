# OCR 当前实现

OCR 在 `com.miui.screenshot` 内复用小米原生能力：

1. 优先调用 profile 指定的 taiyi `ocr_ner` 客户端；
2. 结果为空或不可用时，fallback 到 `com.xiaomi.aicr.vision.IVisionService`；
3. OCR 键将结果复制到剪贴板并关闭截图层；翻译键把文本交给小米原生翻译卡；
4. 日志只记录状态和文字长度，不记录正文。

每个 OCR/翻译动作持有自己的 Bitmap 快照，并在协程 `finally` 中回收。缓存清理不会回收仍在使用的动作快照。

SnapperX 不内置 PP-OCR、ML Kit、ONNX Runtime 或 OpenCV，也不下载模型。相关内容是早期历史方案。
