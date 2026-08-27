# scripts/re — Phase 0 逆向脚本（只读）

支撑 DESIGN §71 的逆向任务。**全部只读**：只采集版本/包元数据与 App 二进制，
**绝不**截取任何屏幕内容、**绝不**写设备、**绝不**替换任何系统 APK。

## 脚本

| 脚本 | 任务 | 作用 |
|---|---|---|
| `device-facts.sh [SERIAL]` | RE-001 ☑ | 采集设备/包基线（已对真机 `3313dc5e` 跑通 → DESIGN §14） |
| `pull-miuiscreenshot.sh [SERIAL]` | RE-002 ☑ | `adb pull` `com.miui.screenshot` base.apk 到 `re-artifacts/`（git-ignored，不入库） |
| `jadx-keywords.txt` | RE-003 ☑ | JADX/grep 关键词集，定位 H1–H5 与原生翻译对接（已反编译，产出 `re-artifacts/jadx-out/`） |

## RE-004：DexKit「只扫描不 Hook」resolver（计划）

- 在 **debug** 构建里加一个 resolver：用 DexKit 2.x 按特征（字符串/方法签名/调用关系）在运行时解析
  被混淆的类/方法，产出 `HookPoints` 候选，**只打印不注入**。
- 结果按 `com.miui.screenshot` versionCode（`10602018`）建缓存 key。
- 输出回填到 `docs/reverse-engineering/hyperos-3-a16-fuxi/hook-candidates.md`（§43 十四问 + §44 卡片）。
- DexKit Core 为 LGPL-3.0，仅依赖引入，不改源码（见 `THIRD_PARTY_NOTICES.md`）。

## 前置

- `adb` 在 PATH；设备已连接并授权（`adb devices` 可见）。
- JADX（RE-003）依赖 **JDK 17+**：本机（Windows + git-bash）已装 JDK 17 @ `C:\Android\jdk-17.0.20.1+1` 与 JADX 1.5.1 @ `C:\Android\jadx`（`~/.bashrc` 已导出 `JAVA_HOME`+`PATH`）→ RE-003 已在本机跑通。RE-004（DexKit）仍需 on-device debug 构建。

## 环境提示

- 若 `adb devices` 为空但设备确实连着，试 `adb reconnect`（本项目曾据此恢复设备 `3313dc5e`）。
