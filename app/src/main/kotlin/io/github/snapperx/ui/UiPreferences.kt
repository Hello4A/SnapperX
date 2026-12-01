package io.github.snapperx.ui

import android.content.Context
import android.content.SharedPreferences

enum class ThemeMode(val persistedValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromPersisted(value: String?): ThemeMode =
            entries.firstOrNull { it.persistedValue == value } ?: SYSTEM
    }
}

data class UiPreferenceValues(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pageScale: Float = DEFAULT_PAGE_SCALE,
) {
    companion object {
        fun restore(themeValue: String?, pageScaleValue: Float?): UiPreferenceValues =
            UiPreferenceValues(
                themeMode = ThemeMode.fromPersisted(themeValue),
                pageScale = normalizePageScale(pageScaleValue),
            )
    }
}

internal const val MIN_PAGE_SCALE = 0.8f
internal const val MAX_PAGE_SCALE = 1.1f
internal const val DEFAULT_PAGE_SCALE = 1.0f
internal val PAGE_SCALE_KEY_POINTS = listOf(0.8f, 0.9f, 1.0f, 1.1f)

internal fun normalizePageScale(value: Float?): Float = when {
    value == null || !value.isFinite() -> DEFAULT_PAGE_SCALE
    else -> value.coerceIn(MIN_PAGE_SCALE, MAX_PAGE_SCALE)
}

/** App-private appearance preferences. Never shared with the hooked process. */
class UiPreferences(context: Context) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(): UiPreferenceValues {
        val theme = runCatching { preferences.getString(KEY_THEME_MODE, null) }.getOrNull()
        val scale = runCatching {
            if (preferences.contains(KEY_PAGE_SCALE)) preferences.getFloat(KEY_PAGE_SCALE, DEFAULT_PAGE_SCALE)
            else null
        }.getOrNull()
        return UiPreferenceValues.restore(theme, scale)
    }

    fun saveThemeMode(themeMode: ThemeMode) {
        preferences.edit().putString(KEY_THEME_MODE, themeMode.persistedValue).apply()
    }

    fun savePageScale(pageScale: Float) {
        preferences.edit().putFloat(KEY_PAGE_SCALE, normalizePageScale(pageScale)).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "snapperx_ui"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_PAGE_SCALE = "page_scale"
    }
}
