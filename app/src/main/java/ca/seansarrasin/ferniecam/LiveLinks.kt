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
 *
 * vc13 adds the resolved-link layer ([ResolvedLink] /
 * [resolveFinalLink] / [ResolvedLinkCache]): vc12 and earlier did the
 * meta fetch — and, for Angelcam, the extra iframe fetch — at tap
 * time, so the first tap on a camera spent seconds on network work
 * before playback could start (Sean: "turn on the live camera as
 * soon as I press the camera the first time"). Now MainActivity's
 * pre-warm resolves the FINAL playable link for every live stream at
 * app-open time and caches it; PlayerActivity plays a still-trusted
 * cached link immediately, with zero network calls first, and only
 * falls back to the fetch-then-resolve chain when no usable cached
 * link exists (or the cached link errors — the recovery ladder).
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

    /**
     * vc13: a stream's FINAL playable link, fully resolved — for
     * Angelcam that means the fresh playlist when one was resolved,
     * not the (usually expired) published URL — together with the
     * meta it came from and the moment the link itself was resolved.
     * [resolvedAt] is what the trust window ([isResolvedUsable]) is
     * measured from for HLS: an Angelcam token dies ~2 h after the
     * PLAYLIST was resolved, not after the app happened to cache it.
     * [freshResolved] records whether [link] came out of a fresh
     * iframe resolve, so the player's recovery ladder knows whether
     * that step is still worth trying after an error.
     */
    data class ResolvedLink(
        val link: LiveLink,
        val info: MetaInfo,
        val resolvedAt: Instant,
        val freshResolved: Boolean,
    )

    /**
     * vc13: fold a meta read (plus the fresh Angelcam playlist when
     * one was fetched) into the final [ResolvedLink]; null when the
     * meta carries no playable link at all.
     *
     * Resolution-time stamping:
     * - Fresh Angelcam resolve succeeded → stamped [now].
     * - Angelcam resolve was needed but failed → the published link,
     *   stamped with its own (stale) fetch time, so [isResolvedUsable]
     *   rejects it and the player keeps the pre-vc13 fetch chain.
     * - Anything else → the published link, stamped with its published
     *   fetch time when it has one, else [now] (a non-Angelcam HLS
     *   link with no timestamp cannot be resolved any fresher; if it
     *   has in fact expired, playback errors and the recovery ladder
     *   re-reads the meta, exactly as before vc13).
     * - MJPEG / YouTube links do not expire; stamped [now] and
     *   governed by the cache TTL instead (see [isResolvedUsable]).
     */
    fun resolveFinalLink(
        info: MetaInfo,
        freshPlaylistUrl: String?,
        now: Instant,
    ): ResolvedLink? {
        if (shouldResolveFresh(info, now)) {
            if (freshPlaylistUrl != null) {
                return ResolvedLink(
                    LiveLink(Kind.HLS, freshPlaylistUrl), info, now,
                    freshResolved = true,
                )
            }
            val published = info.link ?: return null
            return ResolvedLink(
                published, info, info.hlsFetchedAt ?: Instant.EPOCH,
                freshResolved = false,
            )
        }
        val link = info.link ?: return null
        val resolvedAt = when (link.kind) {
            Kind.HLS -> info.hlsFetchedAt ?: now
            Kind.MJPEG, Kind.YOUTUBE -> now
        }
        return ResolvedLink(link, info, resolvedAt, freshResolved = false)
    }

    /**
     * vc13: whether a cached [resolved] link may be played immediately
     * on tap, with no network work first. HLS trust follows the link's
     * own resolution time under the existing [isHlsStale] rule
     * (resolved ≤ 60 minutes ago). MJPEG and YouTube links carry no
     * expiry, so their trust is the cache entry's age ([storedAt])
     * under [ResolvedLinkCache.TTL_SECONDS]. A link outside its
     * window is not played blind: the player runs the fetch-then-
     * resolve chain, and a cached link that errors is revalidated by
     * the same recovery ladder as before vc13.
     */
    fun isResolvedUsable(resolved: ResolvedLink, storedAt: Instant, now: Instant): Boolean =
        when (resolved.link.kind) {
            Kind.HLS -> !isHlsStale(resolved.resolvedAt, now)
            Kind.MJPEG, Kind.YOUTUBE ->
                Duration.between(storedAt, now).seconds < ResolvedLinkCache.TTL_SECONDS
        }

    /**
     * vc14: whether the picker hero preview must (re)start for
     * [requestedId]. Reloads render the list in phases and each phase
     * used to restart the preview, killing a Fox/Angelcam preview
     * that was still connecting (its iframe resolve + 6 s segments
     * make it the slowest starter) and putting the snapshot back on
     * top — pressing the camera looked like it never went live. A
     * preview already running or connecting for the same camera is
     * left alone; a different camera, no preview, or an explicit
     * bypass (hero refresh / error retry) restarts it.
     */
    fun previewRestartNeeded(
        currentPreviewId: String?,
        requestedId: String,
        bypassCache: Boolean,
    ): Boolean = bypassCache || currentPreviewId != requestedId

    /**
     * vc18: the Angelcam playlist token's lifetime, in minutes —
     * the JWT the iframe page hands out lives 7 200 s (iat→exp,
     * verified live Dec 31, 2026). Documentation value: the
     * proactive-refresh threshold below is chosen against it.
     */
    const val ANGELCAM_TOKEN_LIFETIME_MINUTES = 120L

    /**
     * vc18: a playing Angelcam link older than this (by resolution
     * time) is proactively re-resolved and swapped at the live
     * edge, before its token dies mid-viewing. 100 minutes sits
     * safely inside the 120-minute lifetime — late enough that a
     * normal viewing never swaps, early enough that the swap
     * lands with ~20 minutes of old-token life to spare.
     */
    const val PROACTIVE_REFRESH_AGE_MINUTES = 100L

    /**
     * vc18: whether the currently playing [resolved] link should
     * be proactively re-resolved (see [PROACTIVE_REFRESH_AGE_MINUTES]).
     * Only an HLS link that carries an Angelcam iframe URL
     * qualifies: the iframe is both the proof that the link carries
     * the expiring token and the only way to resolve a fresher one.
     * That covers fresh-resolved and published Angelcam links
     * alike. MJPEG and YouTube links never expire; non-Angelcam
     * HLS has no iframe to re-resolve from; a backwards clock
     * (negative age) never fires.
     */
    fun shouldProactivelyRefresh(resolved: ResolvedLink, now: Instant): Boolean {
        if (resolved.link.kind != Kind.HLS) return false
        if (resolved.info.iframeUrl == null) return false
        return Duration.between(resolved.resolvedAt, now) >=
            Duration.ofMinutes(PROACTIVE_REFRESH_AGE_MINUTES)
    }

    /** vc14: automatic hero-preview recovery attempts after an error. */
    const val MAX_PREVIEW_RETRIES = 1

    /**
     * vc14: whether a failed hero preview may retry once with a
     * freshly resolved link. Before vc14 a preview error silently
     * restored the snapshot and kept the failed link in the resolved
     * cache — trusted for up to 60 minutes — so every later press
     * replayed the same bad Angelcam link and failed the same way,
     * while the fullscreen player (which evicts + re-resolves)
     * recovered. The preview now evicts and retries exactly once,
     * then falls back to the snapshot as before.
     */
    fun previewRetryAllowed(retriesSoFar: Int): Boolean =
        retriesSoFar < MAX_PREVIEW_RETRIES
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

/**
 * vc13: in-process cache of FINAL resolved links, keyed by meta URL
 * like [LiveLinkCache]. MainActivity's pre-warm fills it at app-open
 * time (see LiveLinkLoader.resolveLink); PlayerActivity reads it on
 * open and, when [LiveLinks.isResolvedUsable] approves the entry,
 * starts playback immediately — no meta fetch, no Angelcam iframe
 * fetch, nothing on the network before the stream itself. A read
 * that finds its entry outside the trust window evicts it and
 * returns null, so a stale link is never played blind. Pure logic
 * (no Android APIs); JVM-unit-tested.
 */
class ResolvedLinkCache {

    private data class Entry(val resolved: LiveLinks.ResolvedLink, val storedAt: Instant)

    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun put(metaUrl: String, resolved: LiveLinks.ResolvedLink, now: Instant) {
        entries[metaUrl] = Entry(resolved, now)
    }

    /** The cached resolved link, or null when absent or no longer trusted. */
    @Synchronized
    fun get(metaUrl: String, now: Instant): LiveLinks.ResolvedLink? {
        val entry = entries[metaUrl] ?: return null
        if (!LiveLinks.isResolvedUsable(entry.resolved, entry.storedAt, now)) {
            entries.remove(metaUrl)
            return null
        }
        return entry.resolved
    }

    /** Drop one entry (the player does this when a cached link errors). */
    @Synchronized
    fun remove(metaUrl: String) {
        entries.remove(metaUrl)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        /** Trust window for the non-expiring link kinds (MJPEG, YouTube). */
        const val TTL_SECONDS = 600L
    }
}
