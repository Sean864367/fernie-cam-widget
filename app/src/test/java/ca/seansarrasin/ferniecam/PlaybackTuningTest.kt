package ca.seansarrasin.ferniecam

import androidx.media3.exoplayer.DefaultLoadControl
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Powderkeg fix depends on playback starting after roughly one
 * segment instead of ExoPlayer's default cushion (2 500 ms for
 * playback, 5 000 ms after a rebuffer). These guards keep the tuning
 * from drifting back to slow-start values, and keep a sane ceiling so
 * playback stays robust on the other cams.
 */
class PlaybackTuningTest {

    @Test
    fun bufferForPlayback_wellUnderDefault() {
        assertTrue(PlaybackTuning.BUFFER_FOR_PLAYBACK_MS in 1..1_000)
        assertTrue(PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS in 1..2_500)
    }

    @Test
    fun buffers_orderedAndBounded() {
        assertTrue(PlaybackTuning.MIN_BUFFER_MS >= PlaybackTuning.BUFFER_FOR_PLAYBACK_MS)
        assertTrue(PlaybackTuning.MAX_BUFFER_MS >= PlaybackTuning.MIN_BUFFER_MS)
        assertTrue(PlaybackTuning.MAX_BUFFER_MS <= 60_000)
    }

    /**
     * Regression test for the vc9 crash-on-open: media3 asserts
     * minBufferMs >= bufferForPlaybackAfterRebufferMs, and vc9 shipped
     * 1 000 < 1 500. The vc9 version of this suite checked the other
     * two orderings but not this one — that gap is what let the crash
     * ship. (Added in vc10.)
     */
    @Test
    fun minBuffer_coversAfterRebufferRequirement() {
        assertTrue(
            PlaybackTuning.MIN_BUFFER_MS >=
                PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        )
    }

    /**
     * vc13: the live-edge offsets feed MediaItem.LiveConfiguration,
     * whose builder requires min <= target <= max (and a non-negative
     * floor). The target must also stay near the live edge — the
     * whole point is that playback no longer starts deep in the
     * playlist window on Angelcam's black slate segment.
     */
    @Test
    fun liveOffsets_orderedAndNearEdge() {
        assertTrue(PlaybackTuning.LIVE_MIN_OFFSET_MS >= 0)
        assertTrue(
            PlaybackTuning.LIVE_MIN_OFFSET_MS <= PlaybackTuning.LIVE_TARGET_OFFSET_MS
        )
        assertTrue(
            PlaybackTuning.LIVE_TARGET_OFFSET_MS <= PlaybackTuning.LIVE_MAX_OFFSET_MS
        )
        assertTrue(PlaybackTuning.LIVE_TARGET_OFFSET_MS in 1..5_000)
        assertTrue(PlaybackTuning.LIVE_MAX_OFFSET_MS <= 30_000)
    }

    /**
     * Execute the exact media3 call PlayerFactory makes. In vc9 this
     * threw IllegalArgumentException ("minBufferMs cannot be less
     * than bufferForPlaybackAfterRebufferMs") on the main thread the
     * first time a player was built, killing the app on open. If a
     * future tuning edit breaks media3's ordering again, this test —
     * not Sean's phone — finds it.
     */
    @Test
    fun media3AcceptsTheTunedDurations() {
        DefaultLoadControl.Builder().setBufferDurationsMs(
            PlaybackTuning.MIN_BUFFER_MS,
            PlaybackTuning.MAX_BUFFER_MS,
            PlaybackTuning.BUFFER_FOR_PLAYBACK_MS,
            PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
    }
}
