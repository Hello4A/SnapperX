# 逆向与版本核验脚本

脚本只采集设备和包信息、拉取系统 APK 或分析本机 APK，不替换系统文件。

| 脚本 | 用途 |
|---|---|
| `device-facts.sh [SERIAL]` | 通过 adb 读取设备与截图包元数据 |
| `pull-miuiscreenshot.sh [SERIAL]` | 将截图组件 APK 拉取到本机 `re-artifacts/` |
| `jadx-keywords.txt` | 早期 JADX 调用链检索词 |
| `verify-hyperos-profiles.ps1` | 用 apkanalyzer 核对已登记版本的 DEX 描述符 |

## 离线 profile 核验

需要 JDK 17 和 Android SDK Command-line Tools。将用于核验的系统 APK 放在仓库根目录的 `re-artifacts/apks/`，然后执行：

```powershell
$env:JAVA_HOME='C:\Android\jdk-17.0.20.1+1'
$env:ANDROID_HOME='C:\Android'
.\scripts\re\verify-hyperos-profiles.ps1
```

可以通过 `-ApkDirectory` 指定其他目录。APK 与反编译结果均被忽略，不能上传到源码仓库。核验只说明方法描述符存在，实际交互还需要真机回归。

版本、哈希与核验范围见[适配矩阵](../../docs/reverse-engineering/hyperos-3-4-profile-matrix.md)，历史调用链见 [fuxi 笔记](../../docs/reverse-engineering/hyperos-3-a16-fuxi/)。当前实现使用版本 profile 和结构核验；早期 DexKit resolver 计划属于历史方案。

设备采集需要 `adb` 在 PATH，Shell 脚本可在 Bash / Git Bash 中执行。多设备连接时传入实际 SERIAL。日志和截图保存在 `scratch/`，提交问题前先移除设备标识和正文内容。
