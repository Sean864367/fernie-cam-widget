package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc19: the live-thumbnail decision (see ThumbPreviews and
 * docs/live-thumbnails-spec.md). Only server streams with a
 * directly playable feed get a moving thumbnail — the five
 * HLS/MJPEG cameras. YouTube cameras keep their (already current)
 * snapshot thumbnails, still-photo cameras stay stills, and
 * user-added streams stay snapshot-only. At most three thumbnails
 * play at once, visible rows only, the active camera excluded,
 * and a thumbnail that fails is never retried in the list.
 */
class ThumbPreviewsTest {

    private fun server(id: String, kind: String) = CamStream(
        id = id,
        name = id,
        pageUrl = "https://example.com/$id",
        imageUrl = "https://example.com/$id.jpg",
        metaUrl = "https://example.com/$id.json",
        removable = false,
        kind = kind,
    )

    private fun local(id: String) = CamStream(
        id = id,
        name = id,
        pageUrl = "https://example.com/$id",
        imageUrl = "https://example.com/$id",
        metaUrl = null,
        removable = true,
    )

    // ------------------------------------------------------ eligibility

    @Test
    fun eligible_directPlayServerKinds() {
        assertTrue(ThumbPreviews.isEligible(server("fernie-fox", "angelcam")))
        assertTrue(ThumbPreviews.isEligible(server("fernie-golf", "mjpeg")))
        assertTrue(ThumbPreviews.isEligible(server("pass-powderkeg", "hls")))
        assertTrue(ThumbPreviews.isEligible(server("lethbridge-water-tower", "hls")))
        assertTrue(ThumbPreviews.isEligible(server("whoop-up-drive", "hls")))
        // A server entry with no kind defaults to a live stream.
        assertTrue(ThumbPreviews.isEligible(server("x", CamStream.KIND_LIVE)))
    }

    @Test
    fun notEligible_stillPhotos() {
        assertFalse(ThumbPreviews.isEligible(server("fernie-alpine-cedar-bowl", "image")))
        assertFalse(ThumbPreviews.isEligible(server("turtle-mountain-south-peak", "image")))
    }

    @Test
    fun notEligible_youtubeCams() {
        assertFalse(ThumbPreviews.isEligible(server("fernie-alpine-griz", "youtube")))
        assertFalse(ThumbPreviews.isEligible(server("fernie-alpine-lizard-bowl", "youtube")))
        assertFalse(ThumbPreviews.isEligible(server("fernie-alpine-white-pass", "youtube")))
        assertFalse(ThumbPreviews.isEligible(server("st-eugene", "youtube")))
    }

    @Test
    fun notEligible_userAddedStreams() {
        // No server meta → no resolved link to play; select-only.
        assertFalse(ThumbPreviews.isEligible(local("mine")))
    }

    // --------------------------------------------------- playable kind

    @Test
    fun playbackFor_mapsPlayableKinds() {
        assertEquals(
            ThumbPreviews.Playback.HLS,
            ThumbPreviews.playbackFor(LiveLinks.LiveLink(LiveLinks.Kind.HLS, "https://x/y.m3u8")),
        )
        assertEquals(
            ThumbPreviews.Playback.MJPEG,
            ThumbPreviews.playbackFor(LiveLinks.LiveLink(LiveLinks.Kind.MJPEG, "http://x/video.mjpg")),
        )
    }

    @Test
    fun playbackFor_youtubeAndMissingLinksStaySnapshot() {
        assertNull(
            ThumbPreviews.playbackFor(LiveLinks.LiveLink(LiveLinks.Kind.YOUTUBE, "MGKJlITiEZA"))
        )
        assertNull(ThumbPreviews.playbackFor(null))
    }

    @Test
    fun videoCap_is320x180() {
        assertEquals(320, ThumbPreviews.MAX_VIDEO_WIDTH)
        assertEquals(180, ThumbPreviews.MAX_VIDEO_HEIGHT)
    }

    // ------------------------------------------------------- selection

    private val order = listOf("a", "b", "c", "d", "e")
    private val allEligible = order.toSet()
    private val allVisible = order.toSet()

    @Test
    fun cap_isThreeByDefault() {
        assertEquals(3, ThumbPreviews.MAX_CONCURRENT)
        assertEquals(
            listOf("a", "b", "c"),
            ThumbPreviews.selectPlaying(order, allEligible, allVisible, activeId = null, failedIds = emptySet()),
        )
    }

    @Test
    fun selection_followsListOrderNotSetOrder() {
        val picked = ThumbPreviews.selectPlaying(
            listOf("e", "d", "c", "b", "a"),
            allEligible, allVisible, activeId = null, failedIds = emptySet(),
        )
        assertEquals(listOf("e", "d", "c"), picked)
    }

    @Test
    fun selection_excludesTheActiveCamera() {
        // The hero already plays the active camera live.
        assertEquals(
            listOf("b", "c", "d"),
            ThumbPreviews.selectPlaying(order, allEligible, allVisible, activeId = "a", failedIds = emptySet()),
        )
    }

    @Test
    fun selection_excludesOffScreenRows() {
        assertEquals(
            listOf("d", "e"),
            ThumbPreviews.selectPlaying(
                order, allEligible, visibleIds = setOf("d", "e"),
                activeId = null, failedIds = emptySet(),
            ),
        )
    }

    @Test
    fun selection_excludesIneligibleAndFailed() {
        assertEquals(
            listOf("c", "e"),
            ThumbPreviews.selectPlaying(
                order,
                eligibleIds = setOf("b", "c", "e"),
                visibleIds = allVisible,
                activeId = null,
                failedIds = setOf("b"),
            ),
        )
    }

    @Test
    fun selection_emptyWhenNothingQualifies() {
        assertTrue(
            ThumbPreviews.selectPlaying(
                order, allEligible, visibleIds = emptySet(),
                activeId = null, failedIds = emptySet(),
            ).isEmpty()
        )
        assertTrue(
            ThumbPreviews.selectPlaying(
                emptyList(), allEligible, allVisible,
                activeId = null, failedIds = emptySet(),
            ).isEmpty()
        )
    }

    @Test
    fun selection_customAndNonPositiveCaps() {
        assertEquals(
            listOf("a"),
            ThumbPreviews.selectPlaying(
                order, allEligible, allVisible,
                activeId = null, failedIds = emptySet(), maxConcurrent = 1,
            ),
        )
        assertTrue(
            ThumbPreviews.selectPlaying(
                order, allEligible, allVisible,
                activeId = null, failedIds = emptySet(), maxConcurrent = 0,
            ).isEmpty()
        )
    }

    // -------------------------------------------------- failure policy

    @Test
    fun pool_failureRemovesTheRowUntilCleared() {
        val pool = ThumbPreviews.Pool()
        assertEquals(
            listOf("a", "b", "c"),
            pool.playing(order, allEligible, allVisible, activeId = null),
        )
        pool.onFailure("a")
        assertEquals(setOf("a"), pool.failedIds())
        // No retry in the list: the failed row drops out and the
        // next eligible row takes its slot.
        assertEquals(
            listOf("b", "c", "d"),
            pool.playing(order, allEligible, allVisible, activeId = null),
        )
        // A reload clears the failure set; the row may play again.
        pool.clearFailures()
        assertTrue(pool.failedIds().isEmpty())
        assertEquals(
            listOf("a", "b", "c"),
            pool.playing(order, allEligible, allVisible, activeId = null),
        )
    }

    @Test
    fun pool_unknownFailureIsHarmless() {
        val pool = ThumbPreviews.Pool()
        pool.onFailure("not-a-row")
        assertEquals(setOf("not-a-row"), pool.failedIds())
        assertEquals(
            listOf("a", "b", "c"),
            pool.playing(order, allEligible, allVisible, activeId = null),
        )
    }
}
