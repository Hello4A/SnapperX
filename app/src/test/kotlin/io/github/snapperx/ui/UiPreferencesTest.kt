package io.github.snapperx.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class UiPreferencesTest {

    @Test
    fun `theme values restore from persisted names`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPersisted("system"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromPersisted("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromPersisted("dark"))
    }

    @Test
    fun `unknown and missing theme values fall back to system`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPersisted("amoled"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPersisted(null))
    }

    @Test
    fun `page scale is limited to supported range`() {
        assertEquals(0.8f, normalizePageScale(0.2f), 0f)
        assertEquals(0.93f, normalizePageScale(0.93f), 0f)
        assertEquals(1.1f, normalizePageScale(2f), 0f)
    }

    @Test
    fun `missing or invalid page scale uses default`() {
        assertEquals(1f, normalizePageScale(null), 0f)
        assertEquals(1f, normalizePageScale(Float.NaN), 0f)
        assertEquals(1f, normalizePageScale(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun `persisted values restore together`() {
        assertEquals(
            UiPreferenceValues(ThemeMode.DARK, 0.9f),
            UiPreferenceValues.restore("dark", 0.9f),
        )
    }
}
