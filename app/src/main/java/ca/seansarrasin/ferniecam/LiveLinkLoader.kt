package ca.seansarrasin.ferniecam

import java.time.Instant

/**
 * Blocking live-link loading shared by the fullscreen player
 * (PlayerActivity) and the picker preview (MainActivity) since vc4.
 * All functions do network I/O — call them off the main thread. The
 * decisions (which link, whether a fresh Angelcam resolve is needed)
 * live in the pure, unit-tested LiveLinks / AngelcamResolver objects.
 *
 * vc9: successful meta reads are kept in a process-wide LiveLinkCache
 * (see LiveLinks.kt). MainActivity pre-warms the cache for every live
 * server stream when the app opens, so a tap on any camera — above
 * all the slow Nest/Powderkeg chain — reuses the resolved link
 * instead of paying a cold meta fetch before playback can even start.
 * Callers that must re-read the meta (the player's error recovery)
 * pass allowCache = false; a fresh read replaces the cached entry.
 */
object LiveLinkLoader {

    /** One meta JSON read, raw and parsed. */
    data class LoadedMeta(val json: String, val info: LiveLinks.MetaInfo)

    /** Process-wide resolved-meta cache (the vc9 pre-warm target). */
    val cache = LiveLinkCache()

    /**
     * Download and parse a stream's meta JSON; null when the read
     * fails. With [allowCache] (the default) a fresh-enough cached
     * entry is returned without any network I/O — its [LoadedMeta.json]
     * is empty in that case; callers use the parsed info only.
     */
    fun fetchMeta(metaUrl: String, allowCache: Boolean = true): LoadedMeta? {
        if (allowCache) {
            cache.get(metaUrl, Instant.now())?.let { return LoadedMeta("", it) }
        }
        val json = SnapshotFetcher.download("$metaUrl?t=${System.currentTimeMillis()}")
            ?.toString(Charsets.UTF_8) ?: return null
        val loaded = LoadedMeta(json, LiveLinks.parseMeta(json))
        cache.put(metaUrl, loaded.info, Instant.now())
        return loaded
    }

    /**
     * Resolve a fresh Angelcam playlist URL from the iframe page;
     * null on any failure (caller keeps the published link).
     */
    fun resolveFreshPlaylist(iframeUrl: String): String? {
        val html = SnapshotFetcher.download(iframeUrl)
            ?.toString(Charsets.UTF_8) ?: return null
        return AngelcamResolver.extractPlaylistUrl(html)
    }
}
