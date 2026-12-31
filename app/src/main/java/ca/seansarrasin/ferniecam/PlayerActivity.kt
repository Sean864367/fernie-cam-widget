package ca.seansarrasin.ferniecam

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.mediarouter.app.MediaRouteButton
import androidx.media3.cast.MediaRouteButtonFactory
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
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
 *
 * vc11 (Chromecast): playback now runs through the shared
 * [PlaybackService]'s CastPlayer (Jetpack Media3 Cast, per the Google
 * media3-cast skill) driven by a MediaController. The cast button in
 * the chrome opens the standard route chooser; picking a Chromecast
 * hands the feed's direct URL to the TV, which streams it itself —
 * the phone only hands off. HLS feeds cast as live video; the MJPEG
 * camera cannot be played by the Default Media Receiver, so while
 * casting it the TV shows the camera's latest snapshot photo,
 * refreshed every [CastMedia.PHOTO_REFRESH_MS] (see CastMedia).
 * Opening a different camera while casting loads that camera's feed
 * on the TV instead. Leaving this screen stops local playback as
 * before, but a cast in progress keeps playing on the TV (the media
 * notification / cast button can stop it). This activity extends
 * FragmentActivity and uses an AppCompat-descendant theme because
 * the MediaRouteButton dialog requires both.
 *
 * vc12 (YouTube live streams): the Fernie Alpine Griz / Lizard Bowl /
 * White Pass cams and St. Eugene play through the embedded YouTube
 * IFrame player in a WebView (see YoutubeLive). The meta's
 * "youtube_live" flag short-circuits a known-offline stream straight
 * to the error panel ("This live stream is offline right now");
 * otherwise the embed's own events judge — PLAYING hides the poster,
 * an error (or 25 s without PLAYING) runs the meta-refetch recovery
 * once and then the same panel. While casting, a YouTube cam gets
 * the photo treatment like MJPEG: the Default Media Receiver cannot
 * host a web embed, so the TV shows the camera's latest snapshot —
 * which for these cams is YouTube's current live thumbnail.
 *
 * vc16 (landscape = true fullscreen): rotating the phone to
 * landscape while a camera is up takes the picture true fullscreen —
 * it scales to FILL the screen (cropping the overflow instead of
 * letterboxing between black bars) and the window extends into the
 * display-cutout area; rotating back to portrait restores the
 * letterboxed whole-picture view. The decision logic is the pure
 * [PlayerOrientation]; the manifest's configChanges declaration
 * means rotation never recreates this activity, so the stream, the
 * MJPEG reader and the YouTube embed all keep playing untouched —
 * only view scale modes, the cutout mode and the chrome change.
 * System bars stay hidden in both orientations (vc4), and entering
 * landscape also puts any visible chrome away.
 *
 * vc17 (loading indicator): every feed type now reports into the
 * pure [PlayerLoading] stage machine, which drives one loading
 * overlay — spinner, camera name, "Loading…"/"Buffering…" label —
 * over the poster and feed views whenever a feed is connecting or
 * rebuffering: the initial load, a feed switch, the recovery
 * ladder, an HLS stall (STATE_BUFFERING), an MJPEG stall (a frame
 * watchdog — the camera serves a few fps, so 10 s without a frame
 * is a stall, ahead of the streamer's 30 s read timeout), and a
 * YouTube embed reporting BUFFERING (the embed page now forwards
 * it). The first frame (or the embed's PLAYING) hides it, the
 * error panel replaces it, and while casting the phone keeps the
 * poster + casting status instead — no spinner. PlayerView's own
 * buffering spinner is disabled in the layout so the two never
 * stack. The old centred "Loading live stream…" status text is
 * gone; the status line now carries casting messages only.
 *
 * vc13 (first-tap fast start): MainActivity's pre-warm now resolves
 * the FINAL playable link for every live stream at app-open time —
 * including the Angelcam fresh-playlist resolve — into
 * LiveLinkLoader's resolved cache. On open, a cached link still
 * inside its trust window (see LiveLinks.isResolvedUsable) starts
 * playback immediately with zero network calls first; the meta
 * fetch-then-resolve chain below runs only when no usable cached
 * link exists, and the recovery ladder still revalidates a cached
 * link that errors (evicting it first). HLS items are built by
 * PlayerFactory.liveHlsItem, which pins playback to the live edge —
 * vc12 and earlier could start an Angelcam stream on the black
 * "loading" slate segment at the back of its playlist window.
 *
 * vc18 (Fernie Fox freeze): an HLS feed whose Angelcam token
 * expires mid-viewing never raises a playback error — ExoPlayer
 * retries the dead link indefinitely and the picture froze behind
 * the "Buffering…" overlay. Two mechanisms close the gap, both
 * decided by pure logic (PlayerLoading / LiveLinks) and driven by
 * a 2 s watchdog while an HLS item is current: (1) a stall rule —
 * continuous STATE_BUFFERING past
 * [PlayerLoading.HLS_STALL_THRESHOLD_MS] is treated as a stalled
 * link: evict the cached resolved link, re-resolve fresh, restart
 * at the live edge, at most [PlayerLoading.MAX_HLS_STALL_RETRIES]
 * consecutive times before the error panel; (2) a proactive
 * refresh — when the playing Angelcam link's resolution age
 * passes [LiveLinks.PROACTIVE_REFRESH_AGE_MINUTES] (the token
 * lives ~120), a fresh playlist is resolved and swapped in at the
 * live edge before the old token dies, casting included (the TV
 * streams the URL itself). See SPEC vc18.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : FragmentActivity() {

    companion object {
        const val EXTRA_NAME = "ca.seansarrasin.ferniecam.extra.NAME"
        const val EXTRA_PAGE_URL = "ca.seansarrasin.ferniecam.extra.PAGE_URL"
        const val EXTRA_META_URL = "ca.seansarrasin.ferniecam.extra.META_URL"
        const val EXTRA_STREAM_ID = "ca.seansarrasin.ferniecam.extra.STREAM_ID"
        const val EXTRA_IMAGE_URL = "ca.seansarrasin.ferniecam.extra.IMAGE_URL"
        private const val CHROME_HIDE_DELAY_MS = 3_000L

        /** vc12: an embed that has not reached PLAYING by then has failed. */
        private const val YOUTUBE_START_TIMEOUT_MS = 25_000L

        /** vc12: the error panel's wording for a YouTube stream that is down. */
        private const val YOUTUBE_OFFLINE_MESSAGE = "This live stream is offline right now"

        /** vc17: how often the MJPEG frame watchdog re-checks for a stall. */
        private const val MJPEG_STALL_CHECK_MS = 2_000L

        /** vc18: how often the HLS watchdog re-checks for a stall / refresh. */
        private const val HLS_WATCHDOG_CHECK_MS = 2_000L

        /** vc18: delay before retrying a failed proactive refresh. */
        private const val PROACTIVE_RETRY_DELAY_MS = 5 * 60_000L
    }

    private val executor = Executors.newCachedThreadPool()
    private val chromeHandler = Handler(Looper.getMainLooper())

    private lateinit var playerView: PlayerView
    private lateinit var mjpegView: ImageView
    private lateinit var youtubeView: WebView
    private lateinit var posterView: ImageView
    private lateinit var chrome: View
    private lateinit var statusText: TextView
    private lateinit var errorPanel: View
    private lateinit var errorTitle: TextView
    private lateinit var loadingOverlay: View
    private lateinit var loadingLabel: TextView

    /** vc17: the loading-indicator stage (see PlayerLoading). */
    private var loadingStage = PlayerLoading.Stage.CONNECTING

    /** vc17: wall-clock time of the last MJPEG frame; 0 = none yet. */
    private var mjpegLastFrameAtMs = 0L

    private var streamName = "Live stream"
    private var streamId = ""
    private var pageUrl = ""
    private var metaUrl: String? = null
    private var imageUrl: String? = null

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var playbackRemote = false

    private var mjpeg: MjpegStreamer? = null

    /** vc12: the video id currently loaded in the YouTube embed, if any. */
    private var youtubeLoadedId: String? = null

    /** vc12: true once the embed reports it is actually playing. */
    private var youtubePlaying = false

    private var currentLink: LiveLinks.LiveLink? = null
    private var metaInfo: LiveLinks.MetaInfo? = null
    private var freshResolveTried = false
    private var metaRefetchTried = false
    private var gaveUp = false
    private var chromeVisible = false

    /**
     * vc18: the resolved link currently playing, with the moment
     * the link itself was resolved — the proactive-refresh rule
     * (LiveLinks.shouldProactivelyRefresh) reads its age. Kept in
     * step with [currentLink] on every start: fast path, fetch
     * path, and every recovery-ladder / stall restart.
     */
    private var currentResolved: LiveLinks.ResolvedLink? = null

    /**
     * vc18: wall-clock start of the current continuous HLS
     * buffering stretch; 0 = not buffering. Set on STATE_BUFFERING,
     * cleared on STATE_READY and on the first rendered frame;
     * PlayerLoading.isHlsStalled owns the threshold decision.
     */
    private var hlsBufferingSinceMs = 0L

    /**
     * vc18: consecutive stall recoveries for the current feed. The
     * budget is PlayerLoading.MAX_HLS_STALL_RETRIES; it resets
     * whenever a frame renders again (a recovery that produced
     * pictures was a good one) and on every fresh load.
     */
    private var hlsStallRetries = 0

    /** vc18: a proactive-refresh resolve is already in flight. */
    private var proactiveRefreshInFlight = false

    /** vc18: no proactive-refresh attempt before this wall-clock time. */
    private var proactiveRetryAfterMs = 0L

    /** vc16: the orientation presentation currently applied to the views. */
    private var presentation = PlayerOrientation.Presentation.STANDARD

    /** The un-busted snapshot URL currently shown on the TV, if any. */
    private var photoUrlBase: String? = null

    private var tapDownAt = 0L
    private var tapDownX = 0f
    private var tapDownY = 0f

    private val hideChromeRunnable = Runnable { setChromeVisible(false) }

    /** vc12: no PLAYING event from the embed within the timeout = failure. */
    private val youtubeTimeoutRunnable = Runnable {
        if (!youtubePlaying) onYoutubeFailed()
    }

    /**
     * vc17: MJPEG stall watchdog. The streamer only reports an
     * error when its 30 s read timeout fires; a feed that goes
     * quiet mid-play would otherwise just freeze. While the MJPEG
     * feed is live this re-checks the last-frame time and reports
     * the stall (PlayerLoading owns the threshold); the next frame
     * reports FIRST_FRAME and the indicator clears.
     */
    private val mjpegStallRunnable = object : Runnable {
        override fun run() {
            if (mjpeg == null || gaveUp || isFinishing) return
            if (PlayerLoading.isMjpegStalled(
                    mjpegLastFrameAtMs,
                    System.currentTimeMillis(),
                )
            ) {
                onLoadingEvent(PlayerLoading.Event.BUFFERING_STARTED)
            }
            chromeHandler.postDelayed(this, MJPEG_STALL_CHECK_MS)
        }
    }

    /**
     * vc18: HLS watchdog. Runs while an HLS item is current (armed
     * by applyHls, stopped by the other feed paths and by
     * releasePlayback). The stall half is local-only — while
     * casting, the TV's buffering is the TV's business (the vc17
     * rule); the proactive-refresh half runs either way, because
     * while casting the TV streams this URL itself and its token
     * dies on the same schedule.
     */
    private val hlsWatchdogRunnable = object : Runnable {
        override fun run() {
            if (gaveUp || isFinishing) return
            if (currentLink?.kind != LiveLinks.Kind.HLS) return
            if (!playbackRemote &&
                PlayerLoading.isHlsStalled(
                    hlsBufferingSinceMs,
                    System.currentTimeMillis(),
                )
            ) {
                // onHlsStalled restarts playback (which re-arms this
                // watchdog via applyHls) or gives up to the error
                // panel (releasePlayback stops it) — either way this
                // posting is done.
                onHlsStalled()
                return
            }
            maybeProactiveRefresh()
            chromeHandler.postDelayed(this, HLS_WATCHDOG_CHECK_MS)
        }
    }

    private fun startHlsWatchdog() {
        chromeHandler.removeCallbacks(hlsWatchdogRunnable)
        chromeHandler.postDelayed(hlsWatchdogRunnable, HLS_WATCHDOG_CHECK_MS)
    }

    private fun stopHlsWatchdog() {
        chromeHandler.removeCallbacks(hlsWatchdogRunnable)
    }

    /**
     * vc12: events from the embedded YouTube player (see
     * YoutubeLive.playerHtml). Callbacks arrive on a WebView thread —
     * everything hops to the UI thread and re-checks the lifecycle.
     */
    private inner class YoutubeBridge {
        @JavascriptInterface
        fun onEvent(event: String) {
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                when {
                    event == "playing" -> {
                        youtubePlaying = true
                        chromeHandler.removeCallbacks(youtubeTimeoutRunnable)
                        hidePoster()
                        showStatus(null)
                        onLoadingEvent(PlayerLoading.Event.FIRST_FRAME)
                    }
                    // vc17: the embed stalled — the indicator returns
                    // until PLAYING reports again.
                    event == "buffering" ->
                        onLoadingEvent(PlayerLoading.Event.BUFFERING_STARTED)
                    event.startsWith("error") -> onYoutubeFailed()
                    // "ready": the start timeout still guards the wait.
                }
            }
        }
    }

    /** Periodically reloads the cast photo item with a fresh URL. */
    private val photoRefreshRunnable = object : Runnable {
        override fun run() {
            val c = controller
            val base = photoUrlBase
            if (c == null || base == null || !playbackRemote || gaveUp || isFinishing) return
            val item = MediaItem.Builder()
                .setUri(CastMedia.refreshedUrl(base, System.currentTimeMillis()))
                .setMediaId(CastMedia.photoMediaId(streamId))
                .setMimeType(CastMedia.PHOTO_MIME_TYPE)
                .build()
            c.setMediaItem(item)
            c.prepare()
            c.playWhenReady = true
            chromeHandler.postDelayed(this, CastMedia.PHOTO_REFRESH_MS)
        }
    }

    private val controllerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            // Remote playback renders on the TV, not here — the poster
            // stays up on the phone as the "now casting" backdrop.
            if (!playbackRemote) {
                hidePoster()
                // vc18: a rendered frame proves the link — the stall
                // clock and the consecutive-stall budget reset.
                hlsBufferingSinceMs = 0L
                hlsStallRetries = 0
                onLoadingEvent(PlayerLoading.Event.FIRST_FRAME)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // vc17: HLS connecting/rebuffering drives the loading
            // indicator. Remote state changes are the TV's business;
            // the phone stays in the CASTING stage.
            if (playbackRemote) return
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    // vc18: start the continuous-buffering clock the
                    // stall watchdog reads (first transition only —
                    // repeated BUFFERING reports must not restart it).
                    if (hlsBufferingSinceMs == 0L) {
                        hlsBufferingSinceMs = System.currentTimeMillis()
                    }
                    onLoadingEvent(PlayerLoading.Event.BUFFERING_STARTED)
                }
                Player.STATE_READY -> {
                    hlsBufferingSinceMs = 0L
                    onLoadingEvent(PlayerLoading.Event.BUFFERING_ENDED)
                }
                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            onPlaybackFailed()
        }

        override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) {
            // Media3 Cast skill rule: rebind the PlayerView when the
            // playback location shifts, or the surface can freeze.
            playerView.player = null
            playerView.player = controller
            val remote = deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
            if (remote != playbackRemote) {
                playbackRemote = remote
                // vc18: the stall clock belongs to one playback
                // location; a flip restarts it (state callbacks from
                // the other location never maintained it).
                hlsBufferingSinceMs = 0L
                onLoadingEvent(
                    if (remote) {
                        PlayerLoading.Event.CASTING_STARTED
                    } else {
                        PlayerLoading.Event.CASTING_ENDED
                    }
                )
                applyPlayback()
            }
        }
    }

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
        youtubeView = findViewById(R.id.player_youtube)
        posterView = findViewById(R.id.player_poster)
        chrome = findViewById(R.id.player_chrome)
        statusText = findViewById(R.id.player_status)
        errorPanel = findViewById(R.id.player_error)
        errorTitle = findViewById(R.id.player_error_title)
        loadingOverlay = findViewById(R.id.player_loading)
        loadingLabel = findViewById(R.id.player_loading_label)
        streamName = intent.getStringExtra(EXTRA_NAME) ?: "Live stream"
        streamId = intent.getStringExtra(EXTRA_STREAM_ID) ?: ""
        pageUrl = intent.getStringExtra(EXTRA_PAGE_URL) ?: ""
        metaUrl = intent.getStringExtra(EXTRA_META_URL)
        imageUrl = intent.getStringExtra(EXTRA_IMAGE_URL)
        findViewById<TextView>(R.id.player_title).text = streamName
        // vc17: the loading overlay names the camera it is waiting on.
        findViewById<TextView>(R.id.player_loading_name).text = streamName
        // The stage starts at CONNECTING: the indicator is up from
        // the first moment, over the poster (or black, when no
        // snapshot is cached yet) — never a silent wait.
        refreshLoadingOverlay()
        findViewById<View>(R.id.player_close).setOnClickListener { finish() }
        findViewById<Button>(R.id.player_error_retry).setOnClickListener { retryFromError() }
        findViewById<Button>(R.id.player_error_open_page).setOnClickListener { openStreamPage() }
        val castButton = findViewById<MediaRouteButton>(R.id.player_cast_button)
        val setUpFuture = MediaRouteButtonFactory.setUpMediaRouteButton(this, castButton)
        Futures.addCallback(
            setUpFuture,
            object : FutureCallback<Void> {
                override fun onSuccess(result: Void?) = Unit
                override fun onFailure(t: Throwable) {
                    // No Cast framework available (e.g. no Play
                    // services): the button simply stays inert and
                    // local playback is unaffected.
                    castButton.visibility = View.GONE
                }
            },
            ContextCompat.getMainExecutor(this),
        )
        playerView.setOnTouchListener(videoTapListener)
        mjpegView.setOnTouchListener(videoTapListener)
        posterView.setOnTouchListener(videoTapListener)
        setupYoutubeView()
        youtubeView.setOnTouchListener(videoTapListener)
        chrome.visibility = View.GONE
        // vc16: a player opened with the phone already sideways
        // starts in the landscape presentation; no rotation event
        // will arrive to ask for it.
        applyPresentation(
            PlayerOrientation.presentationFor(resources.configuration.orientation),
            force = true,
        )
        enterFullscreen()
        loadPoster()
        loadLinkAndPlay()
    }

    /**
     * vc16: rotation arrives here, not as a recreate — the manifest
     * declares configChanges for orientation/screenSize, so playback
     * (controller, MJPEG streamer, YouTube embed) is never touched
     * by a rotation; only the presentation is re-applied.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPresentation(PlayerOrientation.presentationFor(newConfig.orientation))
    }

    /**
     * vc16: apply a [PlayerOrientation.Presentation] to the live
     * views. Landscape fills the screen: the HLS PlayerView switches
     * from fit (letterbox) to zoom (fill, cropping the overflow),
     * the MJPEG view and the snapshot poster switch from fitCenter
     * to centerCrop, and the window extends into the display cutout
     * so the picture reaches the physical edge. Portrait restores
     * the fit views and the default cutout behaviour. Entering
     * landscape also hides any visible chrome (a tap brings it
     * back, as before); entering portrait leaves the chrome state
     * alone. The YouTube embed needs nothing: it already fills its
     * view, and its own player letterboxes internally.
     *
     * Safe to call in any playback state: while casting, the
     * PlayerView is hidden and only the poster's scale changes (the
     * TV is unaffected); with the error panel up, only the views
     * behind it rescale. No-change transitions are skipped so
     * unrelated configuration callbacks never churn the surface.
     */
    private fun applyPresentation(
        next: PlayerOrientation.Presentation,
        force: Boolean = false,
    ) {
        if (!force && !PlayerOrientation.isChange(presentation, next)) return
        presentation = next
        val fullscreen = next == PlayerOrientation.Presentation.LANDSCAPE_FULLSCREEN
        playerView.resizeMode =
            if (fullscreen) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        val scaleType =
            if (fullscreen) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        mjpegView.scaleType = scaleType
        posterView.scaleType = scaleType
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode =
                if (PlayerOrientation.extendsIntoCutout(next)) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            window.attributes = attrs
        }
        if (fullscreen) {
            if (chromeVisible) setChromeVisible(false) else enterFullscreen()
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        Futures.addCallback(
            future,
            object : FutureCallback<MediaController> {
                override fun onSuccess(result: MediaController) {
                    controller = result
                    playbackRemote =
                        result.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE
                    result.addListener(controllerListener)
                    playerView.player = result
                    // A link resolved before the controller connected
                    // is applied now; a cast already playing THIS
                    // camera (same media id) is left untouched.
                    applyPlayback()
                }

                override fun onFailure(t: Throwable) {
                    showErrorPanel()
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    override fun onStop() {
        // Leaving the player stops local playback exactly as vc3–vc10
        // did; a cast in progress belongs to the TV now and keeps
        // playing in PlaybackService.
        if (!playbackRemote) {
            controller?.stop()
            controller?.clearMediaItems()
        }
        controller?.removeListener(controllerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        if (::playerView.isInitialized) playerView.player = null
        super.onStop()
    }

    /**
     * vc9: put the camera's latest snapshot behind the (not yet
     * rendering) video so a slow stream — the Nest camera above all —
     * opens onto its last frame instead of a black wait. The poster
     * hides the moment the first real frame renders.
     */
    private fun loadPoster() {
        if (streamId.isEmpty()) return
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
        if (::youtubeView.isInitialized) {
            youtubeView.onResume()
            // A WebView pause can leave the embed paused; nudge it.
            if (youtubeLoadedId != null && !gaveUp) {
                youtubeView.evaluateJavascript(
                    "if (window.player && player.playVideo) player.playVideo();",
                    null,
                )
            }
        }
        // After a pause (which stops local playback), resume applying
        // the current link: HLS replays through the controller, the
        // MJPEG streamer restarts. A cast is not interrupted.
        if (!gaveUp && currentLink != null) applyPlayback()
    }

    override fun onPause() {
        super.onPause()
        // vc18: no stall recoveries or proactive swaps while
        // backgrounded (spec row 14: no background playback);
        // onResume's applyPlayback re-arms the watchdog via applyHls.
        stopHlsWatchdog()
        if (::youtubeView.isInitialized) youtubeView.onPause()
        if (!playbackRemote) {
            controller?.pause()
            stopMjpeg()
        }
    }

    override fun onDestroy() {
        chromeHandler.removeCallbacksAndMessages(null)
        stopMjpeg()
        if (::youtubeView.isInitialized) {
            stopYoutube()
            youtubeView.destroy()
        }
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

    private fun loadLinkAndPlay(allowCache: Boolean = true) {
        // vc17: every (re)load — initial open, error retry — puts
        // the loading indicator up until a feed reports a frame.
        onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        // vc18: a fresh load starts with a clean stall slate.
        hlsBufferingSinceMs = 0L
        hlsStallRetries = 0
        proactiveRetryAfterMs = 0L
        currentResolved = null
        val meta = metaUrl
        if (meta == null) {
            showErrorPanel()
            return
        }
        // vc13 fast path: a link the pre-warm (or an earlier play)
        // already resolved and that is still inside its trust window
        // plays immediately — no meta fetch, no Angelcam iframe
        // fetch, nothing on the network before the stream itself. If
        // it errors, onPlaybackFailed evicts it and the recovery
        // ladder revalidates as before.
        if (allowCache) {
            LiveLinkLoader.cachedResolvedLink(meta)?.let { resolved ->
                metaInfo = resolved.info
                freshResolveTried = resolved.freshResolved
                // vc18: the proactive-refresh rule ages this link.
                currentResolved = resolved
                startPlayback(resolved.link)
                return
            }
        }
        executor.execute {
            val loaded = LiveLinkLoader.fetchMeta(meta, allowCache = allowCache)
            var link = loaded?.info?.link
            var freshTried = false
            var freshUrl: String? = null
            if (loaded != null && LiveLinks.shouldResolveFresh(loaded.info, Instant.now())) {
                freshTried = true
                freshUrl = loaded.info.iframeUrl?.let {
                    LiveLinkLoader.resolveFreshPlaylist(it)
                }
                link = LiveLinks.chooseLink(link, freshUrl)
            }
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                if (loaded != null) metaInfo = loaded.info
                freshResolveTried = freshTried
                if (link == null) {
                    showErrorPanel()
                } else {
                    // vc13: stash the resolved link so the next open
                    // of this camera takes the fast path above.
                    if (loaded != null) {
                        LiveLinks.resolveFinalLink(loaded.info, freshUrl, Instant.now())
                            ?.let { resolved ->
                                LiveLinkLoader.resolvedCache.put(meta, resolved, Instant.now())
                                // vc18: the proactive-refresh rule
                                // ages the link actually playing.
                                currentResolved = resolved
                            }
                    }
                    startPlayback(link)
                }
            }
        }
    }

    // --------------------------------------------------------------- playback

    private fun startPlayback(link: LiveLinks.LiveLink) {
        currentLink = link
        // vc18: a (re)started feed begins a fresh buffering stretch;
        // the clock is set by its own STATE_BUFFERING callbacks.
        hlsBufferingSinceMs = 0L
        // vc17: a (re)started feed is connecting until its first
        // frame — this also covers the recovery ladder's restarts.
        onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        applyPlayback()
    }

    /**
     * Route the current link to wherever playback belongs right now:
     * the shared CastPlayer (phone or TV) for HLS, the local MJPEG
     * streamer on the phone, the YouTube embed for a YouTube cam, or —
     * while casting an MJPEG/YouTube camera — its snapshot photo on
     * the TV. Re-run whenever the link changes or the playback
     * location (local/remote) flips.
     */
    private fun applyPlayback() {
        val link = currentLink ?: return
        if (gaveUp || isFinishing) return
        when (link.kind) {
            LiveLinks.Kind.HLS -> applyHls(link.url)
            LiveLinks.Kind.MJPEG -> applyMjpeg(link.url)
            LiveLinks.Kind.YOUTUBE -> applyYoutube(link)
        }
    }

    private fun applyHls(url: String) {
        stopPhotoRefresh()
        photoUrlBase = null
        stopMjpeg()
        stopYoutube()
        // vc18: an HLS item is current — the stall / proactive
        // refresh watchdog watches it from here.
        startHlsWatchdog()
        mjpegView.visibility = View.GONE
        youtubeView.visibility = View.GONE
        if (playbackRemote) {
            // The video renders on the TV; the phone keeps the poster
            // up as the casting backdrop.
            playerView.visibility = View.GONE
            posterView.visibility = View.VISIBLE
            showStatus("Casting to TV — $streamName")
            onLoadingEvent(PlayerLoading.Event.CASTING_STARTED)
        } else {
            playerView.visibility = View.VISIBLE
            showStatus(null)
        }
        val c = controller ?: return // applied when the controller connects
        val wantId = CastMedia.videoMediaId(streamId)
        if (c.mediaItemCount == 0 || c.currentMediaItem?.mediaId != wantId) {
            // vc13: live-edge item (see PlayerFactory.liveHlsItem).
            c.setMediaItem(PlayerFactory.liveHlsItem(url, wantId))
            c.prepare()
        }
        c.playWhenReady = true
    }

    private fun applyMjpeg(url: String) {
        // vc18: the HLS watchdog belongs to HLS items only.
        stopHlsWatchdog()
        if (!playbackRemote) {
            stopPhotoRefresh()
            photoUrlBase = null
            stopYoutube()
            youtubeView.visibility = View.GONE
            controller?.let {
                if (it.mediaItemCount > 0) {
                    it.stop()
                    it.clearMediaItems()
                }
            }
            playerView.visibility = View.GONE
            mjpegView.visibility = View.VISIBLE
            if (mjpeg == null) startMjpeg(url)
            return
        }
        // Casting: the Default Media Receiver cannot play MJPEG, so
        // the TV gets this camera's latest snapshot as a photo,
        // refreshed on a timer (CastMedia).
        applyCastPhoto(LiveLinks.LiveLink(LiveLinks.Kind.MJPEG, url))
    }

    /**
     * vc12: play a YouTube live-stream camera. While casting, the TV
     * cannot host the web embed, so it gets the photo treatment (the
     * camera's snapshot IS YouTube's current live thumbnail). Locally,
     * a stream the grabber last probed as offline — or a malformed
     * video id — goes straight to the unavailable panel; anything
     * else loads the embed and lets its events judge (see
     * YoutubeLive).
     */
    private fun applyYoutube(link: LiveLinks.LiveLink) {
        // vc18: the HLS watchdog belongs to HLS items only.
        stopHlsWatchdog()
        if (playbackRemote) {
            applyCastPhoto(link)
            return
        }
        stopPhotoRefresh()
        photoUrlBase = null
        stopMjpeg()
        mjpegView.visibility = View.GONE
        playerView.visibility = View.GONE
        controller?.let {
            if (it.mediaItemCount > 0) {
                it.stop()
                it.clearMediaItems()
            }
        }
        val videoId = link.url.trim()
        if (!YoutubeLive.isValidVideoId(videoId)) {
            stopYoutube()
            showErrorPanel()
            return
        }
        if (YoutubeLive.decide(metaInfo?.youtubeLive) ==
            YoutubeLive.Decision.SHOW_UNAVAILABLE
        ) {
            stopYoutube()
            showErrorPanel(YOUTUBE_OFFLINE_MESSAGE)
            return
        }
        youtubeView.visibility = View.VISIBLE
        if (youtubeLoadedId != videoId) {
            posterView.visibility = View.VISIBLE
            onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        }
        loadYoutubeEmbed(videoId)
    }

    /**
     * Casting a camera whose feed the Default Media Receiver cannot
     * play (MJPEG, YouTube): the TV gets the camera's latest snapshot
     * as a photo, refreshed on a timer (CastMedia).
     */
    private fun applyCastPhoto(link: LiveLinks.LiveLink) {
        stopMjpeg()
        stopYoutube()
        mjpegView.visibility = View.GONE
        youtubeView.visibility = View.GONE
        playerView.visibility = View.GONE
        posterView.visibility = View.VISIBLE
        showStatus("Casting to TV — $streamName (photo, updates every minute)")
        onLoadingEvent(PlayerLoading.Event.CASTING_STARTED)
        val plan = CastMedia.plan(link, isStillPhoto = false, imageUrl = imageUrl)
        val c = controller ?: return
        if (plan is CastMedia.Plan.Photo) {
            setPhotoItem(c, plan.url)
            startPhotoRefresh()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYoutubeView() {
        youtubeView.settings.javaScriptEnabled = true
        youtubeView.settings.mediaPlaybackRequiresUserGesture = false
        youtubeView.webViewClient = WebViewClient()
        youtubeView.addJavascriptInterface(YoutubeBridge(), "PeakCamsBridge")
    }

    /** Load (once per video id) the IFrame-player page and arm the timeout. */
    private fun loadYoutubeEmbed(videoId: String) {
        if (youtubeLoadedId == videoId) return
        youtubeLoadedId = videoId
        youtubePlaying = false
        youtubeView.loadDataWithBaseURL(
            "https://www.youtube-nocookie.com/",
            YoutubeLive.playerHtml(videoId),
            "text/html",
            "UTF-8",
            null,
        )
        chromeHandler.removeCallbacks(youtubeTimeoutRunnable)
        chromeHandler.postDelayed(youtubeTimeoutRunnable, YOUTUBE_START_TIMEOUT_MS)
    }

    private fun stopYoutube() {
        chromeHandler.removeCallbacks(youtubeTimeoutRunnable)
        youtubePlaying = false
        youtubeLoadedId = null
        if (::youtubeView.isInitialized) {
            youtubeView.loadUrl("about:blank")
            youtubeView.visibility = View.GONE
        }
    }

    /**
     * vc12 recovery ladder for the YouTube embed: one fresh meta
     * re-read (the liveness flag or the id may have moved), then the
     * unavailable panel. There is no Angelcam-style resolve for
     * YouTube, and a second embed attempt with the same meta would
     * fail the same way.
     */
    private fun onYoutubeFailed() {
        if (gaveUp || isFinishing) return
        // vc17: same as onPlaybackFailed — the retry is a reconnect,
        // so the indicator covers the meta re-read too.
        onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        releasePlayback()
        // vc13: same eviction as onPlaybackFailed — a link whose
        // playback just failed leaves the resolved cache.
        metaUrl?.let { LiveLinkLoader.resolvedCache.remove(it) }
        if (!metaRefetchTried) {
            refetchMetaAndRetry()
        } else {
            showErrorPanel(YOUTUBE_OFFLINE_MESSAGE)
        }
    }

    private fun setPhotoItem(c: MediaController, url: String) {
        val wantId = CastMedia.photoMediaId(streamId)
        if (c.mediaItemCount > 0 && c.currentMediaItem?.mediaId == wantId &&
            photoUrlBase == url
        ) {
            return // this photo is already on the TV
        }
        photoUrlBase = url
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaId(wantId)
            .setMimeType(CastMedia.PHOTO_MIME_TYPE)
            .build()
        c.setMediaItem(item)
        c.prepare()
        c.playWhenReady = true
    }

    private fun startPhotoRefresh() {
        stopPhotoRefresh()
        chromeHandler.postDelayed(photoRefreshRunnable, CastMedia.PHOTO_REFRESH_MS)
    }

    private fun stopPhotoRefresh() {
        chromeHandler.removeCallbacks(photoRefreshRunnable)
    }

    private fun startMjpeg(url: String) {
        // vc17: the MJPEG feed is connecting until its first frame;
        // the stall watchdog (see mjpegStallRunnable) watches for
        // mid-play stalls from there.
        onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        mjpegLastFrameAtMs = 0L
        chromeHandler.removeCallbacks(mjpegStallRunnable)
        chromeHandler.postDelayed(mjpegStallRunnable, MJPEG_STALL_CHECK_MS)
        mjpegView.keepScreenOn = true
        val streamer = MjpegStreamer(
            url = url,
            onFrame = { bmp ->
                runOnUiThread {
                    if (!isFinishing && !gaveUp) {
                        mjpegLastFrameAtMs = System.currentTimeMillis()
                        mjpegView.setImageBitmap(bmp)
                        hidePoster()
                        showStatus(null)
                        onLoadingEvent(PlayerLoading.Event.FIRST_FRAME)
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

    private fun stopMjpeg() {
        chromeHandler.removeCallbacks(mjpegStallRunnable)
        mjpegLastFrameAtMs = 0L
        mjpeg?.stop()
        mjpeg = null
    }

    /**
     * vc18: the HLS stall watchdog tripped — the feed has buffered
     * continuously past [PlayerLoading.HLS_STALL_THRESHOLD_MS]
     * without a hard error. The classic cause is the Angelcam token
     * expiring mid-viewing: ExoPlayer retries the dead link forever
     * and the picture freezes behind the "Buffering…" overlay.
     * Recovery is the error ladder's medicine aimed at a stall:
     * evict the cached resolved link, re-resolve fresh (Angelcam
     * iframe first, the meta re-read as fallback), restart at the
     * live edge. After [PlayerLoading.MAX_HLS_STALL_RETRIES]
     * consecutive stall recoveries the existing error panel takes
     * over; its manual Retry remains.
     */
    private fun onHlsStalled() {
        if (gaveUp || isFinishing) return
        hlsBufferingSinceMs = 0L
        if (!PlayerLoading.hlsStallRetryAllowed(hlsStallRetries)) {
            showErrorPanel()
            return
        }
        hlsStallRetries++
        // The recovery is a reconnect — the indicator covers it,
        // exactly as on the error ladder.
        onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        releasePlayback()
        // vc13 rule, same as the error path: a link that just failed
        // must not stay trusted in the resolved cache.
        metaUrl?.let { LiveLinkLoader.resolvedCache.remove(it) }
        val iframe = metaInfo?.iframeUrl
        if (iframe != null) {
            executor.execute {
                val fresh = LiveLinkLoader.resolveFreshPlaylist(iframe)
                runOnUiThread {
                    if (isFinishing || gaveUp) return@runOnUiThread
                    val link = LiveLinks.chooseLink(null, fresh)
                    if (link == null) {
                        refetchMetaAndRetry()
                    } else {
                        // vc18: the swapped-in link's age is what
                        // the proactive rule reads from here.
                        currentResolved = LiveLinks.ResolvedLink(
                            link,
                            metaInfo ?: LiveLinks.MetaInfo(null, iframe, null),
                            Instant.now(),
                            freshResolved = true,
                        )
                        startPlayback(link)
                    }
                }
            }
            return
        }
        refetchMetaAndRetry()
    }

    /**
     * vc18: proactive Angelcam refresh. When the playing link's
     * resolution age passes
     * [LiveLinks.PROACTIVE_REFRESH_AGE_MINUTES] its token is ~20
     * minutes from dying; resolve a fresh playlist in the
     * background and swap it in at the live edge before that
     * happens, so a long viewing never reaches the expiry at all.
     * A failed resolve keeps the old link playing and defers the
     * next attempt by [PROACTIVE_RETRY_DELAY_MS], so a dead iframe
     * page cannot spin the watchdog. Driven by the HLS watchdog;
     * the pure rule (LiveLinks.shouldProactivelyRefresh) has
     * already confined this to expiring Angelcam HLS links.
     */
    private fun maybeProactiveRefresh() {
        val resolved = currentResolved ?: return
        if (proactiveRefreshInFlight) return
        if (System.currentTimeMillis() < proactiveRetryAfterMs) return
        if (!LiveLinks.shouldProactivelyRefresh(resolved, Instant.now())) return
        val iframe = resolved.info.iframeUrl ?: return
        proactiveRefreshInFlight = true
        executor.execute {
            val fresh = LiveLinkLoader.resolveFreshPlaylist(iframe)
            runOnUiThread {
                proactiveRefreshInFlight = false
                if (isFinishing || gaveUp) return@runOnUiThread
                // The feed moved on while resolving (a stall
                // recovery, an error-ladder restart, a new load) —
                // that path owns the link now.
                if (currentResolved !== resolved) return@runOnUiThread
                if (fresh == null) {
                    proactiveRetryAfterMs =
                        System.currentTimeMillis() + PROACTIVE_RETRY_DELAY_MS
                    return@runOnUiThread
                }
                val link = LiveLinks.LiveLink(LiveLinks.Kind.HLS, fresh)
                val swapped = LiveLinks.ResolvedLink(
                    link, resolved.info, Instant.now(), freshResolved = true,
                )
                currentResolved = swapped
                currentLink = link
                metaUrl?.let {
                    LiveLinkLoader.resolvedCache.put(it, swapped, Instant.now())
                }
                hlsBufferingSinceMs = 0L
                // Force-set the item: the media id is unchanged, so
                // applyHls's same-id shortcut would keep the dying
                // URL. No releasePlayback first — playback continues
                // onto the fresh link at the live edge.
                val c = controller ?: return@runOnUiThread
                c.setMediaItem(
                    PlayerFactory.liveHlsItem(link.url, CastMedia.videoMediaId(streamId))
                )
                c.prepare()
                c.playWhenReady = true
            }
        }
    }

    /**
     * Recovery ladder after a playback error: (1) a fresh Angelcam
     * resolve when an iframe URL is known and one hasn't been tried;
     * (2) one re-read of the meta JSON; (3) the in-app error panel.
     */
    private fun onPlaybackFailed() {
        if (gaveUp || isFinishing) return
        // vc17: the recovery ladder is a reconnect — the indicator
        // is up until a retried feed renders or the ladder gives up
        // to the error panel (which replaces it).
        onLoadingEvent(PlayerLoading.Event.LOAD_REQUESTED)
        releasePlayback()
        // vc13: whatever link just failed must not be handed to the
        // next open as a trusted cached link — drop it; the ladder
        // below (and the next pre-warm) re-resolves from scratch.
        metaUrl?.let { LiveLinkLoader.resolvedCache.remove(it) }
        val iframe = metaInfo?.iframeUrl
        if (iframe != null && !freshResolveTried) {
            freshResolveTried = true
            executor.execute {
                val fresh = LiveLinkLoader.resolveFreshPlaylist(iframe)
                runOnUiThread {
                    if (isFinishing || gaveUp) return@runOnUiThread
                    val link = LiveLinks.chooseLink(null, fresh)
                    if (link == null) {
                        refetchMetaAndRetry()
                    } else {
                        // vc18: keep the tracked resolved link in
                        // step with what is actually playing.
                        currentResolved = LiveLinks.ResolvedLink(
                            link,
                            metaInfo ?: LiveLinks.MetaInfo(null, iframe, null),
                            Instant.now(),
                            freshResolved = true,
                        )
                        startPlayback(link)
                    }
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
        executor.execute {
            // Error recovery must re-read the meta, never the cache.
            val loaded = LiveLinkLoader.fetchMeta(meta, allowCache = false)
            runOnUiThread {
                if (isFinishing || gaveUp) return@runOnUiThread
                if (loaded != null) metaInfo = loaded.info
                val link = loaded?.info?.link
                if (link == null) {
                    showErrorPanel()
                } else {
                    // vc18: the refetched link is what plays now —
                    // track it (with its own resolution stamp) for
                    // the proactive-refresh rule.
                    if (loaded != null) {
                        currentResolved = LiveLinks.resolveFinalLink(
                            loaded.info, null, Instant.now(),
                        )
                    }
                    startPlayback(link)
                }
            }
        }
    }

    // ------------------------------------------------------------- error panel

    private fun showErrorPanel(message: String? = null) {
        if (gaveUp) return
        gaveUp = true
        // vc17: the panel replaces the loading indicator, and the
        // ERROR stage is sticky — no late feed callback revives it.
        onLoadingEvent(PlayerLoading.Event.ERROR_SHOWN)
        releasePlayback()
        showStatus(null)
        if (message != null) errorTitle.text = message
        errorPanel.visibility = View.VISIBLE
    }

    private fun retryFromError() {
        errorPanel.visibility = View.GONE
        errorTitle.text = getString(R.string.player_error_title)
        posterView.visibility = View.VISIBLE
        gaveUp = false
        freshResolveTried = false
        metaRefetchTried = false
        currentLink = null
        // A retry re-reads the meta fresh: for a YouTube cam that just
        // came back, the cached liveness flag would otherwise keep
        // reporting it offline for minutes.
        loadLinkAndPlay(allowCache = false)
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
        stopPhotoRefresh()
        photoUrlBase = null
        // vc18: nothing is playing — the HLS watchdog stands down.
        stopHlsWatchdog()
        controller?.stop()
        controller?.clearMediaItems()
        stopMjpeg()
        stopYoutube()
    }

    private fun showStatus(text: String?) {
        if (text == null) {
            statusText.visibility = View.GONE
        } else {
            statusText.text = text
            statusText.visibility = View.VISIBLE
        }
    }

    // ------------------------------------------------------- loading (vc17)

    /**
     * vc17: report a feed event to the [PlayerLoading] stage
     * machine and re-apply the overlay. Every feed type reports
     * here — HLS state callbacks, MJPEG frames and the stall
     * watchdog, the YouTube bridge, the error panel, cast flips —
     * and PlayerLoading alone decides whether the spinner shows,
     * so the rules (error panel and casting are sticky, a stall
     * only counts after playing) live in one tested place.
     */
    private fun onLoadingEvent(event: PlayerLoading.Event) {
        loadingStage = PlayerLoading.next(loadingStage, event)
        refreshLoadingOverlay()
    }

    private fun refreshLoadingOverlay() {
        if (!::loadingOverlay.isInitialized) return
        val label = PlayerLoading.label(loadingStage)
        if (label != null) loadingLabel.text = label
        loadingOverlay.visibility =
            if (PlayerLoading.isVisible(loadingStage)) View.VISIBLE else View.GONE
    }
}
