package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class LiveLinksTest {

    // Shape exactly as scripts/grab_snapshots.py publishes it (json.dumps).
    private val hlsMeta = """
        {
          "captured_at_utc": "2026-12-05T09:15:00Z",
          "mean_luma": 97.6,
          "hls_url": "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=abc123",
          "hls_fetched_at_utc": "2026-12-05T09:15:02Z"
        }
    """.trimIndent()

    private val mjpegMeta = """
        {
          "captured_at_utc": "2026-12-05T09:15:00Z",
          "mean_luma": 101.9,
          "mjpeg_url": "http://184.68.127.82:89/mjpg/video.mjpg"
        }
    """.trimIndent()

    @Test
    fun parseLiveLink_hls() {
        val link = LiveLinks.parseLiveLink(hlsMeta)
        assertEquals(LiveLinks.Kind.HLS, link?.kind)
        assertEquals(
            "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=abc123",
            link?.url,
        )
    }

    @Test
    fun parseLiveLink_mjpeg() {
        val link = LiveLinks.parseLiveLink(mjpegMeta)
        assertEquals(LiveLinks.Kind.MJPEG, link?.kind)
        assertEquals("http://184.68.127.82:89/mjpg/video.mjpg", link?.url)
    }

    @Test
    fun parseLiveLink_hlsWinsWhenBothPresent() {
        val both = """{"hls_url": "https://x/playlist.m3u8", "mjpeg_url": "http://y/video.mjpg"}"""
        assertEquals(LiveLinks.Kind.HLS, LiveLinks.parseLiveLink(both)?.kind)
    }

    @Test
    fun parseLiveLink_absentOrMalformed() {
        assertNull(LiveLinks.parseLiveLink("""{"captured_at_utc": "2026-12-05T09:15:00Z"}"""))
        assertNull(LiveLinks.parseLiveLink("""{"hls_url": null}"""))
        assertNull(LiveLinks.parseLiveLink("""{"hls_url": ""}"""))
        assertNull(LiveLinks.parseLiveLink("not json at all"))
        assertNull(LiveLinks.parseLiveLink(""))
    }

    @Test
    fun extractString_unescapesJsonEscapes() {
        // json.dumps escapes non-ASCII as \uXXXX; URLs may also arrive with
        // escaped slashes from other producers.
        val json = """{"hls_url": "https:\/\/example.com\/a.m3u8?x=1\u0026y=2"}"""
        assertEquals(
            "https://example.com/a.m3u8?x=1&y=2",
            LiveLinks.extractString(json, "hls_url"),
        )
    }

    @Test
    fun parseHlsFetchedAt_validAndInvalid() {
        assertEquals(
            Instant.parse("2026-12-05T09:15:02Z"),
            LiveLinks.parseHlsFetchedAt(hlsMeta),
        )
        assertNull(LiveLinks.parseHlsFetchedAt(mjpegMeta))
        assertNull(LiveLinks.parseHlsFetchedAt("""{"hls_fetched_at_utc": "soon"}"""))
        assertNull(LiveLinks.parseHlsFetchedAt("{}"))
    }

    @Test
    fun retryLink_usesRefetchedMeta() {
        assertNull(LiveLinks.retryLink(null))
        assertNull(LiveLinks.retryLink("""{"captured_at_utc": "2026-12-05T09:15:00Z"}"""))
        val link = LiveLinks.retryLink(hlsMeta)
        assertEquals(LiveLinks.Kind.HLS, link?.kind)
    }
}
