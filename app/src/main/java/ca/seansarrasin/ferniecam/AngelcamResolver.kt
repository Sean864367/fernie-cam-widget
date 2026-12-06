package ca.seansarrasin.ferniecam

/**
 * Angelcam playlist resolution (no Android APIs; JVM-unit-tested).
 *
 * Mirrors angelcam_playlist_url in scripts/grab_snapshots.py: the
 * Angelcam iframe page embeds the current HLS playlist URL JS-escaped
 * (\/ and \uXXXX sequences). The snapshot grabber publishes that URL in
 * the stream's meta JSON, but the Angelcam token lives only ~2 h while
 * the snapshot workflow effectively runs every ~6–8 h, so the published
 * URL is usually expired. Since vc4 the meta also carries the iframe
 * page URL, and the app fetches that page itself to extract a fresh
 * playlist URL (see LiveLinks.shouldResolveFresh).
 */
object AngelcamResolver {

    private val PLAYLIST_URL =
        Regex("""https://[^\s"']+?playlist\.m3u8\?token=[^\s"']+""")

    private val UNICODE_ESCAPE = Regex("""\\u([0-9a-fA-F]{4})""")

    /** The first HLS playlist URL in an Angelcam iframe page; null if none. */
    fun extractPlaylistUrl(pageHtml: String): String? {
        val unescaped = pageHtml
            .replace("\\/", "/")
            .replace(UNICODE_ESCAPE) { match ->
                match.groupValues[1].toInt(16).toChar().toString()
            }
        return PLAYLIST_URL.find(unescaped)?.value
    }
}
