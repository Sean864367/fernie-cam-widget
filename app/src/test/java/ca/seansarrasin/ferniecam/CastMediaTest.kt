package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc11: the Chromecast hand-over decision (CastMedia.plan) plus the
 * photo-refresh URL helper. The failure matrix these pin:
 *  - HLS feeds cast as live video with the exact resolved URL.
 *  - The MJPEG feed can never be handed to the Default Media Receiver
 *    as video; it degrades to the camera's snapshot photo, and to
 *    nothing when no snapshot URL exists.
 *  - Still-photo cameras cast their JPEG; without one, nothing.
 *  - Blank/missing URLs never produce a plan (no empty hand-overs).
 *  - Photo reloads must change the URL or caches serve the first
 *    frame forever.
 */
class CastMediaTest {

    private val hls = LiveLinks.LiveLink(
        LiveLinks.Kind.HLS, "https://example.com/live/playlist.m3u8?token=abc"
    )
    private val mjpeg = LiveLinks.LiveLink(
        LiveLinks.Kind.MJPEG, "http://184.68.127.82:89/mjpg/video.mjpg"
    )
    private val youtube = LiveLinks.LiveLink(
        LiveLinks.Kind.YOUTUBE, "MGKJlITiEZA"
    )
    private val snap = "https://example.com/snapshots/fernie-golf.jpg"

    @Test
    fun hlsFeedCastsAsVideoWithExactUrl() {
        val plan = CastMedia.plan(hls, isStillPhoto = false, imageUrl = snap)
        assertEquals(CastMedia.Plan.Video(hls.url), plan)
    }

    @Test
    fun mjpegFeedCastsAsSnapshotPhoto() {
        val plan = CastMedia.plan(mjpeg, isStillPhoto = false, imageUrl = snap)
        assertEquals(CastMedia.Plan.Photo(snap), plan)
    }

    @Test
    fun youtubeFeedCastsAsSnapshotPhoto() {
        // vc12: the Default Media Receiver cannot host the YouTube
        // embed; the TV gets the camera's snapshot — for these cams
        // the stream's current live thumbnail.
        val plan = CastMedia.plan(youtube, isStillPhoto = false, imageUrl = snap)
        assertEquals(CastMedia.Plan.Photo(snap), plan)
    }

    @Test
    fun youtubeFeedWithoutSnapshotCastsNothing() {
        assertEquals(
            CastMedia.Plan.None,
            CastMedia.plan(youtube, isStillPhoto = false, imageUrl = null),
        )
    }

    @Test
    fun mjpegFeedWithoutSnapshotCastsNothing() {
        assertEquals(
            CastMedia.Plan.None,
            CastMedia.plan(mjpeg, isStillPhoto = false, imageUrl = null),
        )
        assertEquals(
            CastMedia.Plan.None,
            CastMedia.plan(mjpeg, isStillPhoto = false, imageUrl = "  "),
        )
    }

    @Test
    fun stillPhotoCameraCastsItsJpeg() {
        val plan = CastMedia.plan(null, isStillPhoto = true, imageUrl = snap)
        assertEquals(CastMedia.Plan.Photo(snap), plan)
    }

    @Test
    fun stillPhotoCameraWithoutJpegCastsNothing() {
        assertEquals(
            CastMedia.Plan.None,
            CastMedia.plan(null, isStillPhoto = true, imageUrl = null),
        )
    }

    @Test
    fun noLinkAndNotStillCastsNothing() {
        assertEquals(
            CastMedia.Plan.None,
            CastMedia.plan(null, isStillPhoto = false, imageUrl = snap),
        )
    }

    @Test
    fun blankHlsUrlCastsNothing() {
        val blank = LiveLinks.LiveLink(LiveLinks.Kind.HLS, "   ")
        assertEquals(
            CastMedia.Plan.None,
            CastMedia.plan(blank, isStillPhoto = false, imageUrl = snap),
        )
    }

    @Test
    fun refreshedUrlAppendsTimestamp() {
        assertEquals(
            "https://example.com/a.jpg?t=1234",
            CastMedia.refreshedUrl("https://example.com/a.jpg", 1234L),
        )
        assertEquals(
            "https://example.com/a.jpg?x=1&t=99",
            CastMedia.refreshedUrl("https://example.com/a.jpg?x=1", 99L),
        )
    }

    @Test
    fun mediaIdsDistinguishVideoAndPhotoPerStream() {
        assertTrue(CastMedia.videoMediaId("fernie-golf") != CastMedia.photoMediaId("fernie-golf"))
        assertEquals("fernie-golf:video", CastMedia.videoMediaId("fernie-golf"))
        assertEquals("fernie-golf:photo", CastMedia.photoMediaId("fernie-golf"))
    }
}
