package io.github.snapperx.hook.api

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CroppedRegionCacheTest {

    @Before
    @After
    fun clearCache() {
        CroppedRegionCache.clear()
    }

    @Test
    fun putStoresDefensiveImmutableCopy() {
        val source = bitmap(color = 0xFF336699.toInt())

        assertTrue(CroppedRegionCache.put(source))
        source.setPixel(0, 0, 0xFFFFFFFF.toInt())
        val snapshot = requireNotNull(CroppedRegionCache.snapshot())

        assertNotSame(source, snapshot)
        assertFalse(snapshot.isMutable)
        assertEquals(0xFF336699.toInt(), snapshot.getPixel(0, 0))
        snapshot.recycle()
        source.recycle()
    }

    @Test
    fun replacingAndClearingRecycleOnlyCacheOwnedSlots() {
        val first = bitmap(0xFF112233.toInt())
        val second = bitmap(0xFF445566.toInt())
        assertTrue(CroppedRegionCache.put(first))
        val firstSlot = currentSlot()
        val actionSnapshot = requireNotNull(CroppedRegionCache.snapshot())

        assertTrue(CroppedRegionCache.put(second))
        assertTrue(firstSlot.isRecycled)
        assertFalse(actionSnapshot.isRecycled)

        val secondSlot = currentSlot()
        CroppedRegionCache.clear()
        CroppedRegionCache.clear()
        assertTrue(secondSlot.isRecycled)
        assertFalse(actionSnapshot.isRecycled)

        actionSnapshot.recycle()
        first.recycle()
        second.recycle()
    }

    @Test
    fun failedReplacementInvalidatesOldSelection() {
        val valid = bitmap(0xFF778899.toInt())
        assertTrue(CroppedRegionCache.put(valid))
        val oldSlot = currentSlot()
        val recycled = bitmap(0xFF000000.toInt()).apply { recycle() }

        assertFalse(CroppedRegionCache.put(recycled))

        assertTrue(oldSlot.isRecycled)
        assertNull(CroppedRegionCache.snapshot())
        valid.recycle()
    }

    @Test
    fun callerSnapshotSurvivesSessionClear() {
        val source = bitmap(0xFFAABBCC.toInt())
        assertTrue(CroppedRegionCache.put(source))
        val snapshot = requireNotNull(CroppedRegionCache.snapshot())

        CroppedRegionCache.clear()

        assertFalse(snapshot.isRecycled)
        assertEquals(0xFFAABBCC.toInt(), snapshot.getPixel(0, 0))
        snapshot.recycle()
        source.recycle()
    }

    private fun bitmap(color: Int): Bitmap =
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun currentSlot(): Bitmap {
        val field = CroppedRegionCache::class.java.getDeclaredField("slot").apply { isAccessible = true }
        return requireNotNull(field.get(CroppedRegionCache) as? Bitmap)
    }
}
