package ca.seansarrasin.ferniecam

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * In-app live player (vc3).
 *
 * Server streams publish their current live-playback URL in their meta
 * JSON (<id>.json on the snapshot branch — see LiveLinks). This screen
 * re-reads that JSON when it opens, then plays the stream in-app:
 * HLS via Media3 ExoPlayer, the one direct-MJPEG camera via a small
 * multipart-JPEG reader. On a playback error it re-reads the JSON once
 * and retries (the usual cause is an expired HLS token); a second
 * failure — or no live link at all — falls back to today's behaviour:
 * the stream's web page opens in the browser.
 *
 * These cameras are silent; no audio handling is needed. The player is
 * deliberately simple: stream name, close button, tap for the standard
 * playback controls, works in portrait or landscape.
 */
class PlayerActivity : Activity() {

    companion object {
        const val EXTRA_NAME = "ca.seansarrasin.ferniecam.extra.NAME"
        const val EXTRA_PAGE_URL = "ca.seansarrasin.ferniecam.extra.PAGE_URL"
        const val EXTRA_META_URL = "ca.seansarrasin.ferniecam.extra.META_URL"
    }

    private val executor = Executors.newCachedThreadPool()

    private lateinit var playerView: PlayerView
    private lateinit var mjpegView: ImageView
    private lateinit var chrome: View
    private lateinit var statusText: TextView

    private var streamName = "Live stream"
    private var pageUrl = ""
    private var metaUrl: String? = null

    private var player: ExoPlayer? = null
    private var mjpeg: MjpegStreamer? = null
    private var currentLink: LiveLinks.LiveLink? = null
    private var retried = false
    private var gaveUp = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.player_view)
        mjpegView = findViewById(R.id.mjpeg_view)
        chrome = findViewById(R.id.player_chrome)
        statusText = findViewById(R.id.player_status)
        streamName = intent.getStringExtra(EXTRA_NAME) ?: "Live stream"
        pageUrl = intent.getStringExtra(EXTRA_PAGE_URL) ?: ""
        metaUrl = intent.getStringExtra(EXTRA_META_URL)
        findViewById<TextView>(R.id.player_title).text = streamName
        findViewById<View>(R.id.player_close).setOnClickListener { finish() }
        mjpegView.setOnClickListener {
            chrome.visibility = if (chrome.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        loadLinkAndPlay()
    }

    override fun onResume() {
        super.onResume()
        // After a pause (which stops playback), resume from the live edge.
        val link = currentLink
        if (link != null && !gaveUp && player == null && mjpeg == null) {
            startPlayback(link)
        }
    }

    override fun onPause() {
        super.onPause()
        releasePlayback()
    }

    override fun onDestroy() {
        releasePlayback()
        super.onDestroy()
    }

    // ------------------------------------------------------------ link loading

    private fun loadLinkAndPlay() {
        val meta = metaUrl
        if (meta == null) {
            fallbackToPage()
            return
        }
        showStatus("Loading live stream…")
        executor.execute {
            val link = fetchLink(meta)
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                if (link == null) fallbackToPage() else startPlayback(link)
            }
        }
    }

    private fun fetchLink(meta: String): LiveLinks.LiveLink? {
        val json = SnapshotFetcher.download("$meta?t=${System.currentTimeMillis()}")
            ?.toString(Charsets.UTF_8) ?: return null
        return LiveLinks.parseLiveLink(json)
    }

    // --------------------------------------------------------------- playback

    private fun startPlayback(link: LiveLinks.LiveLink) {
        currentLink = link
        when (link.kind) {
            LiveLinks.Kind.HLS -> startHls(link.url)
            LiveLinks.Kind.MJPEG -> startMjpeg(link.url)
        }
    }

    private fun startHls(url: String) {
        showStatus(null)
        playerView.visibility = View.VISIBLE
        mjpegView.visibility = View.GONE
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        playerView.keepScreenOn = true
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                onPlaybackFailed()
            }
        })
        exo.setMediaItem(MediaItem.fromUri(url))
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun startMjpeg(url: String) {
        showStatus("Loading live stream…")
        mjpegView.visibility = View.VISIBLE
        playerView.visibility = View.GONE
        mjpegView.keepScreenOn = true
        val streamer = MjpegStreamer(
            url = url,
            onFrame = { bmp ->
                runOnUiThread {
                    if (!isFinishing && !gaveUp) {
                        mjpegView.setImageBitmap(bmp)
                        showStatus(null)
                    }
                }
            },
            onError = {
                runOnUiThread { onPlaybackFailed() }
            },
        )
        mjpeg = streamer
        streamer.start()
    }

    /** One retry with a freshly read meta JSON, then the page fallback. */
    private fun onPlaybackFailed() {
        if (gaveUp || isFinishing) return
        releasePlayback()
        val meta = metaUrl
        if (retried || meta == null) {
            fallbackToPage()
            return
        }
        retried = true
        showStatus("Reconnecting…")
        executor.execute {
            val json = SnapshotFetcher.download("$meta?t=${System.currentTimeMillis()}")
                ?.toString(Charsets.UTF_8)
            val link = LiveLinks.retryLink(json)
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                if (link == null) fallbackToPage() else startPlayback(link)
            }
        }
    }

    private fun fallbackToPage() {
        if (gaveUp) return
        gaveUp = true
        releasePlayback()
        Toast.makeText(
            this,
            "Live playback unavailable — opening the stream page",
            Toast.LENGTH_LONG,
        ).show()
        if (pageUrl.isNotEmpty()) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl)))
            } catch (e: Exception) {
                // Nothing sensible left to open; the toast already explained.
            }
        }
        finish()
    }

    private fun releasePlayback() {
        player?.release()
        player = null
        if (::playerView.isInitialized) playerView.player = null
        mjpeg?.stop()
        mjpeg = null
    }

    private fun showStatus(text: String?) {
        if (text == null) {
            statusText.visibility = View.GONE
        } else {
            statusText.text = text
            statusText.visibility = View.VISIBLE
        }
    }
}

/**
 * Minimal motion-JPEG reader for the one camera that serves raw MJPEG
 * (multipart/x-mixed-replace): scan the byte stream for JPEG SOI/EOI
 * markers and decode each complete frame. Frames are decoded as they
 * arrive; the camera's rate is a few fps, which this handles comfortably.
 */
private class MjpegStreamer(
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
            conn.setRequestProperty("User-Agent", "FernieCamWidget/1.2 (Android)")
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
