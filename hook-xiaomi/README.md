# :hook-xiaomi

**职责**：HyperOS/MIUI 各版本的 `ScreenshotHookAdapter` 实现 + DexKit `resolver/` + 匹配 `rules/`。
把「已知 ROM 直接匹配、未知 ROM 结构化解析、解析失败降级」的策略落地（DESIGN §8.3、§9、§41）。

## 计划的实现（骨架，待 Phase 0）

```
HyperOS3Android16Adapter   ← 首要目标，绑定真机基线 com.miui.screenshot 10602018 (fuxi/OS3.0/A16)
HyperOS3Android15Adapter
HyperOS2LegacyAdapter
AospFallbackAdapter        ← 后期
resolver/  ← DexKit 封装：类/方法/字段/字符串交叉定位；结果交给 :compatibility 缓存
rules/     ← 各 Hook 点的结构化匹配规则（返回类型、调用关系、enum 形参等）
```

## 铁律

- **不要写死** `com.miui.screenshot.foo.Bar#abc`。用 Adapter → DexKit → cache。
- 任一 Hook 点解析失败 → 该点置 null → 调用方禁用对应 hook，**保留原生截图**。
- Adapter 通过 `RomEnvironment` 自证是否 `canHandle`；命中即用直连签名，未命中走 DexKit。

参见 `docs/HOOKING.md`、`docs/reverse-engineering/`。
