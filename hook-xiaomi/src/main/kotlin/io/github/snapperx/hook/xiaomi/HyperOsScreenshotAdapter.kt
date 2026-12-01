package io.github.snapperx.hook.xiaomi

import android.content.Context
import io.github.snapperx.hook.api.HookHost
import io.github.snapperx.hook.api.HookPoints
import io.github.snapperx.hook.api.RomEnvironment
import io.github.snapperx.hook.api.ScreenshotHookAdapter

/**
 * HyperOS 3/4 entry adapter. Profile selection is deliberately separate from generation-specific
 * behavior so a major Xiaomi rewrite cannot silently fall through to the older hook chain.
 */
class HyperOsScreenshotAdapter : ScreenshotHookAdapter {
    @Volatile
    private var strategy: ScreenshotHookAdapter? = null

    override fun canHandle(env: RomEnvironment): Boolean =
        env.sdkInt >= 34 && (
            env.hyperOsVersion?.startsWith("OS3") == true ||
                env.hyperOsVersion?.startsWith("OS4") == true
            )

    override fun resolve(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints {
        if (!canHandle(env)) return HookPoints()
        if (!isStraightPhoneEnvironment()) {
            host.logInfo("adapter: tablet/foldable form factor detected; all SnapperX hooks disabled")
            return HookPoints()
        }
        val selected = HookProfileCatalog.select(env, classLoader, host) ?: return HookPoints()
        val resolvedStrategy: ScreenshotHookAdapter = when (selected.profile.family) {
            HyperOsFamily.HYPER_OS_3 -> HyperOs3Strategy(selected)
            HyperOsFamily.HYPER_OS_4 -> HyperOs4Strategy(selected)
        }
        strategy = resolvedStrategy
        host.logInfo(
            "adapter strategy=${selected.profile.family.name} profile=${selected.profile.id} " +
                "support=${selected.profile.supportLevel} match=${selected.matchMode}",
        )
        return resolvedStrategy.resolve(env, classLoader, host)
    }

    override fun install(points: HookPoints, host: HookHost) {
        val active = strategy ?: run {
            host.logInfo("adapter install skipped: no selected HyperOS strategy")
            return
        }
        active.install(points, host)
    }

    private fun isStraightPhoneEnvironment(): Boolean = runCatching {
        val activityThread = Class.forName("android.app.ActivityThread")
        val thread = activityThread.getMethod("currentActivityThread").invoke(null)
        val context = activityThread.getMethod("getSystemContext").invoke(thread) as Context
        val smallestWidth = context.resources.configuration.smallestScreenWidthDp
        val hasHinge = context.packageManager.hasSystemFeature("android.hardware.sensor.hinge_angle")
        smallestWidth in 1 until 600 && !hasHinge
    }.getOrDefault(false)
}

internal class HyperOs3Strategy(selected: SelectedHookProfile) : ScreenshotHookAdapter {
    private val delegate = HyperOS3Android16Adapter(selected)

    override fun canHandle(env: RomEnvironment): Boolean = delegate.canHandle(env)

    override fun resolve(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints =
        delegate.resolve(env, classLoader, host)

    override fun install(points: HookPoints, host: HookHost) = delegate.install(points, host)
}
