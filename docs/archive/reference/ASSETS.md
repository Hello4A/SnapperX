# 参考资产索引（Provenance）

记录本项目参考过的**外部资产**及其归属与用法边界。除下面两份 Markdown 外，其余资产**不入库**
（体积大 / 许可不明 / 属第三方），仅在此登记来源与"如何借鉴"。

## 已入库（本目录）

| 文件 | 来源 | 用途 | 边界 |
|---|---|---|---|
| `SnapperX_HyperOS_v1.0.md` | 用户原始 v1.0 设计文档 | 溯源；被 `docs/DESIGN.md` v2.0 取代 | 保留原样 |
| `Android_LSPosed_Snapper3_参考手册.md` | 用户脚手架/选型手册 | 组件选型参考 | 其 MediaProjection 主路线**已降级**为 fallback（DESIGN §69） |

## 未入库（仅登记，见原始 `D:\LocalSend`）

| 资产 | 性质 | 借鉴点 | 边界 |
|---|---|---|---|
| `优雅翻译.js`（v6.0.1） | 第三方翻译脚本 | Edge/Microsoft 端点、OpenAI 兼容、DeepSeek；批处理/缓存/并发限制 | **仅理解思路，不复制代码**；仅用于 fallback Provider（DESIGN §22） |
| `actions.zip` | Snapper 3 action 资产（图标 + 动作定义） | 形式化 "Action Plugin" 契约（DESIGN §27） | 第三方美术/定义，不直接打包；仅参考结构 |
| Snapper 3 `.deb` | iOS 越狱插件 | 目标 UX / 交互参考 | 平台无关的交互思路参考 |
| 截图若干 | UX 参考图 | 目标视觉/流程 | 参考 |

## 许可提醒

GPL/AGPL 参考项目（如 HyperCeiler、DisableFlagSecure）**只读参考、不复制代码**进本 Apache-2.0 工程。
详见 [THIRD_PARTY_NOTICES.md](../../../THIRD_PARTY_NOTICES.md)。
