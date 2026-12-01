package io.github.snapperx.hook.xiaomi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HookProfilesTest {
    private val profiles by lazy { HookProfileCatalog.loadAll() }

    @Test
    fun catalogContainsAllSupportedScreenshotPackages() {
        assertEquals(
            setOf(10602018L, 10602030L, 10602034L, 10602036L, 10603037L),
            profiles.map { it.versionCode }.toSet(),
        )
        assertEquals(ProfileSupportLevel.DEVICE_VERIFIED, profiles.single { it.versionCode == 10602018L }.supportLevel)
        assertEquals(ProfileSupportLevel.EXPERIMENTAL, profiles.single { it.versionCode == 10603037L }.supportLevel)
    }

    @Test
    fun exactVersionAlwaysWinsWithoutFingerprintProbe() {
        profiles.forEach { expected ->
            val familyProfiles = profiles.filter { it.family == expected.family }
            val decision = chooseProfileCandidate(familyProfiles, expected.versionCode, emptySet())
            assertEquals(expected.id, decision.selected?.profile?.id)
            assertEquals(ProfileMatchMode.EXACT_VERSION, decision.selected?.matchMode)
        }
    }

    @Test
    fun unknownVersionAcceptsOneCompleteFingerprintFamily() {
        val family = profiles.filter { it.family == HyperOsFamily.HYPER_OS_3 }
        val matches = family.filter { it.fingerprintGroup == "h3-16234-16236" }.map { it.id }.toSet()
        val decision = chooseProfileCandidate(family, 10602099L, matches)
        assertEquals(10602036L, decision.selected?.profile?.versionCode)
        assertEquals(ProfileMatchMode.STRUCTURAL_ALIAS, decision.selected?.matchMode)
    }

    @Test
    fun unknownVersionRejectsPartialOrAmbiguousFingerprints() {
        val family = profiles.filter { it.family == HyperOsFamily.HYPER_OS_3 }
        assertNull(chooseProfileCandidate(family, 10602099L, emptySet()).selected)

        val ambiguous = chooseProfileCandidate(family, 10602099L, family.map { it.id }.toSet())
        assertNull(ambiguous.selected)
        assertTrue(ambiguous.reason.startsWith("ambiguous"))
    }

    @Test
    fun structurallyDifferentProfilesCannotShareOneFingerprintGroup() {
        val original = profiles.single { it.versionCode == 10603037L }
        val drifted = original.copy(
            id = "drifted",
            versionCode = 10603038L,
            requiredResources = original.requiredResources + "missing_resource",
        )
        val decision = chooseProfileCandidate(
            listOf(original, drifted),
            10603999L,
            setOf(original.id, drifted.id),
        )
        assertNull(decision.selected)
        assertTrue(decision.reason.startsWith("inconsistent"))
    }
}
