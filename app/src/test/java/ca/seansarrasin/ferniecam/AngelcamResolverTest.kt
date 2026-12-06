package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AngelcamResolverTest {

    private val plainUrl =
        "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=abc123&hd=1"

    /** JS-escape a URL the way the Angelcam iframe page does: \/ and \u0026. */
    private fun jsEscaped(url: String): String =
        url.replace("/", "\\/").replace("&", "\\u0026")

    @Test
    fun extractPlaylistUrl_jsEscapedUrl() {
        // The iframe page embeds the playlist URL JS-escaped inside a script.
        val html = "<html><body><script>var u = \"${jsEscaped(plainUrl)}\";</script></body></html>"
        assertEquals(plainUrl, AngelcamResolver.extractPlaylistUrl(html))
    }

    @Test
    fun extractPlaylistUrl_plainUrl() {
        val html = "<html><body><script>var u = \"$plainUrl\";</script></body></html>"
        assertEquals(plainUrl, AngelcamResolver.extractPlaylistUrl(html))
    }

    @Test
    fun extractPlaylistUrl_absent() {
        assertNull(AngelcamResolver.extractPlaylistUrl("<html><body>No stream here.</body></html>"))
        assertNull(AngelcamResolver.extractPlaylistUrl("https://example.com/other.m3u8?token=abc123"))
        assertNull(AngelcamResolver.extractPlaylistUrl(""))
    }

    @Test
    fun extractPlaylistUrl_firstMatchWins() {
        val first = "https://e1-na8.angelcam.com/cameras/121292/streams/hls/playlist.m3u8?token=first"
        val second = "https://e1-na8.angelcam.com/cameras/999999/streams/hls/playlist.m3u8?token=second"
        val html = "<script>var a = \"${jsEscaped(first)}\"; var b = \"${jsEscaped(second)}\";</script>"
        assertEquals(first, AngelcamResolver.extractPlaylistUrl(html))
    }
}
