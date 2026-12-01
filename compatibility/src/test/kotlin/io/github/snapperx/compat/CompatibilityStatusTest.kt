package io.github.snapperx.compat

import org.junit.Assert.assertEquals
import org.junit.Test

class CompatibilityStatusTest {
    @Test
    fun knownVersionsExposeHonestValidationLevel() {
        assertEquals(SupportLevel.DEVICE_VERIFIED, supportLevelFor("OS3.0", 10602018L))
        assertEquals(SupportLevel.STATIC_VALIDATED, supportLevelFor("OS3.0", 10602030L))
        assertEquals(SupportLevel.STATIC_VALIDATED, supportLevelFor("OS3.0", 10602034L))
        assertEquals(SupportLevel.STATIC_VALIDATED, supportLevelFor("OS3.0", 10602036L))
        assertEquals(SupportLevel.EXPERIMENTAL, supportLevelFor("OS4.0", 10603037L))
    }

    @Test
    fun unknownHyperOs3Or4RequiresRuntimeFingerprint() {
        assertEquals(SupportLevel.RUNTIME_CHECK_REQUIRED, supportLevelFor("OS3.1", 10602999L))
        assertEquals(SupportLevel.RUNTIME_CHECK_REQUIRED, supportLevelFor("OS4.0", 10603999L))
        assertEquals(SupportLevel.UNSUPPORTED, supportLevelFor("OS2.0", 10602018L))
        assertEquals(SupportLevel.UNSUPPORTED, supportLevelFor(null, 0L))
    }
}
