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
 *
 * vc13: [resolveLink] runs the WHOLE resolution — meta read plus the
 * Angelcam fresh-playlist resolve when the published link is stale —
 * and caches the final link in [resolvedCache]. MainActivity's
 * pre-warm calls it for every live stream at app-open time, so by
 * the time Sean taps a camera the playable link is already sitting
 * in the cache and PlayerActivity starts with zero network calls
 * (see [cachedResolvedLink]).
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

    /** vc13: process-wide cache of final resolved links (pre-warm target). */
    val resolvedCache = ResolvedLinkCache()

    /**
     * vc13: the pre-resolved final link for a stream when one is
     * cached and still inside its trust window; null otherwise. Pure
     * cache read — no network I/O, safe on the main thread.
     */
    fun cachedResolvedLink(metaUrl: String): LiveLinks.ResolvedLink? =
        resolvedCache.get(metaUrl, Instant.now())

    /**
     * vc13: full link resolution for one stream — read the meta (the
     * meta cache is honoured unless [allowCache] is false), resolve a
     * fresh Angelcam playlist when the published link is stale, fold
     * the result into the final link and cache it in [resolvedCache].
     * Null when the meta cannot be read or carries no playable link.
     * Blocking network I/O — call off the main thread.
     */
    fun resolveLink(metaUrl: String, allowCache: Boolean = true): LiveLinks.ResolvedLink? {
        val loaded = fetchMeta(metaUrl, allowCache = allowCache) ?: return null
        val now = Instant.now()
        val fresh = if (LiveLinks.shouldResolveFresh(loaded.info, now)) {
            loaded.info.iframeUrl?.let { resolveFreshPlaylist(it) }
        } else {
            null
        }
        val resolved = LiveLinks.resolveFinalLink(loaded.info, fresh, now) ?: return null
        resolvedCache.put(metaUrl, resolved, now)
        return resolved
    }
}
