# :feature-ocr

**职责**：把选区图像（H4 裁剪产物 Bitmap）转成文本，供"OCR 识别"键与"OCR 翻译"键使用。

## 核心决策（Xiaomi First · 进程内直调小米原生 OCR）

> 默认且唯一引擎 = **小米原生 OCR（`IVisionService`）**。不内置 PP-OCR / ML Kit / ONNX / OpenCV。

**为什么进程内直调是安全的**：`com.miui.screenshot` 自身就在用这套 OCR（隐私打码功能 `VisionMosaicHandler` →
`VisionManager` → `IVisionService`），并已持有并授予 `READ_SCREEN_RECOGNITION_PROVIDER`。OCR 的重型 native
代码（ONNX/OpenCV）跑在 **`com.xiaomi.aicr` 这个独立进程**里——我们只是在宿主进程发一次 binder 调用，
`com.xiaomi.aicr` 里的 native 崩溃**不可能**杀掉我们所在的宿主。所以：

- **不需要**独立 `:ocr` 进程（旧方案的 `OcrWorkerService`、`android:process=":ocr"` 已删除）。
- **不需要** ONNX/OpenCV native 库（APK 不再有 ~227MB native runtime）。
- **不需要** `:ipc` 搬大 Bitmap——OCR 输入就在同进程（H4 Hook 缓存的裁剪 Bitmap），直接传引用。

## 已验证契约（RE-007，只读 JADX + 真机）

绑定目标（宿主内已存在这些类，用反射即可，无需自带 AIDL stub）：

- Service：`ComponentName("com.xiaomi.aicr", "com.xiaomi.aicr.access.AiCrCoreService")`（`ManagerBase` 里的绑定方式）
- 接口：`com.xiaomi.aicr.plugin.IVisionService`
  - `int setImage(Bitmap)`（TRANSACTION 1）
  - `OCRRes.OCRResult doOCRRecognize(int)`（TRANSACTION 4）→ 结构化文本
- 结果：`com.xiaomi.aicr.vision.ocr.OCRRes.OCRResult` → `OCRLine.line_text` / `OCRChar.char_text` /
  `Location.box[]`+`poly[]`（几何）/ confidence / `OCREntity`（phone/email/url 等）

## 关键类型

- `OcrText`（data class）：整段文本 + 每行 `{text, box}` 几何。
- `XiaomiVisionOcr`（in-process client）：`suspend fun recognize(bitmap): OcrText?`——绑定 `AiCrCoreService`，
  反射调用 `setImage`→`doOCRRecognize`，把 `OCRResult` 映射成 `OcrText`。失败返回 `null`（键 no-op，原生不受影响）。

## 硬规则

- 绝不把用户像素 / OCR 文本写日志（AGENTS.md 红线）。
- OCR 失败必须优雅 no-op：原生截图与其它键照常工作。

参见 `docs/OCR.md`、`docs/reverse-engineering/hyperos-3-a16-fuxi/hook-candidates.md`（`IVisionService` 契约）。
