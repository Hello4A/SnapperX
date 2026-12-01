package io.github.snapperx.hook.xiaomi

import android.content.Context
import io.github.snapperx.hook.api.HookHost
import io.github.snapperx.hook.api.RomEnvironment
import java.lang.reflect.Modifier
import java.util.Properties

internal enum class HyperOsFamily(val major: Int) {
    HYPER_OS_3(3),
    HYPER_OS_4(4),
}

internal enum class ProfileSupportLevel {
    DEVICE_VERIFIED,
    STATIC_VALIDATED,
    EXPERIMENTAL,
}

internal data class MethodSpec(
    val className: String,
    val methodName: String,
    val returnType: String,
    val parameterTypes: List<String>,
    val requireStatic: Boolean? = null,
) {
    fun resolve(classLoader: ClassLoader) = runCatching {
        val owner = classLoader.loadClass(className)
        val parameters = parameterTypes.map(::canonicalHookTypeName)
        owner.declaredMethods.singleOrNull { method ->
            method.name == methodName &&
                method.returnType.name == canonicalHookTypeName(returnType) &&
                method.parameterTypes.map { it.name } == parameters &&
                (requireStatic == null || Modifier.isStatic(method.modifiers) == requireStatic)
        }?.apply { isAccessible = true }
    }.getOrNull()

    fun fingerprintToken(): String =
        "$className#$methodName(${parameterTypes.joinToString(",")}):$returnType:${requireStatic ?: "any"}"
}

internal data class ConstructorSpec(
    val className: String,
    val parameterTypes: List<String>,
) {
    fun resolve(classLoader: ClassLoader) = runCatching {
        val parameters = parameterTypes.map(::canonicalHookTypeName)
        classLoader.loadClass(className).declaredConstructors.singleOrNull { constructor ->
            constructor.parameterTypes.map { it.name } == parameters
        }?.apply { isAccessible = true }
    }.getOrNull()

    fun fingerprintToken(): String = "$className#<init>(${parameterTypes.joinToString(",")})"
}

internal data class HookProfile(
    val id: String,
    val family: HyperOsFamily,
    val supportLevel: ProfileSupportLevel,
    val versionCode: Long,
    val fingerprintGroup: String,
    val crop: MethodSpec,
    val selectionTouch: MethodSpec,
    val controller: ConstructorSpec,
    val dispatcher: MethodSpec,
    val actionBar: MethodSpec? = null,
    val dismiss: MethodSpec? = null,
    val uiReady: MethodSpec? = null,
    val uiCrop: MethodSpec? = null,
    val callbackDismiss: MethodSpec? = null,
    val callbackScreenshot: MethodSpec? = null,
    val taiyiOcrClass: String? = null,
    val blurClass: String? = null,
    val requiredResources: List<String> = emptyList(),
) {
    val requiredMethods: List<MethodSpec>
        get() = buildList {
            add(crop)
            add(selectionTouch)
            add(dispatcher)
            if (family == HyperOsFamily.HYPER_OS_3) {
                actionBar?.let(::add)
                dismiss?.let(::add)
            } else {
                uiReady?.let(::add)
                uiCrop?.let(::add)
                callbackDismiss?.let(::add)
                callbackScreenshot?.let(::add)
            }
        }

    fun fingerprintToken(): String = buildString {
        append(family.name).append('|').append(fingerprintGroup).append('|')
        append(controller.fingerprintToken()).append('|')
        requiredMethods.forEach { append(it.fingerprintToken()).append('|') }
        append(requiredResources.sorted().joinToString(","))
    }
}

internal enum class ProfileMatchMode {
    EXACT_VERSION,
    STRUCTURAL_ALIAS,
}

internal data class SelectedHookProfile(
    val profile: HookProfile,
    val matchMode: ProfileMatchMode,
)

internal data class ProfileSelectionDecision(
    val selected: SelectedHookProfile? = null,
    val reason: String,
)

internal fun chooseProfileCandidate(
    profiles: List<HookProfile>,
    runningVersionCode: Long,
    matchingFingerprintIds: Set<String>,
): ProfileSelectionDecision {
    profiles.singleOrNull { it.versionCode == runningVersionCode }?.let {
        return ProfileSelectionDecision(SelectedHookProfile(it, ProfileMatchMode.EXACT_VERSION), "exact")
    }
    val matches = profiles.filter { it.id in matchingFingerprintIds }
    val groups = matches.groupBy { it.fingerprintGroup }
    if (groups.isEmpty()) return ProfileSelectionDecision(reason = "no complete fingerprint")
    if (groups.size != 1) return ProfileSelectionDecision(reason = "ambiguous fingerprints=${groups.keys}")
    val representatives = groups.values.single()
    if (representatives.map { it.fingerprintToken() }.distinct().size != 1) {
        return ProfileSelectionDecision(reason = "inconsistent fingerprint group=${groups.keys.single()}")
    }
    val selected = representatives.maxBy { it.versionCode }
    return ProfileSelectionDecision(
        SelectedHookProfile(selected, ProfileMatchMode.STRUCTURAL_ALIAS),
        "structural alias group=${selected.fingerprintGroup}",
    )
}

/** Loads the small, checked-in descriptor cache. No APK/Dex scan happens in the screenshot process. */
internal object HookProfileCatalog {
    private const val INDEX_RESOURCE = "snapperx/profiles.index"

    fun select(
        env: RomEnvironment,
        classLoader: ClassLoader,
        host: HookHost,
    ): SelectedHookProfile? {
        val family = familyOf(env) ?: run {
            host.logInfo("profile catalog: unsupported HyperOS '${env.hyperOsVersion}' or sdk=${env.sdkInt}")
            return null
        }
        val profiles = loadAll(host).filter { it.family == family }
        if (profiles.isEmpty()) {
            host.logInfo("profile catalog: no profiles for ${family.name}")
            return null
        }

        val exactExists = profiles.any { it.versionCode == env.screenshotVersionCode }
        val matchingIds = if (exactExists) emptySet() else profiles
            .filter { matchesFullFingerprint(it, classLoader, host) }
            .mapTo(mutableSetOf()) { it.id }
        val decision = chooseProfileCandidate(profiles, env.screenshotVersionCode, matchingIds)
        val selected = decision.selected ?: run {
            host.logInfo("profile catalog: vc=${env.screenshotVersionCode} ${decision.reason}; staying native")
            return null
        }
        host.logInfo(
            "profile catalog: ${decision.reason} id=${selected.profile.id} " +
                "runningVc=${env.screenshotVersionCode}",
        )
        return selected
    }

    fun loadAll(host: HookHost? = null): List<HookProfile> = try {
        val loader = HookProfileCatalog::class.java.classLoader
        val index = loader?.getResourceAsStream(INDEX_RESOURCE)
            ?: HookProfileCatalog::class.java.getResourceAsStream("/$INDEX_RESOURCE")
            ?: return emptyList()
        index.bufferedReader().useLines { lines ->
            lines.map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith('#') }
                .mapNotNull { path -> loadOne(path, loader, host) }
                .toList()
        }
    } catch (t: Throwable) {
        host?.reportHookFailure("profile catalog: failed to load index", t)
        emptyList()
    }

    private fun familyOf(env: RomEnvironment): HyperOsFamily? {
        if (env.sdkInt < 34) return null
        return when {
            env.hyperOsVersion?.startsWith("OS3") == true -> HyperOsFamily.HYPER_OS_3
            env.hyperOsVersion?.startsWith("OS4") == true -> HyperOsFamily.HYPER_OS_4
            else -> null
        }
    }

    private fun matchesFullFingerprint(
        profile: HookProfile,
        classLoader: ClassLoader,
        host: HookHost,
    ): Boolean {
        if (profile.controller.resolve(classLoader) == null) return false
        if (profile.requiredMethods.any { it.resolve(classLoader) == null }) return false
        if (!hostHasResources(profile.requiredResources)) {
            host.logInfo("profile ${profile.id}: required host resources unavailable")
            return false
        }
        return true
    }

    private fun hostHasResources(names: List<String>): Boolean {
        if (names.isEmpty()) return true
        val resources = runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val thread = activityThread.getMethod("currentActivityThread").invoke(null)
            val context = activityThread.getMethod("getSystemContext").invoke(thread) as Context
            context.packageManager.getResourcesForApplication("com.miui.screenshot")
        }.getOrNull() ?: return false
        return names.all { resources.getIdentifier(it, "id", "com.miui.screenshot") != 0 }
    }

    private fun loadOne(path: String, loader: ClassLoader?, host: HookHost?): HookProfile? = try {
        val input = loader?.getResourceAsStream(path)
            ?: HookProfileCatalog::class.java.getResourceAsStream("/$path")
            ?: return null
        input.use {
            val properties = Properties().apply { load(it) }
            parseProfile(properties)
        }
    } catch (t: Throwable) {
        host?.reportHookFailure("profile catalog: failed to load '$path'", t)
        null
    }

    internal fun parseProfile(properties: Properties): HookProfile? {
        fun text(key: String): String? = properties.getProperty(key)?.trim()?.takeIf(String::isNotEmpty)
        fun list(key: String): List<String> = text(key)?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
        fun method(prefix: String): MethodSpec? {
            val owner = text("$prefix.class") ?: return null
            val name = text("$prefix.method") ?: return null
            val result = text("$prefix.return") ?: return null
            val static = when (text("$prefix.static")) {
                "true" -> true
                "false" -> false
                else -> null
            }
            return MethodSpec(owner, name, result, list("$prefix.params"), static)
        }
        fun constructor(prefix: String): ConstructorSpec? {
            val owner = text("$prefix.class") ?: return null
            return ConstructorSpec(owner, list("$prefix.params"))
        }

        val family = when (text("os.family")) {
            "3" -> HyperOsFamily.HYPER_OS_3
            "4" -> HyperOsFamily.HYPER_OS_4
            else -> return null
        }
        val support = runCatching { ProfileSupportLevel.valueOf(text("support.level") ?: "") }.getOrNull()
            ?: return null
        val profile = HookProfile(
            id = text("profile.id") ?: return null,
            family = family,
            supportLevel = support,
            versionCode = text("screenshot.versionCode")?.toLongOrNull() ?: return null,
            fingerprintGroup = text("fingerprint.group") ?: return null,
            crop = method("crop") ?: return null,
            selectionTouch = method("selection") ?: return null,
            controller = constructor("controller") ?: return null,
            dispatcher = method("screenshot.dispatcher") ?: return null,
            actionBar = method("actionbar"),
            dismiss = method("controller.dismiss"),
            uiReady = method("ui.ready"),
            uiCrop = method("ui.crop"),
            callbackDismiss = method("callback.dismiss"),
            callbackScreenshot = method("callback.screenshot"),
            taiyiOcrClass = text("taiyi.ocr.class"),
            blurClass = text("blur.class"),
            requiredResources = list("fingerprint.resources"),
        )
        val requiredFamilyTargetsPresent = when (family) {
            HyperOsFamily.HYPER_OS_3 -> profile.actionBar != null && profile.dismiss != null
            HyperOsFamily.HYPER_OS_4 -> profile.uiReady != null && profile.uiCrop != null &&
                profile.callbackDismiss != null && profile.callbackScreenshot != null
        }
        return profile.takeIf { requiredFamilyTargetsPresent }
    }
}
