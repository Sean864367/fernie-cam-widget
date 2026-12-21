package ca.seansarrasin.ferniecam

/**
 * ExoPlayer live-buffer tuning constants (no Android APIs;
 * JVM-unit-tested). The Android side builds a DefaultLoadControl from
 * these values (see PlayerTuningFactory in MainActivity/PlayerActivity
 * usage).
 *
 * vc9 Powderkeg fix: Nest/dropcam answers every request in ~1.5–2.5 s,
 * so with ExoPlayer's defaults (2 500 ms of media before playback,
 * 5 000 ms after a rebuffer) the cold-start chain took 5–10 s before
 * the first frame. Starting after ~500 ms of media (≈1 HLS segment on
 * these cams) renders the first frame as soon as the first segment
 * lands, while a 20 s ceiling keeps a healthy cushion once playing.
 * MJPEG and still-photo paths do not use these values.
 *
 * vc10 fix — media3's DefaultLoadControl.Builder.setBufferDurationsMs
 * ASSERTS an ordering on these values and throws
 * IllegalArgumentException when it is violated:
 *   minBufferMs >= bufferForPlaybackMs
 *   minBufferMs >= bufferForPlaybackAfterRebufferMs
 *   maxBufferMs >= minBufferMs
 * vc9 shipped MIN 1 000 < AFTER_REBUFFER 1 500, so building ANY tuned
 * player threw on the main thread and vc9 crashed on open (the hero
 * preview builds a player during the first render). The values below
 * satisfy every assertion with margin while keeping the 500 ms
 * fast start; PlaybackTuningTest executes the real media3 call so a
 * bad edit fails the test suite instead of shipping.
 */
object PlaybackTuning {
    const val MIN_BUFFER_MS = 5_000
    const val MAX_BUFFER_MS = 20_000
    const val BUFFER_FOR_PLAYBACK_MS = 500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_500

    /**
     * vc13: Media3 LiveConfiguration offsets for every HLS item (see
     * PlayerFactory.liveHlsItem). Without an explicit configuration
     * ExoPlayer starts a live stream well back in the playlist
     * window — for Angelcam that is its black "loading" slate segment
     * (the real frame sits ~14 s into the window), which is exactly
     * the "doesn't start live right away" Sean reported. A 3 s target
     * offset pins playback to roughly one segment behind the live
     * edge; the 1 s floor keeps it from chasing the very edge, and
     * the 15 s ceiling makes a stalled player jump forward to live
     * instead of grinding through stale segments. Ordering invariant
     * (media3 requires it): MIN <= TARGET <= MAX, pinned by
     * PlaybackTuningTest.
     */
    const val LIVE_TARGET_OFFSET_MS = 3_000L
    const val LIVE_MIN_OFFSET_MS = 1_000L
    const val LIVE_MAX_OFFSET_MS = 15_000L
}
