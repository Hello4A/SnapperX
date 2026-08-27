# 原生翻译 / 识屏 对接 · hyperos-3-a16-fuxi（JADX 回填 · RE-005）

> 支撑 DESIGN §22（翻译默认走小米原生）。记录**已确认事实**与结论。
> 名称来自 JADX 1.5.1（`re-artifacts/jadx-out/aiasst/`）+ AndroidManifest，`com.xiaomi.aiasst.vision` vc `540120420` / vn `5.12.4.20`。
> **只读采集包/组件元数据 + 反编译结构，不触发、不截取任何屏幕内容。**

## ⚠ 关键结论（修正原假设）

**原生翻译 SDK 只吃「文本 + 音频」，不吃图像/选区。** `ITranslateSdkInterface` 无任何 `Bitmap`/`Uri`/`Rect` 图像输入方法；识别结果回 `AiTranslateResult`。真正的"图片/屏幕翻译"由 `AiTranslateService`（`foregroundServiceType="mediaProjection"`）**自己内部走 MediaProjection 抓屏 + 自绘悬浮卡显示**，不接受外部传入的裁剪产物。

→ **SnapperX 不能把 H4 裁好的选区 Bitmap 交给原生做图像翻译。** 可行路径二选一：
1. **文本路**（推荐，可控）：SnapperX 自行 OCR 选区（`:ocr` PP-OCRv6）→ 经 `ITranslateSdkInterface.startTextTranslate(...)` 把**文本**交原生翻译引擎 → `onTextTranslateResult(AiTranslateResult)` 拿译文 → 用**我们自己的** Card 显示。复用原生"翻译引擎"，但不复用其显示面。
2. **整屏路**（零控制）：拉起 `AiTranslateService`/`AITranslateDetailsActivity`，让原生自己 MediaProjection 抓屏+显示 —— 但这样**丢失选区语义**（它翻整屏，不是我们的选区），且需用户额外授权 MediaProjection。仅作"整屏翻译"快捷入口，非选区翻译方案。

## 六问结论

1. **调起方式**：
   - AIDL service：`sdk.TranslateSdkService`（exported，`permission="xiaomi.permission.aivision.MI_AI_TRANSLATE"`，`process=":tss"`，action `...ACTION_TRANSLATE_SDK_SERVICE`）→ 绑定得 `sdk.ITranslateSdkInterface`。
   - Intent 中枢：`intent.IntentAiTranslateServiceActivity`（exported，action `miui.intent.action.IntentAiTranslateServiceActivity`）。
   - 屏幕翻译服务：`control.translation.AiTranslateService`（exported，`foregroundServiceType="mediaProjection"`，actions `...AiTranslateService` / `...ACTION_TRANSLATION_SERVICE`）。
   - 结果显示面：`ui.translationfloatingcard.details.AITranslateDetailsActivity`（exported，perm `MI_AI_TRANSLATE`，action `miui.intent.action.AITranslateDetailsActivity`）。
2. **输入契约**：`ITranslateSdkInterface` 关键方法——
   - `startTextTranslate(int, String, String, String)`（+1: `int,int,String,String,String`；+2: 末加 `boolean`）← **文本输入**
   - `startRecognize(int,int,int,int,String,String,boolean,boolean,boolean)`（+1/+2 变体）← **音频/流识别**
   - `postData(byte[], boolean, String)` ← 音频 PCM 字节流（非图像）
   - `startTts(...)`、`stopRecognize(String)`、`setCallback(ITranslateSdkCallback)`、`checkIfCtaAllowed()`、`requestCtaAccredit()`、`doFunc(int,String)`、`getCapabilities(int)`、`isFuncEnabled(int)`、`getProtocolVersion()`、`release()`
   - **无 `Bitmap`/`Uri`/`Rect`/图像 `byte[]` 方法** → 契约 = 文本 + 音频，非图像。
3. **能否传入我们裁好的选区（H4）**：**否。** 无图像入口。必须自行 OCR 成文本再走 `startTextTranslate`。
4. **显示面**：`ui.translationfloatingcard...AITranslateDetailsActivity` = 原生悬浮结果卡（自绘）。走 `startTextTranslate` + 自有 Card 时**不复用**它；走整屏 `AiTranslateService` 时它自绘。回调侧 `ITranslateSdkCallback.onTextTranslateResult(AiTranslateResult)` / `onRecognizeResult(AiTranslateResult)` 供我们自渲染。
5. **回落**：CTA 未授权 → `onShowCtaDialog`/`onCtaResult(boolean)`；`onError`/`onInterrupt` → 优雅切第三方 Provider（Edge/DeepL/OpenAI，DESIGN §22）。原生服务不可用（关闭/无网/CTA 拒绝）即回落。
6. **权限/可见性**：调用方需 `xiaomi.permission.aivision.MI_AI_TRANSLATE`（signature/privileged 级，普通 App 大概率拿不到 → 可能只能走 Intent 拉起而非直接 bindService）。`com.xiaomi.aiasst.vision` 的 **`<queries>` 块为空**；反向——**我们的** App 若要 `bindService`/`resolve` 它，需在**自己**的 manifest 声明 `<queries><package android:name="com.xiaomi.aiasst.vision"/></queries>`。

## AIDL 契约（结构）

```
sdk/ITranslateSdkInterface.aidl   (Stub + TranslateSdkNativeProxy)
  文本:  startTextTranslate(int,String,String,String) [+1,+2]
  音频:  startRecognize(int×4,String,String,bool×3) [+1,+2]; postData(byte[],boolean,String); stopRecognize(String)
  TTS:   startTts(...) [+1,+2]
  控制:  setCallback(ITranslateSdkCallback); checkIfCtaAllowed; requestCtaAccredit;
         doFunc(int,String); getCapabilities(int); isFuncEnabled(int); getProtocolVersion; release
sdk/ITranslateSdkCallback.aidl
  onTextTranslateResult(AiTranslateResult); onRecognizeResult(AiTranslateResult);
  onRecognizeStart/Stop; onError; onEvent; onInterrupt;
  onCtaResult(boolean); onShowCtaDialog;
  onTtsData(byte[],String); onTtsStart/Speak/Finish
```

`startTextTranslate` 调用点（App 自身内部）：`TranslateProcessor.java`、`TranslateEnginePresenter.java`、`sdk/TranslateSdkNative.java`（供本包 RE 参考，非我们的 API）。

## 导出组件速查（AndroidManifest）

| 组件 | exported | 关键属性 | 角色 |
|---|---|---|---|
| `AiVisionService` | ✓ | action `...AiVisionService` | 视觉总入口 |
| `control.translation.AiTranslateService` | ✓ | `fgsType=mediaProjection`；action `...AiTranslateService`/`ACTION_TRANSLATION_SERVICE` | 整屏翻译（内部自抓屏） |
| `sdk.TranslateSdkService` | ✓ | perm `MI_AI_TRANSLATE`；`process=:tss`；action `ACTION_TRANSLATE_SDK_SERVICE` | AIDL 文本/音频翻译 SDK |
| `intent.IntentAiTranslateServiceActivity` | ✓ | action `miui.intent.action.IntentAiTranslateServiceActivity` | Intent 中枢 |
| `ui.translationfloatingcard.details.AITranslateDetailsActivity` | ✓ | perm `MI_AI_TRANSLATE`；action `miui.intent.action.AITranslateDetailsActivity` | 悬浮结果卡（显示面） |
| `ui.translation.srceentranslate.ScreenTranslateSplitActivity` | ✗ | — | 内部分屏翻译 |

- 声明权限：`com.xiaomi.voiceassist.TRANSLATION`；`<queries>` 空。
- 结合 `com.miui.screenshot` 持 `READ_SCREEN_RECOGNITION_PROVIDER` —— 该权限打通的是"截图→识屏"系统管线，但**图像翻译入口仍是 mediaProjection 自抓屏**，不接受外部选区。

## 对 `XiaomiNativeTranslationProvider` 的实现指引

- **默认实现 = 文本路**：依赖 `feature-ocr` 先出文本 → 尝试原生 `startTextTranslate`（需能拿到 SDK 绑定/权限；拿不到则）→ 回落第三方 Provider。
- 显示统一用 SnapperX 自有 Card（DESIGN §22/§23），**不依赖**原生悬浮卡（跨版本/权限风险高）。
- 待 RE-004/真机验证：普通第三方 App 能否 `bindService(TranslateSdkService)`（`MI_AI_TRANSLATE` 是否可获）；若否 → 文本翻译直接走第三方 Provider，原生仅作"整屏翻译"Intent 快捷入口。

---

## RE-007 · 已验证 MVP 契约（2026-08-27，取代 RE-005 的路线结论）

> RE-005 的**事实**仍成立（原生翻译 SDK 只吃文本/音频、图像翻译内部自走 MediaProjection）。但 MVP **路线已换**：不再"自研 PP-OCR + `startTextTranslate` + 自绘 Card"，改为**进程内复用小米原生 OCR** 出文本 + **拉起原生翻译词典卡**显示。两条都在 `com.miui.screenshot` 宿主进程内直调/直拉，无独立进程、无自带 native OCR、无 IPC 搬图。

### 甲 · OCR = 小米原生 `IVisionService`（进程内，已验证契约）
- 宿主 `com.miui.screenshot` 自身就用这套（隐私打码 `VisionMosaicHandler`），并已持有并授予 `READ_SCREEN_RECOGNITION_PROVIDER`。
- 握手（全程反射宿主自带类，无需自带 AIDL stub）：
  1. `new com.xiaomi.aicr.vision.VisionManager(Context)` —— 构造函数内部即 `startForegroundService` + `bindService(ComponentName("com.xiaomi.aicr","com.xiaomi.aicr.access.AiCrCoreService"))`。
  2. `onServiceConnected` → `IAiCrCoreService.Stub.asInterface` → `getPluginBinder(callback, tag, "com.xiaomi.aicr.plugin.IVisionService", "V0", bundle)` → `IVisionService.Stub.asInterface` 存入**私有字段 `mService`**。
  3. `waitForConnection(long)`（public，**拒绝主线程**）阻塞到连上；反射取 `mService`。
  4. `int setImage(Bitmap)`（TX 1）→ `imageId`；`OCRRes.OCRResult doOCRRecognize(int)`（TX 4）→ 读**公有字段 `total_text`**（整段文本）。
  5. `finally` `releaseConnect()`。
- **安全性**：重型 native（ONNX/OpenCV）跑在**独立进程 `com.xiaomi.aicr`**，我们只发 binder 调用——那边 native 崩溃**杀不到**宿主。故进程内直调安全，无需 `:ocr` 工作进程。
- **落地**：`feature-ocr/XiaomiVisionOcr.recognize(ctx, bitmap): OcrText?`（`Dispatchers.IO`，全 fail-safe，失败返回 `null`）。
- **首用注意**：`mService` 可能为 null / `setImage` 返回负值 = 插件模型首次下载中 → 返回 null，键 no-op，稍后重试。

### 乙 · 翻译 = 拉起原生翻译词典卡（已真机验证，用户确认 + 交叉核对 `control/translation/b.java`）
- 目标：`com.xiaomi.aiasst.vision` / `.intent.IntentAiTranslateServiceActivity`（**exported，无权限**）
- Action：`miui.intent.action.IntentAiTranslateServiceActivity` + `category DEFAULT` + `FLAG_ACTIVITY_NEW_TASK`
- Extras（**已验证键**）：

  | key | value | 作用（源码位） |
  |---|---|---|
  | `from` | `"contentextension"` | 过 `control/translation/d.java:140` 的 from 门禁 |
  | `function` | `"snapperX"` | 调用方标识（自定义） |
  | `floatingWindowType` | `"startDictionaryTranslationWindow"` | `b.java:1187 case` → 派发到 `b.w0()` |
  | `text` | `<待译文本>` | `w0()` 读 `FuncParams.KEY_TEXT` |
  | `sourceLang` | `""`（自动检测） | `w0()` 读 `sourceLang` |
  | `destLang` | `""`（默认目标语） | `w0()` 读 `FuncParams.KEY_DEST_LANG` |

- 派发链：`d.java` from 门禁 → `b.java:1187 "startDictionaryTranslationWindow"` → `b.w0()` 读 `text/sourceLang/destLang` → `f6313e.v0(src,dst,text)` **显示悬浮词典翻译卡**。
- **落地**：`feature-translate/NativeTranslateLauncher.translate(ctx, text, sourceLang="", destLang=""): Boolean`（fail-safe，Activity 缺失/被拒返回 false）。
- **回落**：目标 Activity 不存在或 ROM 改键 = 按 hook-miss 处理（log + 键 no-op），原生截图/OCR 结果不受影响。

### 与 RE-005 的关系
- RE-005 结论"SDK 无图像入口、图像翻译内部自走 MediaProjection"仍**正确**——正因如此我们不给原生喂裁剪 Bitmap，而是**自己（用原生 OCR）先出文本**，再把**文本**交原生翻译卡显示。
- RE-005 建议的"自绘 Card"在 MVP **不采用**（原生词典卡已够用、零维护）；第三方 Provider（Edge/DeepL/OpenAI）保留为**未来跨 ROM fallback**，非 MVP 路径。
