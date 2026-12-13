package ca.seansarrasin.ferniecam

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.time.Instant
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * In-app live player (vc3; fullscreen + self-healing links in vc4).
 *
 * Server streams publish their current live-playback URL in their meta
 * JSON (<id>.json on the snapshot branch — see LiveLinks). This screen
 * re-reads that JSON when it opens, then plays the stream in-app:
 * HLS via Media3 ExoPlayer, the one direct-MJPEG camera via the shared
 * MjpegStreamer. The Angelcam stream's published URL is usually
 * expired (token ~2 h, snapshot runs ~6–8 h apart), so when the meta
 * carries the Angelcam iframe URL and the published link is stale, the
 * player resolves a fresh playlist from the iframe page itself — and
 * tries that once more after a playback error before re-reading the
 * meta. When every attempt fails it shows an in-app error panel with
 * Retry / Open-stream-page buttons; it never bounces to the browser
 * on its own (vc3 behaviour Sean asked to drop).
 *
 * The player is true fullscreen: system bars hidden, the title/close
 * chrome starts hidden, a tap on the video toggles chrome + system
 * bars, and visible chrome auto-hides after ~3 s. These cameras are
 * silent; no audio handling is needed.
 *
 * vc9 ("Peak Cams"): the player reuses the meta MainActivity
 * pre-warmed into LiveLinkLoader's cache (error recovery still
 * refetches fresh), plays through the tuned PlaybackTuning buffers,
 * and holds the camera's latest snapshot as a poster until the first
 * frame renders — the Nest/Powderkeg chain is slow enough that the
 * wait used to be a black screen.
 */
class PlayerActivity : Activity() {

    companion object {
        const val EXTRA_NAME = "ca.seansarrasin.ferniecam.extra.NAME"
        const val EXTRA_PAGE_URL = "ca.seansarrasin.ferniecam.extra.PAGE_URL"
        const val EXTRA_META_URL = "ca.seansarrasin.ferniecam.extra.META_URL"
        const val EXTRA_STREAM_ID = "ca.seansarrasin.ferniecam.extra.STREAM_ID"
        private const val CHROME_HIDE_DELAY_MS = 3_000L
    }

    private val executor = Executors.newCachedThreadPool()
    private val chromeHandler = Handler(Looper.getMainLooper())

    private lateinit var playerView: PlayerView
    private lateinit var mjpegView: ImageView
    private lateinit var posterView: ImageView
    private lateinit var chrome: View
    private lateinit var statusText: TextView
    private lateinit var errorPanel: View

    private var streamName = "Live stream"
    private var pageUrl = ""
    private var metaUrl: String? = null

    private var player: ExoPlayer? = null
    private var mjpeg: MjpegStreamer? = null
    private var currentLink: LiveLinks.LiveLink? = null
    private var metaInfo: LiveLinks.MetaInfo? = null
    private var freshResolveTried = false
    private var metaRefetchTried = false
    private var gaveUp = false
    private var chromeVisible = false

    private var tapDownAt = 0L
    private var tapDownX = 0f
    private var tapDownY = 0f

    private val hideChromeRunnable = Runnable { setChromeVisible(false) }

    /**
     * Tap detector layered over the video views: a quick, small touch
     * toggles the chrome. Returns false so the views keep their own
     * touch handling (the Media3 controller stays usable for HLS).
     */
    private val videoTapListener = View.OnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapDownAt = event.eventTime
                tapDownX = event.x
                tapDownY = event.y
            }
            MotionEvent.ACTION_UP -> {
                val quick = event.eventTime - tapDownAt < 300
                val still = abs(event.x - tapDownX) + abs(event.y - tapDownY) < 24f
                if (quick && still) setChromeVisible(!chromeVisible)
            }
        }
        false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.player_view)
        mjpegView = findViewById(R.id.mjpeg_view)
        posterView = findViewById(R.id.player_poster)
        chrome = findViewById(R.id.player_chrome)
        statusText = findViewById(R.id.player_status)
        errorPanel = findViewById(R.id.player_error)
        streamName = intent.getStringExtra(EXTRA_NAME) ?: "Live stream"
        pageUrl = intent.getStringExtra(EXTRA_PAGE_URL) ?: ""
        metaUrl = intent.getStringExtra(EXTRA_META_URL)
        findViewById<TextView>(R.id.player_title).text = streamName
        findViewById<View>(R.id.player_close).setOnClickListener { finish() }
        findViewById<Button>(R.id.player_error_retry).setOnClickListener { retryFromError() }
        findViewById<Button>(R.id.player_error_open_page).setOnClickListener { openStreamPage() }
        playerView.setOnTouchListener(videoTapListener)
        mjpegView.setOnTouchListener(videoTapListener)
        chrome.visibility = View.GONE
        enterFullscreen()
        loadPoster()
        loadLinkAndPlay()
    }

    /**
     * vc9: put the camera's latest snapshot behind the (not yet
     * rendering) video so a slow stream — the Nest camera above all —
     * opens onto its last frame instead of a black wait. The poster
     * hides the moment the first real frame renders.
     */
    private fun loadPoster() {
        val streamId = intent.getStringExtra(EXTRA_STREAM_ID) ?: return
        executor.execute {
            val snap = SnapshotFetcher.loadCache(filesDir, streamId) ?: return@execute
            val bmp = FernieCamWidgetProvider.decodeDownscaled(snap.imageBytes)
                ?: return@execute
            runOnUiThread {
                if (!isFinishing) posterView.setImageBitmap(bmp)
            }
        }
    }

    private fun hidePoster() {
        posterView.visibility = View.GONE
    }

    override fun onResume() {
        super.onResume()
        if (!chromeVisible) enterFullscreen()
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
        chromeHandler.removeCallbacks(hideChromeRunnable)
        releasePlayback()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !chromeVisible) enterFullscreen()
    }

    // ------------------------------------------------------------- fullscreen

    private fun enterFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
                )
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    private fun showSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    /** Chrome and system bars move together; visible chrome auto-hides. */
    private fun setChromeVisible(visible: Boolean) {
        chromeVisible = visible
        chrome.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) showSystemBars() else enterFullscreen()
        chromeHandler.removeCallbacks(hideChromeRunnable)
        if (visible) chromeHandler.postDelayed(hideChromeRunnable, CHROME_HIDE_DELAY_MS)
    }

    // ------------------------------------------------------------ link loading

    private fun loadLinkAndPlay() {
        val meta = metaUrl
        if (meta == null) {
            showErrorPanel()
            return
        }
        showStatus("Loading live stream…")
        executor.execute {
            val loaded = LiveLinkLoader.fetchMeta(meta)
            var link = loaded?.info?.link
            var freshTried = false
            if (loaded != null && LiveLinks.shouldResolveFresh(loaded.info, Instant.now())) {
                freshTried = true
                val fresh = loaded.info.iframeUrl?.let {
                    LiveLinkLoader.resolveFreshPlaylist(it)
                }
                link = LiveLinks.chooseLink(link, fresh)
            }
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                if (loaded != null) metaInfo = loaded.info
                freshResolveTried = freshTried
                if (link == null) showErrorPanel() else startPlayback(link)
            }
        }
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
        val exo = PlayerFactory.tunedPlayer(this)
        player = exo
        playerView.player = exo
        playerView.keepScreenOn = true
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                hidePoster()
            }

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
                        hidePoster()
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

    /**
     * Recovery ladder after a playback error: (1) a fresh Angelcam
     * resolve when an iframe URL is known and one hasn't been tried;
     * (2) one re-read of the meta JSON; (3) the in-app error panel.
     */
    private fun onPlaybackFailed() {
        if (gaveUp || isFinishing) return
        releasePlayback()
        val iframe = metaInfo?.iframeUrl
        if (iframe != null && !freshResolveTried) {
            freshResolveTried = true
            showStatus("Reconnecting…")
            executor.execute {
                val fresh = LiveLinkLoader.resolveFreshPlaylist(iframe)
                runOnUiThread {
                    if (isFinishing || gaveUp) return@runOnUiThread
                    val link = LiveLinks.chooseLink(null, fresh)
                    if (link == null) refetchMetaAndRetry() else startPlayback(link)
                }
            }
            return
        }
        refetchMetaAndRetry()
    }

    private fun refetchMetaAndRetry() {
        val meta = metaUrl
        if (meta == null || metaRefetchTried) {
            showErrorPanel()
            return
        }
        metaRefetchTried = true
        showStatus("Reconnecting…")
        executor.execute {
            // Error recovery must re-read the meta, never the cache.
            val loaded = LiveLinkLoader.fetchMeta(meta, allowCache = false)
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                if (loaded != null) metaInfo = loaded.info
                val link = loaded?.info?.link
                if (link == null) showErrorPanel() else startPlayback(link)
            }
        }
    }

    // ------------------------------------------------------------- error panel

    private fun showErrorPanel() {
        if (gaveUp) return
        gaveUp = true
        releasePlayback()
        showStatus(null)
        errorPanel.visibility = View.VISIBLE
    }

    private fun retryFromError() {
        errorPanel.visibility = View.GONE
        posterView.visibility = View.VISIBLE
        gaveUp = false
        freshResolveTried = false
        metaRefetchTried = false
        currentLink = null
        loadLinkAndPlay()
    }

    /** The old vc3 fallback, now only on an explicit tap. */
    private fun openStreamPage() {
        if (pageUrl.isEmpty()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl)))
        } catch (e: Exception) {
            // Nothing sensible left to open; the panel stays up.
        }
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
