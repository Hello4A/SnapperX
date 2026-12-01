# `:feature-translate`

`NativeTranslateLauncher` 把已经 OCR 得到的文本交给小米原生翻译词典卡：

- action：`miui.intent.action.IntentAiTranslateServiceActivity`；
- component：`com.xiaomi.aiasst.vision/.intent.IntentAiTranslateServiceActivity`；
- launcher 只返回能否成功启动；不可用时保持截图层和原生能力不受影响。

本模块不做网络请求、不自绘翻译卡，也没有 Edge/DeepL/OpenAI Provider。翻译正文不由 SnapperX 写入日志。
