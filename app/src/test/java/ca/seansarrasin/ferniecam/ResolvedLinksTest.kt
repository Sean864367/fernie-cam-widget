package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * vc13: the resolved-link layer. Sean's complaint was that the first
 * tap on a camera — Fernie Fox above all — spent its time on network
 * work (meta fetch, then the Angelcam iframe fetch) before playback
 * could even start. vc13 resolves the FINAL playable link at app-open
 * time (MainActivity pre-warm) and caches it here; the player then
 * starts from the cache with zero network calls. These tests pin the
 * resolution decisions and the trust windows that decide when a
 * cached link may be played immediately.
 */
class ResolvedLinksTest {

    private val t0: Instant = Instant.parse("2026-12-20T12:00:00Z")
    private val metaA = "https://example.com/fernie-fox.json"
    private val metaB = "https://example.com/golf.json"

    private val publishedUrl = "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=OLD"
    private val freshUrl = "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=NEW"
    private val iframeUrl = "https://v.angelcam.com/iframe?v=9kyzn42ey4"

    /** Angelcam meta whose published link was resolved [ageSeconds] before t0. */
    private fun angelcamInfo(ageSeconds: Long) = LiveLinks.MetaInfo(
        link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, publishedUrl),
        iframeUrl = iframeUrl,
        hlsFetchedAt = t0.minusSeconds(ageSeconds),
    )

    // ------------------------------------------------- resolveFinalLink

    @Test
    fun resolveFinalLink_angelcamStale_freshWinsStampedNow() {
        val resolved = LiveLinks.resolveFinalLink(angelcamInfo(3 * 3600), freshUrl, t0)
        assertEquals(freshUrl, resolved?.link?.url)
        assertEquals(LiveLinks.Kind.HLS, resolved?.link?.kind)
        assertEquals(t0, resolved?.resolvedAt)
        assertTrue(resolved?.freshResolved == true)
        // A just-resolved fresh link must be playable immediately.
        assertTrue(LiveLinks.isResolvedUsable(resolved!!, t0, t0))
    }

    @Test
    fun resolveFinalLink_angelcamStale_freshFailed_fallsBackButUntrusted() {
        val resolved = LiveLinks.resolveFinalLink(angelcamInfo(3 * 3600), null, t0)
        // The published link is still returned (the player's slow path
        // may play it), but it keeps its stale resolution stamp, so
        // the trust check rejects it for the zero-network fast path.
        assertEquals(publishedUrl, resolved?.link?.url)
        assertEquals(t0.minusSeconds(3 * 3600), resolved?.resolvedAt)
        assertFalse(resolved?.freshResolved == true)
        assertFalse(LiveLinks.isResolvedUsable(resolved!!, t0, t0))
    }

    @Test
    fun resolveFinalLink_angelcamFresh_publishedStampedWithItsOwnTime() {
        val resolved = LiveLinks.resolveFinalLink(angelcamInfo(30 * 60), null, t0)
        assertEquals(publishedUrl, resolved?.link?.url)
        assertEquals(t0.minusSeconds(30 * 60), resolved?.resolvedAt)
        assertFalse(resolved?.freshResolved == true)
    }

    @Test
    fun resolveFinalLink_noLink_returnsNull() {
        val info = LiveLinks.MetaInfo(link = null, iframeUrl = null, hlsFetchedAt = null)
        assertNull(LiveLinks.resolveFinalLink(info, null, t0))
        assertNull(LiveLinks.resolveFinalLink(info, freshUrl, t0))
    }

    @Test
    fun resolveFinalLink_mjpeg_stampedNow() {
        val info = LiveLinks.MetaInfo(
            link = LiveLinks.LiveLink(LiveLinks.Kind.MJPEG, "http://cam.example/video.mjpg"),
            iframeUrl = null,
            hlsFetchedAt = null,
        )
        val resolved = LiveLinks.resolveFinalLink(info, null, t0)
        assertEquals("http://cam.example/video.mjpg", resolved?.link?.url)
        assertEquals(t0, resolved?.resolvedAt)
        assertFalse(resolved?.freshResolved == true)
    }

    @Test
    fun resolveFinalLink_youtube_stampedNow() {
        val info = LiveLinks.MetaInfo(
            link = LiveLinks.LiveLink(LiveLinks.Kind.YOUTUBE, "MGKJlITiEZA"),
            iframeUrl = null,
            hlsFetchedAt = null,
            youtubeLive = true,
        )
        val resolved = LiveLinks.resolveFinalLink(info, null, t0)
        assertEquals(LiveLinks.Kind.YOUTUBE, resolved?.link?.kind)
        assertEquals(t0, resolved?.resolvedAt)
        assertEquals(true, resolved?.info?.youtubeLive)
    }

    @Test
    fun resolveFinalLink_hlsWithoutTimestampOrIframe_stampedNow() {
        // Non-Angelcam HLS whose grabber published no resolution time:
        // there is no iframe to resolve from, so the link is stamped
        // with the resolution time and trusted like a fresh one; if
        // it has actually expired, playback errors and the player's
        // recovery ladder re-reads the meta (pre-vc13 behaviour).
        val info = LiveLinks.MetaInfo(
            link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, "https://cdn.example.com/x.m3u8"),
            iframeUrl = null,
            hlsFetchedAt = null,
        )
        val resolved = LiveLinks.resolveFinalLink(info, null, t0)
        assertEquals(t0, resolved?.resolvedAt)
        assertTrue(LiveLinks.isResolvedUsable(resolved!!, t0, t0))
    }

    // ------------------------------------------------- isResolvedUsable

    @Test
    fun isResolvedUsable_hlsBoundary_matchesStalenessThreshold() {
        // The trust window is the existing isHlsStale rule: a link
        // resolved exactly 60 minutes ago is still trusted; one
        // second past that it is not.
        val atBoundary = LiveLinks.resolveFinalLink(angelcamInfo(60 * 60), null, t0)
        assertTrue(LiveLinks.isResolvedUsable(atBoundary!!, t0, t0))

        val justPast = LiveLinks.ResolvedLink(
            link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, publishedUrl),
            info = angelcamInfo(0),
            resolvedAt = t0.minusSeconds(60 * 60 + 1),
            freshResolved = false,
        )
        assertFalse(LiveLinks.isResolvedUsable(justPast, t0, t0))
    }

    @Test
    fun isResolvedUsable_hlsAgesFromResolutionNotStorage() {
        // Stored recently but resolved long ago (the Angelcam
        // fallback case): unusable. Resolved recently but stored at
        // the same moment: usable — HLS trust follows resolvedAt.
        val resolved = LiveLinks.ResolvedLink(
            link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, freshUrl),
            info = angelcamInfo(0),
            resolvedAt = t0.minusSeconds(59 * 60),
            freshResolved = true,
        )
        assertTrue(LiveLinks.isResolvedUsable(resolved, t0, t0))
        assertFalse(
            LiveLinks.isResolvedUsable(
                resolved, t0, t0.plusSeconds(61),
            )
        )
    }

    @Test
    fun isResolvedUsable_mjpegAndYoutube_followCacheTtl() {
        val mjpeg = LiveLinks.ResolvedLink(
            link = LiveLinks.LiveLink(LiveLinks.Kind.MJPEG, "http://cam.example/video.mjpg"),
            info = LiveLinks.MetaInfo(null, null, null),
            resolvedAt = t0,
            freshResolved = false,
        )
        assertTrue(
            LiveLinks.isResolvedUsable(mjpeg, t0, t0.plusSeconds(ResolvedLinkCache.TTL_SECONDS - 1))
        )
        assertFalse(
            LiveLinks.isResolvedUsable(mjpeg, t0, t0.plusSeconds(ResolvedLinkCache.TTL_SECONDS))
        )

        val youtube = mjpeg.copy(
            link = LiveLinks.LiveLink(LiveLinks.Kind.YOUTUBE, "MGKJlITiEZA"),
        )
        assertTrue(
            LiveLinks.isResolvedUsable(youtube, t0, t0.plusSeconds(ResolvedLinkCache.TTL_SECONDS - 1))
        )
        assertFalse(
            LiveLinks.isResolvedUsable(youtube, t0, t0.plusSeconds(ResolvedLinkCache.TTL_SECONDS))
        )
    }

    // ------------------------------------------------- ResolvedLinkCache

    @Test
    fun cache_putThenGet_returnsResolved() {
        val cache = ResolvedLinkCache()
        val resolved = LiveLinks.resolveFinalLink(angelcamInfo(10 * 60), null, t0)!!
        cache.put(metaA, resolved, t0)
        assertEquals(resolved, cache.get(metaA, t0.plusSeconds(60)))
    }

    @Test
    fun cache_getMissing_returnsNull() {
        assertNull(ResolvedLinkCache().get(metaA, t0))
    }

    @Test
    fun cache_getUntrustedHls_evictsAndReturnsNull() {
        val cache = ResolvedLinkCache()
        val stale = LiveLinks.resolveFinalLink(angelcamInfo(3 * 3600), null, t0)!!
        cache.put(metaA, stale, t0)
        assertNull(cache.get(metaA, t0))
        // Evicted, not just hidden: a later put of a good link works.
        val good = LiveLinks.resolveFinalLink(angelcamInfo(0), freshUrl, t0)!!
        cache.put(metaA, good, t0)
        assertEquals(good, cache.get(metaA, t0))
    }

    @Test
    fun cache_putOverwrites_andKeysDoNotCollide() {
        val cache = ResolvedLinkCache()
        val first = LiveLinks.resolveFinalLink(angelcamInfo(10 * 60), null, t0)!!
        val second = LiveLinks.resolveFinalLink(angelcamInfo(0), freshUrl, t0)!!
        val other = LiveLinks.ResolvedLink(
            link = LiveLinks.LiveLink(LiveLinks.Kind.MJPEG, "http://cam.example/video.mjpg"),
            info = LiveLinks.MetaInfo(null, null, null),
            resolvedAt = t0,
            freshResolved = false,
        )
        cache.put(metaA, first, t0)
        cache.put(metaB, other, t0)
        cache.put(metaA, second, t0.plusSeconds(5))
        assertEquals(second, cache.get(metaA, t0.plusSeconds(6)))
        assertEquals(other, cache.get(metaB, t0.plusSeconds(6)))
    }

    @Test
    fun cache_remove_evictsOnlyThatKey() {
        val cache = ResolvedLinkCache()
        val a = LiveLinks.resolveFinalLink(angelcamInfo(0), freshUrl, t0)!!
        val b = LiveLinks.resolveFinalLink(angelcamInfo(10 * 60), null, t0)!!
        cache.put(metaA, a, t0)
        cache.put(metaB, b, t0)
        cache.remove(metaA)
        assertNull(cache.get(metaA, t0))
        assertEquals(b, cache.get(metaB, t0))
    }

    @Test
    fun cache_clear_empties() {
        val cache = ResolvedLinkCache()
        cache.put(metaA, LiveLinks.resolveFinalLink(angelcamInfo(0), freshUrl, t0)!!, t0)
        cache.clear()
        assertNull(cache.get(metaA, t0))
    }

    // ------------------------------------------------- vc14 preview policy

    @Test
    fun previewRestart_sameCameraConnecting_leftAlone() {
        // Reload phases re-render the list; restarting the same
        // camera's preview killed the slow-connecting Fox preview
        // before its first frame and restored the snapshot.
        assertFalse(LiveLinks.previewRestartNeeded("fernie-fox", "fernie-fox", false))
    }

    @Test
    fun previewRestart_differentOrNoCamera_restarts() {
        assertTrue(LiveLinks.previewRestartNeeded("fernie-fox", "fernie-golf", false))
        assertTrue(LiveLinks.previewRestartNeeded(null, "fernie-fox", false))
    }

    @Test
    fun previewRestart_bypass_alwaysRestarts() {
        // Hero refresh and the error retry must restart even the
        // same camera's preview.
        assertTrue(LiveLinks.previewRestartNeeded("fernie-fox", "fernie-fox", true))
    }

    @Test
    fun previewRetry_exactlyOnce() {
        assertTrue(LiveLinks.previewRetryAllowed(0))
        assertFalse(LiveLinks.previewRetryAllowed(1))
        assertFalse(LiveLinks.previewRetryAllowed(2))
    }
}
