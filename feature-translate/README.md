# :feature-translate

**职责**：把选区/OCR 文本翻译并展示给用户。

## 核心决策（Xiaomi First — 用户明确要求）

> 默认**直接复用小米自带翻译**：既解决"翻译接口"，又解决"翻译如何显示"。

- **默认 = `XiaomiNativeTranslationProvider`（primary）**：把选区/图像交给 HyperOS 原生识屏翻译，
  复用其"识别 + 显示"。MVP **无需**自建 Translation Card / Overlay，**无需** API Key。
  真机已只读确认相关能力存在：`com.xiaomi.aiasst.vision`（AI 识屏/图片翻译，自带识别+显示，最可能落点）、
  `com.miui.contentcatcher`（系统识屏/传送门）、`com.miui.screenshot` 已持 `READ_SCREEN_RECOGNITION_PROVIDER`。
  **具体调用契约（Intent/AIDL/service、输入 Rect vs Bitmap、显示面）= Phase 0 待确认**，
  见 `docs/reverse-engineering/hyperos-3-a16-fuxi/native-translation.md`。
- **可选 fallback**（离线 / 跨 ROM / 用户自选引擎）：`EdgeTranslateProvider`（免密钥）、
  `DeepLProvider`、`OpenAICompatibleProvider`。这些配合自研 PP-OCRv6 + 自研 Card/Overlay 显示。
  参考实现：`优雅翻译.js`（Edge/OpenAI 兼容/DeepSeek，含批处理/缓存/并发限制）——**仅作参考，不复制其代码**。

## 计划的关键类型（骨架，待实现）

- `TranslationProvider`（interface）· `XiaomiNativeTranslationProvider`（primary）
- `EdgeTranslateProvider` / `DeepLProvider` / `OpenAICompatibleProvider`（fallback）
- `TranslationRouter`（按设置与可用性选 provider）· `TranslationResult`

参见 `docs/DESIGN.md` §22、§49，`docs/reverse-engineering/.../native-translation.md`。
