# OCR

> 权威内容在 `DESIGN.md` §21、§26。本文件记录引擎与模型细节。

## 引擎抽象

```
OcrEngine.recognize(image): OcrResult   // OcrResult = text + 每行/词 Rect 几何
  ├─ PpOcrEngine          (primary, 基于 :ppocr-sdk = PP-OCRv6 small)
  └─ MLKitFallbackEngine  (fallback, 无模型/初始化失败时)
```

## 进程隔离（硬规则）

OCR 只在独立 `:ocr` 进程（`OcrWorkerService`，`android:process=":ocr"`）里跑。
ONNX/OpenCV native 崩溃只杀 `:ocr`，不波及主 UI，更不波及被 Hook 的系统进程。

## 模型分发（§26）

- 模型 `*.onnx` / `*.nb` **不入库**（见 `.gitignore`），**运行时下载**到 App 私有目录并校验哈希。
- 目录约定：`<app files>/models/ppocrv6/{det,rec}/`（待实现时定稿）。
- 无网/失败 → 提示并回落 ML Kit（若可用）。

## 基线来源

PaddleOCR 官方 Android 部署（ONNX Runtime + OpenCV，minSdk 26，含 PP-OCRv6_small）：
https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/inference_deployment/cross_platform/android_deployment.md
**不重写**其前/后处理（见 `:ppocr-sdk`）。

## 与翻译的关系

fallback 翻译 Provider 依赖本模块的 Rect 几何做显示对齐；默认的小米原生翻译**不经过**本模块（原生自带识别，见 `DESIGN.md` §22）。
