package io.github.snapperx.compat

import android.content.Context
import android.os.Build

enum class SupportLevel {
    DEVICE_VERIFIED,
    STATIC_VALIDATED,
    EXPERIMENTAL,
    RUNTIME_CHECK_REQUIRED,
    UNSUPPORTED,
}

data class CompatibilityStatus(
    val hyperOsVersion: String?,
    val screenshotVersionCode: Long,
    val level: SupportLevel,
    val summary: String,
)

/** App-side status is informational; the hook process remains authoritative after structural verification. */
object CompatibilityDetector {
    private const val SCREENSHOT_PACKAGE = "com.miui.screenshot"

    fun detect(context: Context): CompatibilityStatus {
        val os = readHyperOsVersion()
        val versionCode = readScreenshotVersionCode(context)
        val level = supportLevelFor(os, versionCode)
        val summary = when (level) {
            SupportLevel.DEVICE_VERIFIED -> "已在 Xiaomi 13 真机验证"
            SupportLevel.STATIC_VALIDATED -> "已完成 APK 与字节码静态适配，建议补充真机验证"
            SupportLevel.EXPERIMENTAL -> "HyperOS 4 试验支持：已静态验证，尚未真机确认"
            SupportLevel.RUNTIME_CHECK_REQUIRED -> "未收录版本，将在截图进程中进行完整结构校验"
            SupportLevel.UNSUPPORTED -> "当前系统不在 HyperOS 3 / HyperOS 4 支持范围"
        }
        return CompatibilityStatus(os, versionCode, level, summary)
    }

    private fun readScreenshotVersionCode(context: Context): Long = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(SCREENSHOT_PACKAGE, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)

    private fun readHyperOsVersion(): String? {
        runCatching {
            val properties = Class.forName("android.os.SystemProperties")
            val value = properties.getMethod("get", String::class.java)
                .invoke(null, "ro.mi.os.version.name") as? String
            if (!value.isNullOrBlank()) return value
        }
        return Regex("OS\\d+\\.\\d+").find(Build.FINGERPRINT ?: "")?.value
    }

}

internal fun supportLevelFor(hyperOsVersion: String?, screenshotVersionCode: Long): SupportLevel = when {
    hyperOsVersion?.startsWith("OS3") == true && screenshotVersionCode == 10602018L -> SupportLevel.DEVICE_VERIFIED
    hyperOsVersion?.startsWith("OS3") == true && screenshotVersionCode in STATIC_H3 -> SupportLevel.STATIC_VALIDATED
    hyperOsVersion?.startsWith("OS4") == true && screenshotVersionCode == 10603037L -> SupportLevel.EXPERIMENTAL
    hyperOsVersion?.startsWith("OS3") == true || hyperOsVersion?.startsWith("OS4") == true ->
        SupportLevel.RUNTIME_CHECK_REQUIRED
    else -> SupportLevel.UNSUPPORTED
}

private val STATIC_H3 = setOf(10602030L, 10602034L, 10602036L)
