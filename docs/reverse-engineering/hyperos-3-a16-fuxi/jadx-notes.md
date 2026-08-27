# JADX 反编译笔记（RE-003）· ☑ 已执行

> 工具链已装在本机（**Windows + git-bash**）：JDK 17 @ `C:\Android\jdk-17.0.20.1+1`、JADX 1.5.1 @ `C:\Android\jadx`（`~/.bashrc` 已导出 `JAVA_HOME`+`PATH`）。反编译已在本机完成。
> **只分析结构，不导出/不粘贴任何屏幕内容。**

## 输入 / 产出（均 gitignored，仅本地 RE 用）

- APK：`re-artifacts/com.miui.screenshot-10602018.apk`、`re-artifacts/com.xiaomi.aiasst.vision-540120420.apk`、`re-artifacts/com.miui.contentcatcher-320260204.apk`（`scripts/re/pull-miuiscreenshot.sh` 只读 pull）。
- 反编译输出：`re-artifacts/jadx-out/screenshot/`（3818 java）、`re-artifacts/jadx-out/aiasst/`（8026 类）。

## 步骤（本机已跑）

```bash
# JAVA_HOME 已由 ~/.bashrc 设置为 C:\Android\jdk-17.0.20.1+1
jadx -d re-artifacts/jadx-out/screenshot re-artifacts/com.miui.screenshot-10602018.apk
jadx -d re-artifacts/jadx-out/aiasst     re-artifacts/com.xiaomi.aiasst.vision-540120420.apk
# 或 GUI: jadx-gui，用下列关键词全局搜索
```

关键词清单见 `scripts/re/jadx-keywords.txt`（partial/screenshot/crop/save/bitmap/capture/rect/path/shape/long/scroll）。

## 检索目标（对应 §43）

| 关键词命中 | 想找 |
|---|---|
| crop / clip / Rect | 裁剪方法（H4） |
| bitmap / HardwareBuffer | 裁剪产物类型 |
| save / MediaStore / insert | 保存（H5） |
| partial / region / selection | 选区确认（H3） |
| shape / path | 形状截图 |
| long / scroll | 长截图分支 |
| recognition / translate / vision / catcher | 原生识屏/翻译对接（§22） |

## 产出回填到

- 顶层链 → `screenshot-callgraph.md`
- 区域链 → `partial-callgraph.md`
- 候选卡片 + 十四问 → `hook-candidates.md`
- 原生翻译线索 → `native-translation.md`

## 混淆应对

JADX 给不出稳定名时，用 DexKit（RE-004）按特征在运行时解析（DESIGN §31）。
