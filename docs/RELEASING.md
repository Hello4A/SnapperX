# 发布

1.0 使用 `versionName = "1.0"`、`versionCode = 2`，Git 标签为 `v1.0`。后续更新必须增加 versionCode，并沿用正式签名密钥。

## 本机签名

Release 默认不签名。需要生成可安装的发行包时，在仓库根目录创建 `keystore.properties`：

```properties
storeFile=.signing/snapperx-release.jks
storePassword=填写密钥库密码
keyAlias=snapperx
keyPassword=填写密钥密码
```

密钥通过 JDK 的 `keytool -genkeypair` 创建。`keystore.properties`、`.signing/` 和 `*.jks` 均被 Git 忽略，不得作为源码或发行附件上传。请离线备份密钥库和密码；丢失密钥后，已有用户将无法直接覆盖升级。签名规则见 [Android 官方文档](https://developer.android.com/studio/publish/app-signing)。

## 构建与检查

使用 JDK 17、SDK/Build Tools 36、Gradle 8.13：

```powershell
.\gradlew.bat lint test :app:assembleDebug :app:assembleRelease --no-configuration-cache
```

已配置签名时，产物为 `app/build/outputs/apk/release/app-release.apk`。用 SDK Build Tools 的 `apksigner verify --verbose --print-certs` 检查签名，用 `aapt dump badging` 核对包名、版本和 SDK。

将已签名的 APK 命名为 `SnapperX-1.0-release.apk`，计算 SHA-256 并保存为 `SHA256SUMS.txt`。发布前确认标签指向构建使用的提交，且签名文件、本机配置、设备日志、系统 APK 和反编译材料不在 Git 中。

## GitHub Releases

将版本提交推送到 GitHub，创建 `v1.0` 标签，再创建同名发行版。附件只包含 SnapperX 的正式 APK 和校验文件。具体命令见 [GitHub CLI release create](https://cli.github.com/manual/gh_release_create)。

发行说明分别列出本次自动化检查、历史真机基线和仍待验证的功能。HyperOS 4 的试验 profile 不能写成已真机验收。
