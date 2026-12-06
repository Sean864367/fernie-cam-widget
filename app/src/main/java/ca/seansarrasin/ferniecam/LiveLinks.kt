package ca.seansarrasin.ferniecam

import java.time.Instant

/**
 * Live-playback link logic (no Android APIs; JVM-unit-tested).
 *
 * The snapshot grabber publishes, per server stream, a meta JSON
 * (<id>.json on the snapshot branch). vc3 adds the stream's current
 * live-playback URL to that JSON:
 *   "hls_url": "https://…/playlist.m3u8?…"   (HLS streams)
 *   "hls_fetched_at_utc": "2026-12-05T…"     (when that URL was resolved)
 *   "mjpeg_url": "http://…/video.mjpg"       (the direct-MJPEG camera)
 * The player re-reads the JSON when it opens — HLS URLs expire (the
 * Angelcam JWT lives ~2 h, the HDOnTap URL is signed) — and once more
 * after a playback error before falling back to the stream's web page.
 */
object LiveLinks {

    enum class Kind { HLS, MJPEG }

    data class LiveLink(val kind: Kind, val url: String)

    /** Extract a string field from the flat meta JSON; null if absent/blank/not a string. */
    fun extractString(json: String, key: String): String? {
        val match = Regex(
            "\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\""
        ).find(json) ?: return null
        val value = Streams.unescapeJsonString(match.groupValues[1]).trim()
        return value.takeIf { it.isNotEmpty() }
    }

    /** The playable live link in a stream's meta JSON; HLS wins if both are present. */
    fun parseLiveLink(json: String): LiveLink? {
        extractString(json, "hls_url")?.let { return LiveLink(Kind.HLS, it) }
        extractString(json, "mjpeg_url")?.let { return LiveLink(Kind.MJPEG, it) }
        return null
    }

    /** When the published HLS URL was resolved; null if absent/malformed. */
    fun parseHlsFetchedAt(json: String): Instant? {
        val raw = extractString(json, "hls_fetched_at_utc") ?: return null
        return try {
            Instant.parse(raw)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The retry policy after a playback error: re-read the meta JSON once
     * and play whatever link it now carries (a changed URL is the usual
     * fix — the old token expired). Null → give up to the stream's page.
     */
    fun retryLink(refetchedJson: String?): LiveLink? =
        refetchedJson?.let { parseLiveLink(it) }
}
