package ca.seansarrasin.ferniecam

/**
 * Chromecast planning logic (no Android APIs; JVM-unit-tested).
 *
 * vc11 adds casting via Jetpack Media3 Cast (CastPlayer + the Default
 * Media Receiver, per the Google media3-cast skill). The phone hands
 * the receiver a direct URL and the TV streams it itself; what can be
 * handed over depends on the feed:
 *
 *  - HLS feeds (Fernie Fox/Angelcam, Pass Powderkeg/Nest, Lethbridge
 *    Water Tower/HDOnTap, Whoop-Up Drive/HDRelay) cast as live video —
 *    the Default Media Receiver plays HLS natively.
 *  - The one MJPEG feed (Fernie Golf Club) cannot be played by the
 *    Default Media Receiver at all (it has no MJPEG support), so while
 *    casting, the TV shows the camera's latest published snapshot as a
 *    photo instead, refreshed on [PHOTO_REFRESH_MS]. The phone keeps
 *    playing the real MJPEG stream locally whenever it is not casting.
 *  - The YouTube live streams (vc12: Fernie Alpine Griz / Lizard Bowl
 *    / White Pass, St. Eugene) play in an embedded web player the
 *    receiver cannot host either — same photo treatment as MJPEG,
 *    except their "snapshot" is the stream's current live thumbnail,
 *    so the TV picture stays genuinely recent.
 *  - The still-photo cameras are photos by nature: their published
 *    JPEG is exactly what the TV should show.
 *
 * This object decides, purely, which of those hand-overs applies.
 */
object CastMedia {

    /** MIME type handed to the receiver for HLS video items. */
    const val HLS_MIME_TYPE = "application/x-mpegURL"

    /** MIME type handed to the receiver for photo items. */
    const val PHOTO_MIME_TYPE = "image/jpeg"

    /** How often a cast photo item is reloaded so the TV frame ages well. */
    const val PHOTO_REFRESH_MS = 60_000L

    /** What the TV should be given for one camera. */
    sealed interface Plan {
        /** Live video: the receiver streams [url] (HLS) itself. */
        data class Video(val url: String) : Plan

        /** A still image: the receiver displays [url] as a photo. */
        data class Photo(val url: String) : Plan

        /** Nothing this camera can offer a receiver right now. */
        data object None : Plan
    }

    /**
     * The cast plan for a camera.
     *
     * @param link the resolved live link (HLS, MJPEG or YouTube), or
     *   null when no live link is known yet / the camera has none.
     * @param isStillPhoto true for the kind-"image" cameras.
     * @param imageUrl the camera's published snapshot JPEG URL (the
     *   snapshot-branch <id>.jpg for server streams), or null.
     */
    fun plan(
        link: LiveLinks.LiveLink?,
        isStillPhoto: Boolean,
        imageUrl: String?,
    ): Plan {
        val photo = imageUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (isStillPhoto) {
            return if (photo != null) Plan.Photo(photo) else Plan.None
        }
        return when (link?.kind) {
            LiveLinks.Kind.HLS -> {
                val url = link.url.trim()
                if (url.isNotEmpty()) Plan.Video(url) else Plan.None
            }
            LiveLinks.Kind.MJPEG, LiveLinks.Kind.YOUTUBE ->
                // The receiver can play neither MJPEG nor a YouTube
                // embed; the freshest snapshot is the honest stand-in
                // (see class doc).
                if (photo != null) Plan.Photo(photo) else Plan.None
            null -> Plan.None
        }
    }

    /**
     * Cache-busting variant of a photo URL for periodic reloads: the
     * snapshot publishers overwrite the same URL, so without a changing
     * query the receiver (and any CDN in front of it) may keep serving
     * the first frame forever.
     */
    fun refreshedUrl(url: String, nowMillis: Long): String {
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}t=$nowMillis"
    }

    /** Media id for a camera's video item in the shared session player. */
    fun videoMediaId(streamId: String): String = "$streamId:video"

    /** Media id for a camera's photo item in the shared session player. */
    fun photoMediaId(streamId: String): String = "$streamId:photo"
}
