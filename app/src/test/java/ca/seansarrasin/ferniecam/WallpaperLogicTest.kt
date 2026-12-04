package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperLogicTest {

    // ------------------------------------------------------------ crop math

    @Test
    fun crop_landscapeFrameIntoPortraitScreen() {
        // 1920x1080 frame onto a 1080x2400 phone screen: crop left/right.
        val r = WallpaperLogic.centerCropSrcRect(1920, 1080, 1080, 2400)
        assertEquals(WallpaperLogic.CropRect(717, 0, 1203, 1080), r)
        assertEquals(486, r.width)
        assertEquals(1080, r.height)
    }

    @Test
    fun crop_portraitFrameIntoLandscapeScreen() {
        // 1080x1920 frame onto a 1920x1080 screen: crop top/bottom.
        val r = WallpaperLogic.centerCropSrcRect(1080, 1920, 1920, 1080)
        assertEquals(WallpaperLogic.CropRect(0, 656, 1080, 1263), r)
        assertEquals(1080, r.width)
        assertEquals(607, r.height)
    }

    @Test
    fun crop_sameAspectKeepsWholeFrame() {
        val r = WallpaperLogic.centerCropSrcRect(1920, 1080, 960, 540)
        assertEquals(WallpaperLogic.CropRect(0, 0, 1920, 1080), r)
    }

    @Test
    fun crop_squareDestinationFromLandscape() {
        val r = WallpaperLogic.centerCropSrcRect(1920, 1080, 500, 500)
        assertEquals(WallpaperLogic.CropRect(420, 0, 1500, 1080), r)
    }

    @Test
    fun crop_isAlwaysCentredAndInsideSource() {
        val cases = listOf(
            intArrayOf(4000, 3000, 1080, 2400),
            intArrayOf(640, 480, 1440, 3200),
            intArrayOf(960, 540, 1080, 1080),
            intArrayOf(100, 4000, 2400, 1080),
        )
        for ((srcW, srcH, dstW, dstH) in cases) {
            val r = WallpaperLogic.centerCropSrcRect(srcW, srcH, dstW, dstH)
            assertTrue("left in range", r.left >= 0 && r.left < srcW)
            assertTrue("right in range", r.right <= srcW && r.right > r.left)
            assertTrue("top in range", r.top >= 0 && r.top < srcH)
            assertTrue("bottom in range", r.bottom <= srcH && r.bottom > r.top)
            // Centred: the margins on both sides differ by at most 1 px.
            assertTrue(
                "horizontally centred",
                kotlin.math.abs((r.left) - (srcW - r.right)) <= 1,
            )
            assertTrue(
                "vertically centred",
                kotlin.math.abs((r.top) - (srcH - r.bottom)) <= 1,
            )
        }
    }

    // -------------------------------------------------------- refresh policy

    private val interval = WallpaperLogic.REFRESH_INTERVAL_MILLIS
    private val t0 = 1_000_000_000L

    @Test
    fun fetch_whenNoFrameYet() {
        assertTrue(WallpaperLogic.shouldFetch("a", "a", false, t0, t0))
        assertTrue(WallpaperLogic.shouldFetch(null, "a", false, 0L, t0))
    }

    @Test
    fun fetch_whenStreamChanged_evenIfRecent() {
        // The wallpaper follows the picker immediately, interval or not.
        assertTrue(WallpaperLogic.shouldFetch("a", "b", true, t0, t0 + 60_000L))
    }

    @Test
    fun noFetch_whenSameStreamAndFresh() {
        assertFalse(
            WallpaperLogic.shouldFetch("a", "a", true, t0, t0 + interval - 1)
        )
    }

    @Test
    fun fetch_whenIntervalElapsed() {
        assertTrue(WallpaperLogic.shouldFetch("a", "a", true, t0, t0 + interval))
        assertTrue(
            WallpaperLogic.shouldFetch("a", "a", true, t0, t0 + interval * 3)
        )
    }

    @Test
    fun fetch_whenNeverFetchedButHasFrame() {
        // Defensive: a frame with no fetch timestamp (e.g. state restored)
        // is refreshed once rather than trusted forever.
        assertTrue(WallpaperLogic.shouldFetch("a", "a", true, 0L, t0))
    }
}
