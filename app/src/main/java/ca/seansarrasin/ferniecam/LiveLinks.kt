package ca.seansarrasin.ferniecam

import java.time.Duration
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
 * after a playback error before giving up to an in-app error panel.
 *
 * vc4 adds, for the Angelcam stream only:
 *   "iframe_url": "https://v.angelcam.com/iframe?v=…"  (the embed page)
 * The snapshot workflow effectively runs every ~6–8 h, so the published
 * Angelcam URL is usually stale; with the iframe URL the app resolves a
 * fresh playlist itself whenever the published one is over an hour old
 * (see shouldResolveFresh / AngelcamResolver).
 *
 * vc12 adds, for the YouTube live-stream cameras:
 *   "youtube_id": "MGKJlITiEZA"   (the live stream's video id)
 *   "youtube_live": true          (the grabber's latest liveness probe:
 *                                  YouTube serves the stream's live
 *                                  thumbnail only while it is live)
 * The player embeds the YouTube player for the id (see YoutubeLive);
 * a published youtube_live of false means the stream was down at the
 * last grab, so the player shows its offline state immediately instead
 * of embedding a dead player.
 */
object LiveLinks {

    enum class Kind { HLS, MJPEG, YOUTUBE }

    data class LiveLink(val kind: Kind, val url: String)

    /** Extract a string field from the flat meta JSON; null if absent/blank/not a string. */
    fun extractString(json: String, key: String): String? {
        val match = Regex(
            "\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\""
        ).find(json) ?: return null
        val value = Streams.unescapeJsonString(match.groupValues[1]).trim()
        return value.takeIf { it.isNotEmpty() }
    }

    /**
     * The playable live link in a stream's meta JSON; HLS wins when
     * several are present, then MJPEG, then a YouTube video id (whose
     * LiveLink.url carries the id, not a URL — see YoutubeLive).
     */
    fun parseLiveLink(json: String): LiveLink? {
        extractString(json, "hls_url")?.let { return LiveLink(Kind.HLS, it) }
        extractString(json, "mjpeg_url")?.let { return LiveLink(Kind.MJPEG, it) }
        extractString(json, "youtube_id")?.let { return LiveLink(Kind.YOUTUBE, it) }
        return null
    }

    /**
     * The published YouTube liveness flag ("youtube_live": true/false);
     * null when absent or not a JSON boolean — an unknown state, which
     * the player treats as "try the embed" (see YoutubeLive.decide).
     */
    fun parseYoutubeLive(json: String): Boolean? {
        val match = Regex(""""youtube_live"\s*:\s*(true|false)""").find(json) ?: return null
        return match.groupValues[1] == "true"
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

    /** The Angelcam iframe page URL published in the meta JSON (vc4); null if absent. */
    fun parseIframeUrl(json: String): String? = extractString(json, "iframe_url")

    /**
     * Whether a published HLS URL is too old to trust. The Angelcam
     * token lives ~2 h, so a URL resolved over 60 minutes ago (or one
     * with no resolution time at all) is treated as stale.
     */
    fun isHlsStale(fetchedAt: Instant?, now: Instant): Boolean =
        fetchedAt == null || Duration.between(fetchedAt, now) > Duration.ofMinutes(60)

    /** Everything the player and the picker preview need from one meta JSON read. */
    data class MetaInfo(
        val link: LiveLink?,
        val iframeUrl: String?,
        val hlsFetchedAt: Instant?,
        /** vc12: the grabber's YouTube liveness flag; null when the
         *  meta predates vc12 or the probe result is unknown. */
        val youtubeLive: Boolean? = null,
    )

    fun parseMeta(json: String): MetaInfo = MetaInfo(
        link = parseLiveLink(json),
        iframeUrl = parseIframeUrl(json),
        hlsFetchedAt = parseHlsFetchedAt(json),
        youtubeLive = parseYoutubeLive(json),
    )

    /**
     * True when the meta carries an Angelcam iframe URL and its
     * published HLS link is stale — the caller should fetch the iframe
     * page and extract a fresh playlist before playing.
     */
    fun shouldResolveFresh(info: MetaInfo, now: Instant): Boolean =
        info.iframeUrl != null && info.link?.kind == Kind.HLS &&
            isHlsStale(info.hlsFetchedAt, now)

    /**
     * The link to play when a fresh resolution was attempted: the fresh
     * playlist when one was obtained, otherwise the published link.
     */
    fun chooseLink(published: LiveLink?, freshPlaylistUrl: String?): LiveLink? =
        if (freshPlaylistUrl != null) LiveLink(Kind.HLS, freshPlaylistUrl) else published
}

/**
 * In-process cache of resolved stream meta (vc9 Powderkeg fix).
 *
 * Resolving a stream's meta JSON is one network round-trip, and for
 * the Nest camera every downstream request is slow — so MainActivity
 * pre-warms this cache for every live server stream when the app
 * opens, and the hero preview and PlayerActivity then reuse the
 * resolved link instead of refetching cold on every tap. Entries live
 * [TTL_SECONDS]; the Angelcam staleness rule still applies on top of
 * a cache hit (callers run shouldResolveFresh as before), and the
 * player's error-recovery refetch bypasses the cache explicitly.
 * Pure logic (no Android APIs); JVM-unit-tested.
 */
class LiveLinkCache {

    private data class Entry(val info: LiveLinks.MetaInfo, val storedAt: Instant)

    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun put(metaUrl: String, info: LiveLinks.MetaInfo, now: Instant) {
        entries[metaUrl] = Entry(info, now)
    }

    /** The cached meta, or null when absent or at/past the TTL. */
    @Synchronized
    fun get(metaUrl: String, now: Instant): LiveLinks.MetaInfo? {
        val entry = entries[metaUrl] ?: return null
        if (Duration.between(entry.storedAt, now).seconds >= TTL_SECONDS) {
            entries.remove(metaUrl)
            return null
        }
        return entry.info
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        const val TTL_SECONDS = 600L
    }
}
