package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class LiveLinkCacheTest {

    private val t0: Instant = Instant.parse("2026-12-12T12:00:00Z")
    private val metaA = "https://example.com/a.json"
    private val metaB = "https://example.com/b.json"

    private fun info(url: String) = LiveLinks.MetaInfo(
        link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, url),
        iframeUrl = null,
        hlsFetchedAt = t0,
    )

    @Test
    fun get_afterPut_returnsInfo() {
        val cache = LiveLinkCache()
        cache.put(metaA, info("https://cdn.example.com/a.m3u8"), t0)
        assertEquals(info("https://cdn.example.com/a.m3u8"), cache.get(metaA, t0.plusSeconds(60)))
    }

    @Test
    fun get_missing_returnsNull() {
        assertNull(LiveLinkCache().get(metaA, t0))
    }

    @Test
    fun get_expiredAtTtl_returnsNull() {
        // Separate caches per assertion: an expired read evicts the
        // entry, so the inside-TTL check needs its own instance.
        val expired = LiveLinkCache()
        expired.put(metaA, info("https://cdn.example.com/a.m3u8"), t0)
        assertNull(expired.get(metaA, t0.plusSeconds(LiveLinkCache.TTL_SECONDS)))

        val fresh = LiveLinkCache()
        fresh.put(metaA, info("https://cdn.example.com/a.m3u8"), t0)
        assertEquals(
            info("https://cdn.example.com/a.m3u8"),
            fresh.get(metaA, t0.plusSeconds(LiveLinkCache.TTL_SECONDS - 1)),
        )
    }

    @Test
    fun put_overwrites_andKeysDoNotCollide() {
        val cache = LiveLinkCache()
        cache.put(metaA, info("https://cdn.example.com/old.m3u8"), t0)
        cache.put(metaB, info("https://cdn.example.com/b.m3u8"), t0)
        cache.put(metaA, info("https://cdn.example.com/new.m3u8"), t0.plusSeconds(5))
        assertEquals(
            "https://cdn.example.com/new.m3u8",
            cache.get(metaA, t0.plusSeconds(6))?.link?.url,
        )
        assertEquals(
            "https://cdn.example.com/b.m3u8",
            cache.get(metaB, t0.plusSeconds(6))?.link?.url,
        )
    }

    @Test
    fun clear_empties() {
        val cache = LiveLinkCache()
        cache.put(metaA, info("https://cdn.example.com/a.m3u8"), t0)
        cache.clear()
        assertNull(cache.get(metaA, t0))
    }
}
