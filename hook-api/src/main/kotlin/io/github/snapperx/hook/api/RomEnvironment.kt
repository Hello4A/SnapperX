package io.github.snapperx.hook.api

/**
 * Immutable snapshot of the running ROM, used by [ScreenshotHookAdapter.canHandle] to pick an adapter
 * and by the compatibility layer to key the hook cache.
 *
 * Real-device baseline (Xiaomi 13 `fuxi`): fingerprint
 * `Xiaomi/fuxi/fuxi:16/BP2A.250605.031.A3/OS3.0.307.0.WMCCNXM:user/release-keys`,
 * sdkInt=36, hyperOsVersion="OS3.0", screenshotVersionCode=10602018, systemUiVersionCode=202501210.
 */
data class RomEnvironment(
    val fingerprint: String,
    val sdkInt: Int,
    /** e.g. "OS3.0"; null on non-HyperOS / AOSP fallback. */
    val hyperOsVersion: String?,
    /** versionCode of `com.miui.screenshot`. 0 when unknown. */
    val screenshotVersionCode: Long,
    /** versionCode of `com.android.systemui`. 0 when unknown. */
    val systemUiVersionCode: Long,
)
