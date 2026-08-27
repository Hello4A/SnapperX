# 逆向基线 · hyperos-3-a16-fuxi

> 真机只读采集（`scripts/re/device-facts.sh`），2026-08。**只含版本/包元数据，无任何用户内容。**
> DB key：`hyperos3_a16_fuxi` · 目标 Adapter：`HyperOS3Android16Adapter`。

## 设备

| 项 | 值 |
|---|---|
| codename | `fuxi` |
| model | `2211133C`（Xiaomi 13） |
| serial | `3313dc5e` |
| fingerprint | `Xiaomi/fuxi/fuxi:16/BP2A.250605.031.A3/OS3.0.307.0.WMCCNXM:user/release-keys` |
| Android | 16（API 36） |
| HyperOS | OS3.0（`ro.mi.os.version.code=3`，内部 `V816`） |
| Root | `adb shell` 下 `su` 不在 PATH（不影响只读提取；base.apk 可直接 `adb pull`） |

## 目标包 `com.miui.screenshot`（首要 Hook 目标）

| 项 | 值 |
|---|---|
| versionName | `RELEASE-1.6.2.18-04101847` |
| **versionCode** | **`10602018`** ← Adapter 绑定值 |
| minSdk / targetSdk | 34 / 35 |
| APK | `/data/app/~~2vPlD5NZYh…/com.miui.screenshot-…/base.apk`（单包，无 split） |

## 相关系统包

| 包 | versionCode / name | 角色 |
|---|---|---|
| `com.android.systemui` | `202501210` / `16.03.251211.r`（minSdk/targetSdk 36） | 截图请求源（经 Messenger 投递到 `com.miui.screenshot`）；但裁剪/保存不在此进程 → scope **无需**放开（§43 Q11） |
| `com.xiaomi.aiasst.vision` | **`540120420`** / `5.12.4.20` | **原生 AI 识屏/图片翻译，翻译默认落点**（DESIGN §22）。⚠ SDK 仅吃文本/音频，非图像 → 见 `native-translation.md` |
| `com.miui.contentcatcher` | **`320260204`** | 系统识屏/传送门 |
| `com.xiaomi.scanner` | **`1322032480`** | 扫一扫 OCR/翻译 |

- `com.miui.screenshot` 已持有并被授予 `com.miui.voiceassist.READ_SCREEN_RECOGNITION_PROVIDER`
  → 截图→识屏管线已打通（喂 §22 原生翻译方案）。

## 导出组件事实（AndroidManifest，RE-003/005）

### `com.miui.screenshot`（vc 10602018）
- 入口 `TakeScreenshotService`（Service，收 `Messenger`）；裁剪/保存全程本进程内 → **scope.list 首发仅 `com.miui.screenshot`**。
- 顶层 `TakeScreenshotService.e.handleMessage(Message)` **JADX 未反编译**（"instructions count: 322"）→ 路由判定延后 DexKit（RE-004）。

### `com.xiaomi.aiasst.vision`（vc 540120420）· 详见 `native-translation.md`
- `sdk.TranslateSdkService`（exported，perm `xiaomi.permission.aivision.MI_AI_TRANSLATE`，`process=:tss`，action `ACTION_TRANSLATE_SDK_SERVICE`）→ AIDL `ITranslateSdkInterface`（**文本/音频，无图像入口**）。
- `control.translation.AiTranslateService`（exported，`fgsType=mediaProjection`）= 整屏翻译（内部自抓屏，不接受外部选区）。
- `intent.IntentAiTranslateServiceActivity`（exported，action `miui.intent.action.IntentAiTranslateServiceActivity`）= Intent 中枢。
- `ui.translationfloatingcard.details.AITranslateDetailsActivity`（exported，perm `MI_AI_TRANSLATE`，action `miui.intent.action.AITranslateDetailsActivity`）= 悬浮结果卡。
- `<queries>` 块**为空** → **我们的** App 若要 resolve/bind 它，需在自己 manifest 声明 `<queries><package android:name="com.xiaomi.aiasst.vision"/></queries>`。

## 待办

- RE-002 ☑：APK 已只读 pull 到 `re-artifacts/`（`com.miui.screenshot-10602018.apk` / `com.xiaomi.aiasst.vision-540120420.apk` / `com.miui.contentcatcher-320260204.apk`，均不入库）。
- RE-003 ☑：JADX 已反编译 screenshot + aiasst → 回填 `screenshot-callgraph.md` / `partial-callgraph.md` / `hook-candidates.md` / `native-translation.md`。
- RE-004 ☐（延后）：DexKit 运行时特征解析混淆名（`handleMessage` 路由、`C0664o`/`AbstractC0742a` 等）→ 需 on-device debug 构建。
