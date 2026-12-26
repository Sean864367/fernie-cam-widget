package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc12: the YouTube live-stream decisions. The failure matrix these
 * pin:
 *  - Only well-formed 11-char video ids ever reach the embed.
 *  - A stream the grabber probed as OFFLINE goes to the unavailable
 *    state; live or unknown states load the embed and let its events
 *    judge (an old cached meta must not strand a live cam).
 *  - The embed page actually wires the IFrame API events to the
 *    PeakCamsBridge the player listens on.
 */
class YoutubeLiveTest {

    @Test
    fun isValidVideoId_acceptsTheFourRealIds() {
        assertTrue(YoutubeLive.isValidVideoId("MGKJlITiEZA")) // Griz
        assertTrue(YoutubeLive.isValidVideoId("KAMmoKIweUM")) // Lizard Bowl
        assertTrue(YoutubeLive.isValidVideoId("rz6_8QU5iBA")) // White Pass
        assertTrue(YoutubeLive.isValidVideoId("1w3vDGPofvs")) // St. Eugene
    }

    @Test
    fun isValidVideoId_rejectsMalformed() {
        assertFalse(YoutubeLive.isValidVideoId(""))
        assertFalse(YoutubeLive.isValidVideoId("MGKJlITiEZ")) // 10 chars
        assertFalse(YoutubeLive.isValidVideoId("MGKJlITiEZAA")) // 12 chars
        assertFalse(YoutubeLive.isValidVideoId("MGKJ lITiEZA")) // space inside
        assertFalse(YoutubeLive.isValidVideoId("MGKJlITiEZ?")) // bad char
        assertFalse(YoutubeLive.isValidVideoId("https://www.youtube.com/watch?v=MGKJlITiEZA"))
    }

    @Test
    fun embedUrl_isNocookieAutoplayMuted() {
        assertEquals(
            "https://www.youtube-nocookie.com/embed/MGKJlITiEZA" +
                "?autoplay=1&mute=1&playsinline=1&rel=0&modestbranding=1",
            YoutubeLive.embedUrl("MGKJlITiEZA"),
        )
    }

    @Test
    fun watchUrl_isCanonical() {
        assertEquals(
            "https://www.youtube.com/watch?v=1w3vDGPofvs",
            YoutubeLive.watchUrl("1w3vDGPofvs"),
        )
    }

    @Test
    fun decide_onlyDefiniteOfflineShortCircuits() {
        assertEquals(
            YoutubeLive.Decision.SHOW_UNAVAILABLE,
            YoutubeLive.decide(false),
        )
        assertEquals(YoutubeLive.Decision.LOAD_EMBED, YoutubeLive.decide(true))
        assertEquals(YoutubeLive.Decision.LOAD_EMBED, YoutubeLive.decide(null))
    }

    @Test
    fun playerHtml_wiresIdAndBridgeEvents() {
        val html = YoutubeLive.playerHtml("rz6_8QU5iBA")
        assertTrue(html.contains("videoId: 'rz6_8QU5iBA'"))
        assertTrue(html.contains("https://www.youtube.com/iframe_api"))
        assertTrue(html.contains("PeakCamsBridge.onEvent('playing')"))
        // vc17: buffering state feeds the player's loading indicator.
        assertTrue(html.contains("PeakCamsBridge.onEvent('buffering')"))
        assertTrue(html.contains("PeakCamsBridge.onEvent('error:' + e.data)"))
        assertTrue(html.contains("PeakCamsBridge.onEvent('ready')"))
    }
}
