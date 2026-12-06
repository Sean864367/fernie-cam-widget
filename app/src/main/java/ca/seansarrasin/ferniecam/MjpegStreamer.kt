package ca.seansarrasin.ferniecam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal motion-JPEG reader for the one camera that serves raw MJPEG
 * (multipart/x-mixed-replace): scan the byte stream for JPEG SOI/EOI
 * markers and decode each complete frame. Frames are decoded as they
 * arrive; the camera's rate is a few fps, which this handles comfortably.
 *
 * Shared by the fullscreen player (PlayerActivity) and the picker's
 * live preview (MainActivity) since vc4.
 */
class MjpegStreamer(
    private val url: String,
    private val onFrame: (Bitmap) -> Unit,
    private val onError: () -> Unit,
) {
    @Volatile
    private var running = false
    private var thread: Thread? = null
    @Volatile
    private var connection: HttpURLConnection? = null

    fun start() {
        running = true
        thread = Thread { run() }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try {
            connection?.disconnect()
        } catch (e: Exception) {
            // Best effort; the read loop also checks `running`.
        }
        thread = null
    }

    private fun run() {
        var failed = false
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            connection = conn
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "FernieCamWidget/1.3 (Android)")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${conn.responseCode}")
            }
            val input = BufferedInputStream(conn.inputStream, 64 * 1024)
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (running) {
                val n = input.read(chunk)
                if (n < 0) throw IOException("stream ended")
                buffer.write(chunk, 0, n)
                drainFrames(buffer)
                if (buffer.size() > MAX_BUFFER_BYTES) buffer.reset()
            }
        } catch (e: Exception) {
            failed = running
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // Ignore.
            }
        }
        if (failed) onError()
    }

    /** Decode and emit every complete JPEG currently in the buffer. */
    private fun drainFrames(buffer: ByteArrayOutputStream) {
        while (true) {
            val bytes = buffer.toByteArray()
            val soi = indexOf(bytes, SOI)
            if (soi < 0) {
                buffer.reset()
                return
            }
            val eoi = indexOf(bytes, EOI, from = soi + 2)
            if (eoi < 0) {
                // Partial frame: keep from the SOI onward and wait for more.
                buffer.reset()
                buffer.write(bytes, soi, bytes.size - soi)
                return
            }
            val frame = bytes.copyOfRange(soi, eoi + 2)
            buffer.reset()
            buffer.write(bytes, eoi + 2, bytes.size - (eoi + 2))
            if (!running) return
            val bmp = BitmapFactory.decodeByteArray(frame, 0, frame.size)
            if (bmp != null) onFrame(bmp)
        }
    }

    private fun indexOf(bytes: ByteArray, pattern: ByteArray, from: Int = 0): Int {
        var i = from
        while (i + pattern.size <= bytes.size) {
            if (bytes[i] == pattern[0] && bytes[i + 1] == pattern[1]) return i
            i++
        }
        return -1
    }

    companion object {
        private val SOI = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        private val EOI = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        private const val MAX_BUFFER_BYTES = 8 * 1024 * 1024
    }
}
