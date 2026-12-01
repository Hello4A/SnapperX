package io.github.snapperx.hook

import android.os.Build
import io.github.snapperx.compat.CircuitBreaker
import io.github.snapperx.hook.api.HookHost
import io.github.snapperx.hook.api.RomEnvironment
import io.github.snapperx.hook.xiaomi.HyperOsScreenshotAdapter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared, libxposed-free orchestration behind the Xposed entry point [SnapperXModule] (modern
 * `io.github.libxposed` API, discovered via META-INF/xposed/java_init.list). Kept separate from the
 * entry class so it stays free of any libxposed types and is unit-testable off-device.
 *
 * Whichever way the framework invokes the module, it lands here, and [installed] guarantees the
 * read-only observer is installed at most once per host process.
 *
 * FAIL-SAFE: this method never throws to the caller. Any failure leaves the native screenshot
 * untouched; after [CircuitBreaker.DEFAULT_THRESHOLD] failures, interception is disabled for the
 * remainder of this screenshot-process lifetime and we stay fully native.
 */
object SnapperXCore {

    const val PKG_SCREENSHOT = "com.miui.screenshot"

    private val breaker = CircuitBreaker()
    private val installed = AtomicBoolean(false)

    val isCircuitBreakerTripped: Boolean
        get() = breaker.isTripped

    /** Record one Hook-integrity failure. Process-local by deliberate product choice. */
    fun recordHookFailure(): Boolean = breaker.recordFailure()

    /**
     * Gate → resolve → install the read-only H4 observer. Safe to call from either entry point.
     *
     * @param host        framework-specific [HookHost] (modern or legacy) — owns the actual hooking.
     * @param packageName the loaded package; work happens only for [PKG_SCREENSHOT].
     * @param classLoader the target package's class loader (DexKit search scope).
     * @param hookEnabled main-switch value already read by the caller (default ON when unknown).
     */
    fun install(host: HookHost, packageName: String, classLoader: ClassLoader, hookEnabled: Boolean) {
        try {
            if (packageName != PKG_SCREENSHOT) return
            if (!breaker.callbacksAllowed) {
                host.logInfo("Circuit breaker tripped; staying fully native")
                return
            }
            if (!hookEnabled) {
                host.logInfo("Main switch OFF; staying fully native")
                return
            }
            // At most one entry per process actually resolves/installs (DexKit is expensive; a double
            // observer would double-log). The other entry, if the framework also fires it, no-ops here.
            if (!installed.compareAndSet(false, true)) {
                host.logInfo("Observer already installed in this process; skipping duplicate entry")
                return
            }

            val env = buildEnvironment()
            val adapter = HyperOsScreenshotAdapter()
            if (!adapter.canHandle(env)) {
                host.logInfo("No adapter for env (hyperOs=${env.hyperOsVersion}, sdk=${env.sdkInt}); staying native")
                return
            }

            val points = adapter.resolve(env, classLoader, host)
            adapter.install(points, host)
        } catch (t: Throwable) {
            host.reportHookFailure("Xposed entry failed; native screenshot unaffected", t)
        }
    }

    private fun buildEnvironment(): RomEnvironment =
        RomEnvironment(
            fingerprint = Build.FINGERPRINT ?: "",
            sdkInt = Build.VERSION.SDK_INT,
            hyperOsVersion = readHyperOsVersion(),
            // Version-gates the shipped hook profile. We ARE com.miui.screenshot here, so read our own
            // versionCode; 0L (unknown) is handled downstream by structural verification + native fallback.
            screenshotVersionCode = readOwnVersionCode(PKG_SCREENSHOT),
            systemUiVersionCode = 0L,
        )

    /**
     * Read the running package's versionCode from inside the host process. Uses ActivityThread's system
     * Context (available early during bindApplication, before the app Context exists). Any failure => 0L,
     * which the adapter treats as "unknown" and falls back to structural verification / native path.
     */
    private fun readOwnVersionCode(pkg: String): Long =
        runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val at = atClass.getMethod("currentActivityThread").invoke(null)
            val ctx = atClass.getMethod("getSystemContext").invoke(at) as android.content.Context
            val pi = ctx.packageManager.getPackageInfo(pkg, 0)
            if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrDefault(0L)

    private fun readHyperOsVersion(): String? {
        runCatching {
            val sp = Class.forName("android.os.SystemProperties")
            val get = sp.getMethod("get", String::class.java)
            val value = get.invoke(null, "ro.mi.os.version.name") as? String
            if (!value.isNullOrBlank()) return value
        }
        // Fallback: extract an "OSx.y" token from the build fingerprint.
        return Regex("OS\\d+\\.\\d+").find(Build.FINGERPRINT ?: "")?.value
    }
}
