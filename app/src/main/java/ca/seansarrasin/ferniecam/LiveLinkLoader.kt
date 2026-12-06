package ca.seansarrasin.ferniecam

/**
 * Blocking live-link loading shared by the fullscreen player
 * (PlayerActivity) and the picker preview (MainActivity) since vc4.
 * All functions do network I/O — call them off the main thread. The
 * decisions (which link, whether a fresh Angelcam resolve is needed)
 * live in the pure, unit-tested LiveLinks / AngelcamResolver objects.
 */
object LiveLinkLoader {

    /** One meta JSON read, raw and parsed. */
    data class LoadedMeta(val json: String, val info: LiveLinks.MetaInfo)

    /** Download and parse a stream's meta JSON; null when the read fails. */
    fun fetchMeta(metaUrl: String): LoadedMeta? {
        val json = SnapshotFetcher.download("$metaUrl?t=${System.currentTimeMillis()}")
            ?.toString(Charsets.UTF_8) ?: return null
        return LoadedMeta(json, LiveLinks.parseMeta(json))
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
