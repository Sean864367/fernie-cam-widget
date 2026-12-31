package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc17: the player's loading-indicator decision (see PlayerLoading).
 * The overlay (spinner + camera name + label) shows while a feed is
 * connecting or rebuffering, hides the moment the feed plays, and
 * never spins over the error panel or the casting poster — ERROR
 * and CASTING are sticky against late feed callbacks.
 */
class PlayerLoadingTest {

    private val connecting = PlayerLoading.Stage.CONNECTING
    private val playing = PlayerLoading.Stage.PLAYING
    private val buffering = PlayerLoading.Stage.BUFFERING
    private val error = PlayerLoading.Stage.ERROR
    private val casting = PlayerLoading.Stage.CASTING

    @Test
    fun loadRequested_alwaysConnects() {
        for (stage in PlayerLoading.Stage.entries) {
            assertEquals(
                "from $stage",
                connecting,
                PlayerLoading.next(stage, PlayerLoading.Event.LOAD_REQUESTED),
            )
        }
    }

    @Test
    fun errorShown_alwaysWins() {
        for (stage in PlayerLoading.Stage.entries) {
            assertEquals(
                "from $stage",
                error,
                PlayerLoading.next(stage, PlayerLoading.Event.ERROR_SHOWN),
            )
        }
    }

    @Test
    fun firstFrame_playsOnlyFromLoadingStages() {
        assertEquals(playing, PlayerLoading.next(connecting, PlayerLoading.Event.FIRST_FRAME))
        assertEquals(playing, PlayerLoading.next(buffering, PlayerLoading.Event.FIRST_FRAME))
        assertEquals(playing, PlayerLoading.next(playing, PlayerLoading.Event.FIRST_FRAME))
        // A late frame must not hide the error panel or the cast poster.
        assertEquals(error, PlayerLoading.next(error, PlayerLoading.Event.FIRST_FRAME))
        assertEquals(casting, PlayerLoading.next(casting, PlayerLoading.Event.FIRST_FRAME))
    }

    @Test
    fun bufferingStarted_onlyStallsAPlayingFeed() {
        assertEquals(buffering, PlayerLoading.next(playing, PlayerLoading.Event.BUFFERING_STARTED))
        assertEquals(buffering, PlayerLoading.next(buffering, PlayerLoading.Event.BUFFERING_STARTED))
        // Initial buffering is still connecting — the label stays "Loading…".
        assertEquals(connecting, PlayerLoading.next(connecting, PlayerLoading.Event.BUFFERING_STARTED))
        assertEquals(error, PlayerLoading.next(error, PlayerLoading.Event.BUFFERING_STARTED))
        assertEquals(casting, PlayerLoading.next(casting, PlayerLoading.Event.BUFFERING_STARTED))
    }

    @Test
    fun bufferingEnded_resumesOnlyFromBuffering() {
        assertEquals(playing, PlayerLoading.next(buffering, PlayerLoading.Event.BUFFERING_ENDED))
        // Ready before the first frame: still connecting until a frame lands.
        assertEquals(connecting, PlayerLoading.next(connecting, PlayerLoading.Event.BUFFERING_ENDED))
        assertEquals(playing, PlayerLoading.next(playing, PlayerLoading.Event.BUFFERING_ENDED))
        assertEquals(error, PlayerLoading.next(error, PlayerLoading.Event.BUFFERING_ENDED))
        assertEquals(casting, PlayerLoading.next(casting, PlayerLoading.Event.BUFFERING_ENDED))
    }

    @Test
    fun castingStarted_movesEverythingButError() {
        assertEquals(casting, PlayerLoading.next(connecting, PlayerLoading.Event.CASTING_STARTED))
        assertEquals(casting, PlayerLoading.next(playing, PlayerLoading.Event.CASTING_STARTED))
        assertEquals(casting, PlayerLoading.next(buffering, PlayerLoading.Event.CASTING_STARTED))
        assertEquals(casting, PlayerLoading.next(casting, PlayerLoading.Event.CASTING_STARTED))
        assertEquals(error, PlayerLoading.next(error, PlayerLoading.Event.CASTING_STARTED))
    }

    @Test
    fun castingEnded_reconnectsLocally() {
        assertEquals(connecting, PlayerLoading.next(casting, PlayerLoading.Event.CASTING_ENDED))
        assertEquals(connecting, PlayerLoading.next(connecting, PlayerLoading.Event.CASTING_ENDED))
        assertEquals(playing, PlayerLoading.next(playing, PlayerLoading.Event.CASTING_ENDED))
        assertEquals(buffering, PlayerLoading.next(buffering, PlayerLoading.Event.CASTING_ENDED))
        assertEquals(error, PlayerLoading.next(error, PlayerLoading.Event.CASTING_ENDED))
    }

    @Test
    fun visibility_onlyWhileConnectingOrBuffering() {
        assertTrue(PlayerLoading.isVisible(connecting))
        assertTrue(PlayerLoading.isVisible(buffering))
        assertFalse(PlayerLoading.isVisible(playing))
        assertFalse(PlayerLoading.isVisible(error))
        assertFalse(PlayerLoading.isVisible(casting))
    }

    @Test
    fun label_namesTheWait() {
        assertEquals("Loading…", PlayerLoading.label(connecting))
        assertEquals("Buffering…", PlayerLoading.label(buffering))
        assertNull(PlayerLoading.label(playing))
        assertNull(PlayerLoading.label(error))
        assertNull(PlayerLoading.label(casting))
    }

    @Test
    fun mjpegStall_needsAFirstFrameFirst() {
        // No frame yet is CONNECTING, never a stall.
        assertFalse(PlayerLoading.isMjpegStalled(0L, 60_000L))
        assertFalse(PlayerLoading.isMjpegStalled(-1L, 60_000L))
    }

    @Test
    fun mjpegStall_atAndPastTheThreshold() {
        val last = 100_000L
        val threshold = PlayerLoading.MJPEG_STALL_THRESHOLD_MS
        assertFalse(PlayerLoading.isMjpegStalled(last, last + threshold - 1))
        assertTrue(PlayerLoading.isMjpegStalled(last, last + threshold))
        assertTrue(PlayerLoading.isMjpegStalled(last, last + threshold + 5_000L))
    }

    @Test
    fun mjpegStall_backwardsClockNeverStalls() {
        assertFalse(PlayerLoading.isMjpegStalled(100_000L, 50_000L))
    }

    @Test
    fun mjpegStall_nonPositiveThresholdDisables() {
        assertFalse(PlayerLoading.isMjpegStalled(1_000L, 999_999L, thresholdMs = 0L))
        assertFalse(PlayerLoading.isMjpegStalled(1_000L, 999_999L, thresholdMs = -5L))
    }

    @Test
    fun mjpegStall_customThresholdRespected() {
        assertFalse(PlayerLoading.isMjpegStalled(1_000L, 2_999L, thresholdMs = 2_000L))
        assertTrue(PlayerLoading.isMjpegStalled(1_000L, 3_000L, thresholdMs = 2_000L))
    }

    // ------------------------------------------------- vc18 HLS stall

    @Test
    fun hlsStallThreshold_is25Seconds() {
        assertEquals(25_000L, PlayerLoading.HLS_STALL_THRESHOLD_MS)
    }

    @Test
    fun hlsStall_needsABufferingStartFirst() {
        // Not buffering (0) is never a stall, however late it gets.
        assertFalse(PlayerLoading.isHlsStalled(0L, 999_999L))
        assertFalse(PlayerLoading.isHlsStalled(-1L, 999_999L))
    }

    @Test
    fun hlsStall_atAndPastTheThreshold() {
        val since = 100_000L
        val threshold = PlayerLoading.HLS_STALL_THRESHOLD_MS
        assertFalse(PlayerLoading.isHlsStalled(since, since + threshold - 1))
        assertTrue(PlayerLoading.isHlsStalled(since, since + threshold))
        assertTrue(PlayerLoading.isHlsStalled(since, since + threshold + 60_000L))
    }

    @Test
    fun hlsStall_backwardsClockNeverStalls() {
        assertFalse(PlayerLoading.isHlsStalled(100_000L, 50_000L))
    }

    @Test
    fun hlsStall_nonPositiveThresholdDisables() {
        assertFalse(PlayerLoading.isHlsStalled(1_000L, 999_999L, thresholdMs = 0L))
        assertFalse(PlayerLoading.isHlsStalled(1_000L, 999_999L, thresholdMs = -5L))
    }

    @Test
    fun hlsStall_customThresholdRespected() {
        assertFalse(PlayerLoading.isHlsStalled(1_000L, 2_999L, thresholdMs = 2_000L))
        assertTrue(PlayerLoading.isHlsStalled(1_000L, 3_000L, thresholdMs = 2_000L))
    }

    @Test
    fun hlsStallRetry_budgetIsTwo() {
        assertEquals(2, PlayerLoading.MAX_HLS_STALL_RETRIES)
        assertTrue(PlayerLoading.hlsStallRetryAllowed(0))
        assertTrue(PlayerLoading.hlsStallRetryAllowed(1))
        assertFalse(PlayerLoading.hlsStallRetryAllowed(2))
        assertFalse(PlayerLoading.hlsStallRetryAllowed(3))
    }
}
