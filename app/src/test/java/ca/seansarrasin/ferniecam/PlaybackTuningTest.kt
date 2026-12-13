package ca.seansarrasin.ferniecam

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
}
