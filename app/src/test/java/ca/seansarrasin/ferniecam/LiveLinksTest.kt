package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    // vc12: YouTube live-stream cameras publish their video id plus the
    // grabber's liveness probe (shape as grab_snapshots.py publishes it).
    private val youtubeMeta = """
        {
          "captured_at_utc": "2026-12-17T09:15:00Z",
          "mean_luma": 75.2,
          "kind": "youtube",
          "youtube_id": "MGKJlITiEZA",
          "youtube_live": true
        }
    """.trimIndent()

    @Test
    fun parseLiveLink_youtube() {
        val link = LiveLinks.parseLiveLink(youtubeMeta)
        assertEquals(LiveLinks.Kind.YOUTUBE, link?.kind)
        assertEquals("MGKJlITiEZA", link?.url)
    }

    @Test
    fun parseLiveLink_hlsStillWinsOverYoutube() {
        val both = """{"hls_url": "https://x/playlist.m3u8", "youtube_id": "MGKJlITiEZA"}"""
        assertEquals(LiveLinks.Kind.HLS, LiveLinks.parseLiveLink(both)?.kind)
    }

    @Test
    fun parseYoutubeLive_trueFalseAbsentMalformed() {
        assertEquals(true, LiveLinks.parseYoutubeLive(youtubeMeta))
        assertEquals(
            false,
            LiveLinks.parseYoutubeLive("""{"youtube_id": "MGKJlITiEZA", "youtube_live": false}"""),
        )
        assertNull(LiveLinks.parseYoutubeLive(hlsMeta))
        assertNull(LiveLinks.parseYoutubeLive("""{"youtube_live": "true"}"""))
        assertNull(LiveLinks.parseYoutubeLive("""{"youtube_live": null}"""))
        assertNull(LiveLinks.parseYoutubeLive("{}"))
    }

    @Test
    fun parseMeta_carriesYoutubeLive() {
        assertEquals(true, LiveLinks.parseMeta(youtubeMeta).youtubeLive)
        assertEquals(
            false,
            LiveLinks.parseMeta("""{"youtube_live": false}""").youtubeLive,
        )
        assertNull(LiveLinks.parseMeta(hlsMeta).youtubeLive)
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

    // vc4: the grabber also publishes the Angelcam iframe URL so the app
    // can resolve a fresh playlist itself (shape as grab_snapshots.py
    // publishes it).
    private val angelcamMeta = """
        {
          "captured_at_utc": "2026-12-06T09:15:00Z",
          "mean_luma": 95.5,
          "hls_url": "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=abc123",
          "hls_fetched_at_utc": "2026-12-06T09:15:02Z",
          "iframe_url": "https://v.angelcam.com/iframe?v=9kyzn42ey4"
        }
    """.trimIndent()

    @Test
    fun parseIframeUrl_presentAndAbsent() {
        assertEquals(
            "https://v.angelcam.com/iframe?v=9kyzn42ey4",
            LiveLinks.parseIframeUrl(angelcamMeta),
        )
        assertNull(LiveLinks.parseIframeUrl(hlsMeta))
        assertNull(LiveLinks.parseIframeUrl(mjpegMeta))
        assertNull(LiveLinks.parseIframeUrl("{}"))
    }

    @Test
    fun isHlsStale_boundaries() {
        val fetchedAt = Instant.parse("2026-12-06T09:15:02Z")
        assertFalse(LiveLinks.isHlsStale(fetchedAt, fetchedAt.plusSeconds(59 * 60)))
        assertFalse(LiveLinks.isHlsStale(fetchedAt, fetchedAt.plusSeconds(60 * 60)))
        assertTrue(LiveLinks.isHlsStale(fetchedAt, fetchedAt.plusSeconds(61 * 60)))
        assertTrue(LiveLinks.isHlsStale(null, fetchedAt))
    }

    @Test
    fun shouldResolveFresh_decision() {
        val now = Instant.parse("2026-12-06T12:00:00Z")
        // Angelcam meta with a stale published link → resolve fresh.
        assertTrue(LiveLinks.shouldResolveFresh(LiveLinks.parseMeta(angelcamMeta), now))
        // Angelcam meta read within the hour → published link is fine.
        val freshAt = Instant.parse("2026-12-06T09:15:02Z").plusSeconds(30 * 60)
        assertFalse(LiveLinks.shouldResolveFresh(LiveLinks.parseMeta(angelcamMeta), freshAt))
        // No iframe URL published (other HLS streams, MJPEG) → never.
        assertFalse(LiveLinks.shouldResolveFresh(LiveLinks.parseMeta(hlsMeta), now))
        assertFalse(LiveLinks.shouldResolveFresh(LiveLinks.parseMeta(mjpegMeta), now))
    }

    @Test
    fun chooseLink_freshWinsElsePublished() {
        val published = LiveLinks.parseLiveLink(hlsMeta)
        val fresh = LiveLinks.chooseLink(published, "https://e1/fresh/playlist.m3u8?token=new")
        assertEquals(LiveLinks.Kind.HLS, fresh?.kind)
        assertEquals("https://e1/fresh/playlist.m3u8?token=new", fresh?.url)
        assertEquals(published, LiveLinks.chooseLink(published, null))
        assertNull(LiveLinks.chooseLink(null, null))
    }

    // ------------------------------------------------ vc18 proactive refresh

    private val vc18T0: Instant = Instant.parse("2026-12-31T12:00:00Z")
    private val vc18Iframe = "https://v.angelcam.com/iframe?v=9kyzn42ey4"
    private val vc18Published =
        "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=OLD"
    private val vc18Fresh =
        "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=NEW"

    /** An Angelcam resolved link stamped [ageSeconds] before vc18T0. */
    private fun vc18Angelcam(ageSeconds: Long, freshResolved: Boolean) = LiveLinks.ResolvedLink(
        link = LiveLinks.LiveLink(
            LiveLinks.Kind.HLS,
            if (freshResolved) vc18Fresh else vc18Published,
        ),
        info = LiveLinks.MetaInfo(
            link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, vc18Published),
            iframeUrl = vc18Iframe,
            hlsFetchedAt = vc18T0.minusSeconds(ageSeconds),
        ),
        resolvedAt = vc18T0.minusSeconds(ageSeconds),
        freshResolved = freshResolved,
    )

    @Test
    fun proactiveRefresh_thresholdIs100Minutes() {
        assertEquals(100L, LiveLinks.PROACTIVE_REFRESH_AGE_MINUTES)
    }

    @Test
    fun proactiveRefresh_freshAngelcam_firesAtAndPast100Minutes() {
        val threshold = LiveLinks.PROACTIVE_REFRESH_AGE_MINUTES * 60
        assertFalse(
            LiveLinks.shouldProactivelyRefresh(vc18Angelcam(threshold - 1, true), vc18T0)
        )
        assertTrue(
            LiveLinks.shouldProactivelyRefresh(vc18Angelcam(threshold, true), vc18T0)
        )
        assertTrue(
            LiveLinks.shouldProactivelyRefresh(vc18Angelcam(119 * 60, true), vc18T0)
        )
    }

    @Test
    fun proactiveRefresh_publishedAngelcam_alsoCarriesTheToken() {
        // A published (not fresh-resolved) Angelcam link carries the
        // same expiring token and the same iframe to re-resolve from.
        val threshold = LiveLinks.PROACTIVE_REFRESH_AGE_MINUTES * 60
        assertFalse(
            LiveLinks.shouldProactivelyRefresh(vc18Angelcam(threshold - 1, false), vc18T0)
        )
        assertTrue(
            LiveLinks.shouldProactivelyRefresh(vc18Angelcam(threshold, false), vc18T0)
        )
    }

    @Test
    fun proactiveRefresh_nonAngelcamHls_neverFires() {
        // No iframe published: nothing to re-resolve from, and the
        // link carries no known expiry.
        val plain = LiveLinks.ResolvedLink(
            link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, "https://cdn.example.com/x.m3u8"),
            info = LiveLinks.MetaInfo(
                link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, "https://cdn.example.com/x.m3u8"),
                iframeUrl = null,
                hlsFetchedAt = null,
            ),
            resolvedAt = vc18T0.minusSeconds(3 * 3600),
            freshResolved = false,
        )
        assertFalse(LiveLinks.shouldProactivelyRefresh(plain, vc18T0))
    }

    @Test
    fun proactiveRefresh_nonExpiringKinds_neverFire() {
        val old = vc18T0.minusSeconds(3 * 3600)
        val mjpeg = LiveLinks.ResolvedLink(
            link = LiveLinks.LiveLink(LiveLinks.Kind.MJPEG, "http://cam.example/video.mjpg"),
            info = LiveLinks.MetaInfo(null, vc18Iframe, null),
            resolvedAt = old,
            freshResolved = false,
        )
        assertFalse(LiveLinks.shouldProactivelyRefresh(mjpeg, vc18T0))
        val youtube = mjpeg.copy(
            link = LiveLinks.LiveLink(LiveLinks.Kind.YOUTUBE, "MGKJlITiEZA"),
        )
        assertFalse(LiveLinks.shouldProactivelyRefresh(youtube, vc18T0))
    }

    @Test
    fun proactiveRefresh_backwardsClock_neverFires() {
        val resolved = vc18Angelcam(0, freshResolved = true)
        assertFalse(
            LiveLinks.shouldProactivelyRefresh(resolved, vc18T0.minusSeconds(3600))
        )
    }
}
