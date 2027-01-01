package ca.seansarrasin.ferniecam

/**
 * vc19: live thumbnails in the camera picker (pure logic, no
 * Android APIs; JVM-unit-tested). Sean's request (Jan 1, 2027):
 * "have the thumbnails be a livestream of the webcam and when you
 * click on it, it just gets bigger" — the rows for the directly
 * playable cameras play muted live previews, and a tap enlarges
 * the camera into the hero viewer (see MainActivity and
 * docs/live-thumbnails-spec.md).
 *
 * Eligibility: a row can play live only when the app can play its
 * feed inline — a server stream (it carries a meta URL, so the
 * vc13 resolved-link cache has its final link) that is neither a
 * still-photo camera (nothing to play) nor a YouTube camera (vc12
 * ruled out inline YouTube embeds in the picker; their snapshots
 * are YouTube's current live frames, so they stay current without
 * a player). Of the bundled cameras that is exactly five: Fernie
 * Fox Hotel (Angelcam → HLS), Fernie Golf Club (MJPEG), Pass
 * Powderkeg, Lethbridge Water Tower and Whoop-Up Drive (HLS).
 * User-added streams have no meta and stay snapshot-only.
 *
 * Resource policy: at most [MAX_CONCURRENT] thumbnails play at
 * once, chosen as the first eligible rows in list order among the
 * rows on screen; the active camera is excluded because the hero
 * already plays it live. HLS thumbnails are capped at
 * [MAX_VIDEO_WIDTH]×[MAX_VIDEO_HEIGHT] so the player picks the
 * lowest-bitrate variant the camera publishes.
 *
 * Failure policy: NO retries in the list. A thumbnail that errors
 * or stalls is released, its cached link evicted, and the row
 * falls back to its snapshot until the next full reload clears
 * the failure set — recovery ladders live in the hero and the
 * fullscreen player, not in a scrolling list.
 */
object ThumbPreviews {

    /** How a live thumbnail plays; null (elsewhere) = snapshot only. */
    enum class Playback { HLS, MJPEG }

    /** Concurrent live thumbnails across both picker tabs. */
    const val MAX_CONCURRENT = 3

    /** HLS thumbnail video-size cap — forces the lowest variant. */
    const val MAX_VIDEO_WIDTH = 320
    const val MAX_VIDEO_HEIGHT = 180

    /** True when [stream]'s row may play a live thumbnail at all. */
    fun isEligible(stream: CamStream): Boolean =
        stream.metaUrl != null && !stream.isStillPhoto && !stream.isYouTube

    /**
     * The playback a resolved [link] gives a thumbnail; null for a
     * YouTube link (never embedded in the picker) or no link yet —
     * both keep the snapshot thumbnail.
     */
    fun playbackFor(link: LiveLinks.LiveLink?): Playback? = when (link?.kind) {
        LiveLinks.Kind.HLS -> Playback.HLS
        LiveLinks.Kind.MJPEG -> Playback.MJPEG
        LiveLinks.Kind.YOUTUBE, null -> null
    }

    /**
     * Which rows play live right now: the first [maxConcurrent]
     * ids from [orderedIds] (the picker's list order) that are
     * eligible, on screen ([visibleIds]), not the active camera
     * (the hero plays it) and not in [failedIds]. Pure selection —
     * MainActivity diffs the result against the running pool.
     */
    fun selectPlaying(
        orderedIds: List<String>,
        eligibleIds: Set<String>,
        visibleIds: Set<String>,
        activeId: String?,
        failedIds: Set<String>,
        maxConcurrent: Int = MAX_CONCURRENT,
    ): List<String> {
        if (maxConcurrent <= 0) return emptyList()
        val picked = ArrayList<String>(maxConcurrent)
        for (id in orderedIds) {
            if (picked.size >= maxConcurrent) break
            if (id == activeId) continue
            if (id !in eligibleIds) continue
            if (id !in visibleIds) continue
            if (id in failedIds) continue
            picked += id
        }
        return picked
    }

    /**
     * The failure side of the policy, kept across the picker's
     * wholesale re-renders: a row that fails a live thumbnail is
     * remembered (and stays snapshot-only) until [clearFailures]
     * runs on the next full reload. MainActivity owns one pool;
     * the players themselves are keyed by stream id alongside it.
     */
    class Pool {
        private val failed = LinkedHashSet<String>()

        /** Mark [id]'s thumbnail failed: release it, never retry it. */
        fun onFailure(id: String) {
            failed += id
        }

        /** A full reload gives every row a clean slate. */
        fun clearFailures() {
            failed.clear()
        }

        /** Snapshot of the failed set (defensive copy). */
        fun failedIds(): Set<String> = failed.toSet()

        /** [selectPlaying] with this pool's failures applied. */
        fun playing(
            orderedIds: List<String>,
            eligibleIds: Set<String>,
            visibleIds: Set<String>,
            activeId: String?,
            maxConcurrent: Int = MAX_CONCURRENT,
        ): List<String> = selectPlaying(
            orderedIds, eligibleIds, visibleIds, activeId, failed, maxConcurrent,
        )
    }
}
