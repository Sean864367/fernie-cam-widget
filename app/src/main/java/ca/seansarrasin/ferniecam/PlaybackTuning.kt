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
 */
object PlaybackTuning {
    const val MIN_BUFFER_MS = 1_000
    const val MAX_BUFFER_MS = 20_000
    const val BUFFER_FOR_PLAYBACK_MS = 500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_500
}
