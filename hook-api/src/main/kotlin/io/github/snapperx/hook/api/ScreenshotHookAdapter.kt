package io.github.snapperx.hook.api

/**
 * Contract every ROM-specific screenshot adapter implements. Implementations live in `:hook-xiaomi`
 * (e.g. `HyperOS3Android16Adapter`) and, later, an `AospFallbackAdapter`.
 *
 * Lifecycle: [canHandle] → [resolve] (reads a version-keyed hook profile / cache) → [install].
 * Contract: [install] MUST route every host-side callback through the fail-safe [HookHost] (which
 * swallows observer errors and returns the original result). Resolution failure ([HookPoints] fields
 * null) MUST NOT break native screenshots. Adapters stay libxposed-free — all framework wiring is done
 * by the [HookHost] passed in.
 */
interface ScreenshotHookAdapter {

    /** Cheap check against [env] — no reflection, no DexKit. Return true only for ROMs this adapter targets. */
    fun canHandle(env: RomEnvironment): Boolean

    /**
     * Resolve concrete hook targets for the given [classLoader], keyed by [env] (host versionCode etc).
     * Prefer a shipped version-bound profile, then structurally verify the symbol on [classLoader]. Uses
     * [host] only for diagnostic logging. MUST NOT throw — return an empty [HookPoints] on any failure
     * (unknown version, symbol drift, class missing) so the native screenshot path stays intact.
     */
    fun resolve(env: RomEnvironment, classLoader: ClassLoader, host: HookHost): HookPoints

    /** Install observers on the resolved [points] via [host]. Must be idempotent and fail-safe. */
    fun install(points: HookPoints, host: HookHost)
}
