package ca.seansarrasin.ferniecam

import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import java.time.Instant
import java.util.concurrent.Executors

/**
 * Camera picker — what opens when the widget is tapped.
 * Tap a row: that camera becomes the widget + wallpaper camera.
 * The badge (or the hero picture) opens the in-app live player for
 * server streams — they publish a playable URL in their meta JSON;
 * user-added streams have no meta JSON and open their page instead.
 * ✕ removes a user-added camera; ☆/★ toggles a favourite.
 *
 * Since vc4 the preview at the top also streams the active server
 * stream live (same link loading as the fullscreen player, including
 * the fresh Angelcam resolve); the snapshot still shows while the
 * stream connects and whenever live playback is unavailable. Local
 * streams keep the snapshot-only preview.
 *
 * vc7 (Sean's ruling, Dec 7, 2026): the still-photo cameras
 * (kind "image") stay in the app but are labelled honestly
 * everywhere: "📷 STILL PHOTO" badge, "still photo, updates
 * periodically" wording, and tapping one opens its source page
 * instead of the live player. True streams keep the LIVE badge.
 *
 * vc12: three of the four Fernie Alpine stills (Griz, Lizard Bowl,
 * White Pass) plus the new St. Eugene Resort cam are YouTube live
 * streams — they keep the LIVE badge and open the player, which
 * embeds the YouTube player (see YoutubeLive). Their hero preview
 * stays the snapshot: for these cams the server grabs YouTube's own
 * live thumbnail, so the preview picture is current even though the
 * moving video starts on tap. Cedar Bowl and Turtle Mountain ×2
 * remain still photos.
 *
 * vc13: the phase-3 pre-warm resolves the FINAL playable link for
 * every live stream (Angelcam fresh-playlist resolve included) into
 * the resolved-link cache, so the first tap on any camera starts
 * live immediately — no meta or iframe fetch at tap time — and the
 * hero preview reuses the same cached links.
 *
 * vc14 (Sean, Dec 21, 2026: the Fernie Fox Hotel camera "is still
 * not going to the live version when I press the tab"): pressing a
 * live camera's row now opens its live player immediately (and
 * makes it the widget/wallpaper camera) — vc13 sped up the player
 * but the row press itself only selected the camera, so the press
 * never went live. Still-photo and user-added rows stay
 * select-only (see Streams.rowTapAction). The hero preview also
 * stops restarting on every reload phase for the same camera, and
 * a preview error now evicts the failed cached link and retries
 * once with a fresh resolve instead of silently restoring the
 * snapshot and replaying the same bad link on every press.
 *
 * vc19 (Sean, Jan 1, 2027: "have the thumbnails be a livestream
 * of the webcam and when you click on it, it just gets bigger"):
 * the rows of the directly playable cameras — Fernie Fox (HLS via
 * Angelcam), Fernie Golf Club (MJPEG), Powderkeg, Lethbridge Water
 * Tower, Whoop-Up Drive (HLS) — play muted live thumbnails under
 * the ThumbPreviews policy (at most 3 at once, visible rows only,
 * active camera excluded, HLS capped at 320×180, no retries: a
 * failed or stalled thumbnail falls back to its snapshot until the
 * next reload). YouTube and still-photo rows keep their snapshots
 * (the YouTube snapshots are the streams' current live frames).
 * And pressing a playable camera's row now enlarges it into the
 * hero viewer — reusing the very link its thumbnail was playing —
 * instead of vc14's jump straight to fullscreen; fullscreen stays
 * one tap away on the hero (picture, ⛶ button, LIVE badge).
 * YouTube rows keep the vc14 behaviour (the player is their only
 * bigger view). See docs/live-thumbnails-spec.md.
 *
 * vc18 (Fernie Fox freeze): the HLS hero preview gets the same
 * stall treatment as the fullscreen player. Its recovery used to
 * trigger only on a hard player error, so a preview whose link
 * stalled — no first frame, or buffering after playing, classically
 * an Angelcam token dying mid-connect — froze behind the snapshot
 * forever. A 2 s watchdog now checks PlayerLoading's HLS stall
 * rule (25 s) and routes a stalled preview through the existing
 * vc14 failure path (evict + one fresh-resolve retry, then the
 * snapshot). The MJPEG preview is untouched: its streamer's
 * read-timeout error already feeds the same path.
 *
 * vc8: the picker no longer waits on the network to show anything —
 * the saved list renders first, the fresh index and thumbnails follow,
 * and a failed refresh shows an error bar with Retry instead of the
 * silent empty screen vc7 could produce on a stalled connection.
 *
 * vc9 ("Peak Cams", Sean-approved Stitch redesign): light theme,
 * cameras grouped by area (Fernie / Crowsnest Pass / Lethbridge /
 * Your cameras), bottom navigation with Cams / Favourites / Settings
 * tabs, a real favourites set persisted in prefs, and a Settings tab
 * (selected camera, version, source-page + wallpaper + add actions).
 * Powderkeg fast-start: every live server stream's meta is pre-warmed
 * into LiveLinkLoader's cache on app open, the hero/fullscreen
 * players use the tuned PlaybackTuning buffers, and the snapshot
 * stays up as a poster until the first frame renders.
 *
 * Back navigation (Sean's standing rule, Dec 6, 2026): this screen is
 * the app's root — back on a non-Cams tab returns to the Cams tab;
 * back on Cams asks "Leave Peak Cams?" before exiting. Back from the
 * player or the add-camera screen returns here as usual.
 */
class MainActivity : ComponentActivity() {

    private companion object {
        /** vc18: how often the HLS preview stall watchdog re-checks. */
        const val PREVIEW_STALL_CHECK_MS = 2_000L

        /** vc19: how often the live-thumbnail stall watchdog re-checks. */
        const val THUMB_STALL_CHECK_MS = 2_000L
    }

    private enum class Tab { CAMS, FAVOURITES, SETTINGS }

    private val executor = Executors.newCachedThreadPool()
    private lateinit var previewContainer: View
    private lateinit var preview: ImageView
    private lateinit var previewPlayer: PlayerView
    private lateinit var previewMjpeg: ImageView
    private lateinit var previewLabel: TextView
    private lateinit var heroBadge: TextView
    private lateinit var heroName: TextView
    private lateinit var headerCount: TextView
    private lateinit var camsContainer: LinearLayout
    private lateinit var favouritesContainer: LinearLayout
    private lateinit var favouritesEmpty: TextView
    private lateinit var panelCams: View
    private lateinit var panelFavourites: View
    private lateinit var panelSettings: View
    private lateinit var navCams: TextView
    private lateinit var navFavourites: TextView
    private lateinit var navSettings: TextView
    private lateinit var settingsSelected: TextView
    private lateinit var settingsVersion: TextView
    private lateinit var errorBar: View
    private lateinit var errorText: TextView
    private var streams: List<CamStream> = emptyList()
    private var favouriteIds: Set<String> = emptySet()
    private var activeId: String? = null
    private var currentTab: Tab = Tab.CAMS
    private val thumbs = mutableMapOf<String, Bitmap>()

    /** Latest snapshot of the active stream (drives the preview caption). */
    private var activeSnap: SnapshotFetcher.Snapshot? = null

    /** Bumped on every reload; stale async work checks it. */
    private var reloadGeneration = 0

    private var previewExo: ExoPlayer? = null
    private var previewStreamer: MjpegStreamer? = null

    /** vc14: camera the hero preview is running/connecting for, if any. */
    private var previewStreamId: String? = null

    /** vc14: automatic preview recovery attempts for the current preview. */
    private var previewRetries = 0

    /** Bumped on every preview stop/start; stale async work checks it. */
    private var previewGeneration = 0

    /**
     * vc18: watchdog plumbing for the HLS hero preview. MainActivity
     * had no Handler before vc18; this one serves the preview stall
     * watchdog only.
     */
    private val previewHandler = Handler(Looper.getMainLooper())

    /**
     * vc18: wall-clock start of the HLS preview's current
     * no-frame / buffering stretch; 0 = frames are flowing.
     * PlayerLoading.isHlsStalled owns the threshold decision.
     */
    private var previewStallSinceMs = 0L

    /** vc18: true once the current HLS preview has rendered a frame. */
    private var previewFrameSeen = false

    /** vc18: the stream the preview stall watchdog is watching, if any. */
    private var previewStallStream: CamStream? = null

    /**
     * vc18: HLS preview stall watchdog. The preview's recovery used
     * to trigger only on a hard player error; a link that stalls
     * (no first frame, or buffering after playing) sat frozen
     * behind the snapshot indefinitely — for Angelcam, classically,
     * because the token died. Past PlayerLoading's HLS stall
     * threshold the preview takes the existing vc14 failure path:
     * evict the cached link, retry once with a fresh resolve, then
     * fall back to the snapshot.
     */
    private val previewStallRunnable = object : Runnable {
        override fun run() {
            val stream = previewStallStream
            if (stream == null || previewExo == null || isFinishing) return
            if (PlayerLoading.isHlsStalled(
                    previewStallSinceMs,
                    System.currentTimeMillis(),
                )
            ) {
                onPreviewFailed(stream, previewGeneration)
                return
            }
            previewHandler.postDelayed(this, PREVIEW_STALL_CHECK_MS)
        }
    }

    // ------------------------------------------------------- vc19 thumbs

    /** vc19: the two tab panels' scroll views (visibility passes). */
    private lateinit var camsScroll: ScrollView
    private lateinit var favouritesScroll: ScrollView

    /** vc19: the failure half of the thumbnail policy (ThumbPreviews). */
    private val thumbPool = ThumbPreviews.Pool()

    /** vc19: running HLS thumbnail players, keyed by stream id. */
    private val thumbPlayers = mutableMapOf<String, ExoPlayer>()

    /** vc19: running MJPEG thumbnail streamers, keyed by stream id. */
    private val thumbStreamers = mutableMapOf<String, MjpegStreamer>()

    /**
     * vc19: HLS thumbnail stall clocks, keyed by stream id —
     * wall-clock start of the current no-frame / buffering stretch;
     * absent = frames are flowing. PlayerLoading.isHlsStalled owns
     * the threshold (the same 25 s rule as the hero and fullscreen).
     */
    private val thumbStallSinceMs = mutableMapOf<String, Long>()

    /**
     * vc19: HLS thumbnails that have rendered a frame. A player
     * re-attached to a re-inflated row does not fire
     * onRenderedFirstFrame again, so the refresh pass consults
     * this set to keep the new row's snapshot poster hidden.
     */
    private val thumbFrameSeen = mutableSetOf<String>()

    /** vc19: a live row's thumbnail views, keyed by stream id. */
    private class ThumbRow(
        val root: View,
        val thumb: ImageView,
        val playerView: PlayerView,
        val mjpegView: ImageView,
    )

    private val thumbRowViews = mutableMapOf<String, ThumbRow>()

    /** vc19: one watchdog serves every HLS thumbnail (previewHandler). */
    private val thumbStallRunnable = object : Runnable {
        override fun run() {
            if (isFinishing) return
            val now = System.currentTimeMillis()
            val stalled = thumbStallSinceMs.entries
                .filter { PlayerLoading.isHlsStalled(it.value, now) }
                .map { it.key }
            for (id in stalled) onThumbFailed(id)
            if (thumbPlayers.isNotEmpty()) {
                previewHandler.postDelayed(this, THUMB_STALL_CHECK_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        previewContainer = findViewById(R.id.preview_container)
        preview = findViewById(R.id.preview)
        previewPlayer = findViewById(R.id.preview_player)
        previewMjpeg = findViewById(R.id.preview_mjpeg)
        previewLabel = findViewById(R.id.preview_label)
        heroBadge = findViewById(R.id.hero_badge)
        heroName = findViewById(R.id.hero_name)
        headerCount = findViewById(R.id.header_count)
        camsContainer = findViewById(R.id.cams_container)
        favouritesContainer = findViewById(R.id.favourites_container)
        favouritesEmpty = findViewById(R.id.favourites_empty)
        panelCams = findViewById(R.id.panel_cams)
        panelFavourites = findViewById(R.id.panel_favourites)
        panelSettings = findViewById(R.id.panel_settings)
        navCams = findViewById(R.id.nav_cams)
        navFavourites = findViewById(R.id.nav_favourites)
        navSettings = findViewById(R.id.nav_settings)
        settingsSelected = findViewById(R.id.settings_selected)
        settingsVersion = findViewById(R.id.settings_version)
        errorBar = findViewById(R.id.error_bar)
        errorText = findViewById(R.id.error_text)
        camsScroll = findViewById(R.id.panel_cams)
        favouritesScroll = findViewById(R.id.panel_favourites)
        // vc19: scrolling changes which rows are on screen, which is
        // what the live-thumbnail selection follows.
        camsScroll.viewTreeObserver.addOnScrollChangedListener { refreshThumbPreviews() }
        favouritesScroll.viewTreeObserver.addOnScrollChangedListener { refreshThumbPreviews() }
        findViewById<Button>(R.id.retry_button).setOnClickListener { reload() }
        findViewById<Button>(R.id.add_button).setOnClickListener {
            startActivity(Intent(this, AddStreamActivity::class.java))
        }
        findViewById<View>(R.id.hero_refresh).setOnClickListener {
            activeStream()?.let { startPreviewPlayback(it, bypassCache = true) }
        }
        findViewById<View>(R.id.hero_fullscreen).setOnClickListener {
            activeStream()?.let { playOrOpen(it) }
        }
        findViewById<Button>(R.id.settings_open_page).setOnClickListener {
            activeStream()?.let { openLive(it) }
        }
        findViewById<Button>(R.id.settings_wallpaper).setOnClickListener {
            openWallpaperPicker()
        }
        findViewById<Button>(R.id.settings_add).setOnClickListener {
            startActivity(Intent(this, AddStreamActivity::class.java))
        }
        navCams.setOnClickListener { showTab(Tab.CAMS); refreshThumbPreviews() }
        navFavourites.setOnClickListener { showTab(Tab.FAVOURITES); refreshThumbPreviews() }
        navSettings.setOnClickListener { showTab(Tab.SETTINGS); refreshThumbPreviews() }
        previewContainer.setOnClickListener {
            activeStream()?.let { playOrOpen(it) }
        }
        settingsVersion.text = appVersionText()
        showTab(Tab.CAMS)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTab != Tab.CAMS) {
                    showTab(Tab.CAMS)
                    return
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Leave Peak Cams?")
                    .setNegativeButton("Stay", null)
                    .setPositiveButton("Leave") { _, _ -> finish() }
                    .show()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onPause() {
        stopAllThumbPreviews()
        stopPreviewPlayback()
        super.onPause()
    }

    private fun appVersionText(): String {
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        return "Peak Cams version $version"
    }

    // -------------------------------------------------------------- tabs

    private fun showTab(tab: Tab) {
        currentTab = tab
        panelCams.visibility = if (tab == Tab.CAMS) View.VISIBLE else View.GONE
        panelFavourites.visibility = if (tab == Tab.FAVOURITES) View.VISIBLE else View.GONE
        panelSettings.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        styleNav(navCams, tab == Tab.CAMS)
        styleNav(navFavourites, tab == Tab.FAVOURITES)
        styleNav(navSettings, tab == Tab.SETTINGS)
    }

    private fun styleNav(nav: TextView, selected: Boolean) {
        if (selected) {
            nav.setBackgroundResource(R.drawable.nav_selected)
            nav.setTextColor(getColor(R.color.pc_pine))
            nav.setTypeface(null, Typeface.BOLD)
        } else {
            nav.background = null
            nav.setTextColor(getColor(R.color.pc_slate))
            nav.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun activeStream(): CamStream? =
        Streams.resolveActive(streams, activeId)

    /**
     * vc8: two-phase load. The vc7 picker rendered NOTHING until the
     * index plus a snapshot for every one of the 11 streams had been
     * downloaded — on a slow or stalled connection that left a
     * completely empty screen (no list, no caption, no error) for
     * minutes, which is exactly what Sean hit minutes after installing
     * vc7. Now the saved list renders first, the fresh index replaces
     * it when it lands, thumbnails stream in row by row, and a failed
     * refresh shows a plain error with a Retry button.
     *
     * vc9 adds phase 3: pre-warm the live-link cache for every live
     * server stream so later taps don't pay a cold meta fetch.
     */
    private fun reload() {
        // vc19: a full reload clears the thumbnail failure set —
        // failed rows get one fresh chance per reload, never a
        // retry loop inside the list.
        thumbPool.clearFailures()
        val generation = ++reloadGeneration
        val nowMillis = System.currentTimeMillis()
        executor.execute {
            // Phase 1: whatever is already on the phone, no network.
            val initial = StreamPrefs.loadCachedOrDefaults(this)
            runOnUiThread {
                if (generation != reloadGeneration || isFinishing) return@runOnUiThread
                renderList(initial)
            }
            // Phase 2: fresh index (falls back to cache/defaults inside).
            val result = StreamPrefs.loadServerList(this, nowMillis)
            val loaded = Streams.merge(result.streams, StreamPrefs.localStreams(this))
            runOnUiThread {
                if (generation != reloadGeneration || isFinishing) return@runOnUiThread
                renderList(loaded)
                if (result.freshFailed) {
                    errorText.text =
                        "Couldn't refresh the camera list — check your connection."
                    errorBar.visibility = View.VISIBLE
                } else {
                    errorBar.visibility = View.GONE
                }
            }
            // Phase 3 (vc9): pre-warm resolved live links in the
            // background; failures just leave the cache cold.
            prewarmLiveLinks(loaded)
            // Thumbnails last, one row at a time; they never gate the list.
            loadThumbs(loaded, nowMillis, generation)
        }
    }

    /**
     * Resolve every live server stream's meta JSON into the shared
     * cache. This is the Powderkeg fix's front half: when Sean taps
     * the Nest camera, its playlist URL is already resolved and the
     * player goes straight to the (slow) segment chain instead of
     * spending a meta round-trip first. No players are created here.
     *
     * vc13: the pre-warm now resolves the FINAL playable link, not
     * just the meta — for the Angelcam camera that includes fetching
     * the iframe page and extracting a fresh playlist whenever the
     * published one is stale (the extra serial round-trip that used
     * to land on Sean's first tap). The resolved links land in
     * LiveLinkLoader's resolved cache, and PlayerActivity plays a
     * still-trusted one immediately, with no network work at tap
     * time at all.
     */
    private fun prewarmLiveLinks(list: List<CamStream>) {
        for (stream in list) {
            val metaUrl = stream.metaUrl ?: continue
            if (stream.isStillPhoto) continue
            LiveLinkLoader.resolveLink(metaUrl)
        }
    }

    /** Put a stream list on screen: rows, hero, settings, live preview. */
    private fun renderList(list: List<CamStream>) {
        streams = list
        favouriteIds = StreamPrefs.favouriteIds(this)
        val active = Streams.resolveActive(list, StreamPrefs.activeId(this))
        activeId = active?.id
        if (active != null && StreamPrefs.activeId(this) != active.id) {
            StreamPrefs.setActiveId(this, active.id)
        }
        if (active?.id != activeSnapStreamId) {
            activeSnap = null
            activeSnapStreamId = active?.id
        }
        headerCount.text = "${list.size} cams"
        renderRows()
        settingsSelected.text = active?.name ?: "No camera selected"
        thumbs[active?.id]?.let { preview.setImageBitmap(it) }
        updatePreviewLabel(active)
        FernieCamWidgetProvider.requestUpdate(this)
        if (active != null) startPreviewPlayback(active) else stopPreviewPlayback()
    }

    /** Rebuild the Cams and Favourites row lists from current state. */
    private fun renderRows() {
        camsContainer.removeAllViews()
        for (group in CamAreas.group(streams)) {
            camsContainer.addView(groupHeader(group))
            for (stream in group.streams) camsContainer.addView(buildRow(stream))
        }
        val favourites = Favourites.filter(streams, favouriteIds)
        favouritesEmpty.visibility = if (favourites.isEmpty()) View.VISIBLE else View.GONE
        favouritesContainer.removeAllViews()
        for (group in CamAreas.group(favourites)) {
            favouritesContainer.addView(groupHeader(group))
            for (stream in group.streams) favouritesContainer.addView(buildRow(stream))
        }
        // vc19: the rebuild discarded every row view — release the
        // thumbnails whose rows no longer exist (a stream removed
        // from the list) and re-run the selection against the new
        // rows. Players for surviving rows are re-attached to their
        // new views by refreshThumbPreviews, not restarted.
        val liveIds = thumbPlayers.keys + thumbStreamers.keys
        for (id in liveIds) {
            if (id !in thumbRowViews) stopThumbPreview(id)
        }
        refreshThumbPreviews()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun groupHeader(group: CamAreas.Group): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(16), dp(14), dp(4))
        }
        val title = TextView(this).apply {
            text = group.title
            setTextColor(getColor(R.color.pc_pine))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }
        val count = TextView(this).apply {
            text = "  ${group.streams.size}"
            setTextColor(getColor(R.color.pc_slate))
            textSize = 13f
        }
        header.addView(title)
        header.addView(count)
        return header
    }

    private fun buildRow(stream: CamStream): View {
        val view = layoutInflater.inflate(R.layout.item_stream, camsContainer, false)
        val thumb = view.findViewById<ImageView>(R.id.row_thumb)
        // vc19: register the row's thumbnail views for the live-
        // thumbnail pool. A camera listed in both tabs shares one
        // registration (the Cams row wins — it is built first); the
        // detach listener drops the registration only when the
        // registered view itself leaves the window, so a re-render
        // never unregisters the replacement row.
        if (ThumbPreviews.isEligible(stream)) {
            val row = ThumbRow(
                root = view,
                thumb = thumb,
                playerView = view.findViewById(R.id.row_thumb_player),
                mjpegView = view.findViewById(R.id.row_thumb_mjpeg),
            )
            if (stream.id !in thumbRowViews) thumbRowViews[stream.id] = row
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = refreshThumbPreviews()
                override fun onViewDetachedFromWindow(v: View) {
                    if (thumbRowViews[stream.id]?.root === v) {
                        thumbRowViews.remove(stream.id)
                    }
                    refreshThumbPreviews()
                }
            })
        }
        val name = view.findViewById<TextView>(R.id.row_name)
        val sub = view.findViewById<TextView>(R.id.row_sub)
        val live = view.findViewById<TextView>(R.id.row_live)
        val check = view.findViewById<TextView>(R.id.row_check)
        val fav = view.findViewById<TextView>(R.id.row_fav)
        val remove = view.findViewById<TextView>(R.id.row_remove)

        thumbs[stream.id]?.let { thumb.setImageBitmap(it) }
        name.text = stream.name
        sub.text = when {
            stream.id == activeId -> "Showing on widget & wallpaper"
            stream.removable -> "Added by you"
            stream.isStillPhoto -> "Still photo — updates periodically"
            else -> "Live stream"
        }
        if (stream.isStillPhoto) {
            live.text = "📷 STILL PHOTO"
            live.setBackgroundResource(R.drawable.badge_still)
            live.setTextColor(getColor(R.color.pc_slate_dark))
        } else {
            live.text = "● LIVE"
            live.setBackgroundResource(R.drawable.badge_live)
            live.setTextColor(getColor(R.color.pc_live_red))
        }
        view.setBackgroundColor(
            if (stream.id == activeId) getColor(R.color.pc_pine_tint) else 0xFFFFFFFF.toInt()
        )
        check.visibility = if (stream.id == activeId) View.VISIBLE else View.INVISIBLE
        val isFav = stream.id in favouriteIds
        fav.text = if (isFav) "★" else "☆"
        fav.setTextColor(
            if (isFav) getColor(R.color.pc_star) else getColor(R.color.pc_slate)
        )
        live.setOnClickListener { playOrOpen(stream) }
        fav.setOnClickListener { toggleFavourite(stream) }
        remove.visibility = if (stream.removable) View.VISIBLE else View.GONE
        remove.setOnClickListener { removeStream(stream) }
        view.setOnClickListener { onRowTap(stream) }
        return view
    }

    private var activeSnapStreamId: String? = null

    private fun updatePreviewLabel(active: CamStream?) {
        heroName.text = active?.name ?: ""
        when {
            active == null -> heroBadge.visibility = View.GONE
            active.isStillPhoto -> {
                heroBadge.visibility = View.VISIBLE
                heroBadge.text = "📷 STILL PHOTO"
                heroBadge.setBackgroundResource(R.drawable.badge_still)
                heroBadge.setTextColor(getColor(R.color.pc_slate_dark))
            }
            else -> {
                heroBadge.visibility = View.VISIBLE
                heroBadge.text = "● LIVE"
                heroBadge.setBackgroundResource(R.drawable.badge_live)
                heroBadge.setTextColor(getColor(R.color.pc_live_red))
            }
        }
        val snap = activeSnap // local copy: the property is mutable, no smart cast
        previewLabel.text = when {
            active == null -> "No cameras yet — add one below."
            active.isStillPhoto && snap?.capturedAt != null -> {
                val at = snap.capturedAt!!
                "${active.name}\n${SnapshotFetcher.timeText(at)} · " +
                    SnapshotFetcher.ageText(at, Instant.now()) +
                    " — still photo, updates periodically (no live video)"
            }
            active.isStillPhoto ->
                "${active.name} — still photo, updates periodically (no live video)"
            snap?.capturedAt != null -> {
                val at = snap.capturedAt!!
                "${active.name}\nUpdated ${SnapshotFetcher.ageText(at, Instant.now())} · " +
                    SnapshotFetcher.timeText(at) + " — tap picture for live stream"
            }
            else -> "${active.name} — tap picture for live stream"
        }
    }

    /** Fetch each stream's frame in the background; rows fill in as they land. */
    private fun loadThumbs(list: List<CamStream>, nowMillis: Long, generation: Int) {
        for (stream in list) {
            val snap = SnapshotFetcher.fetch(stream, nowMillis)
                ?: SnapshotFetcher.loadCache(filesDir, stream.id)
                ?: continue
            SnapshotFetcher.saveCache(filesDir, stream.id, snap)
            val bmp = FernieCamWidgetProvider.decodeDownscaled(snap.imageBytes)
                ?: continue
            runOnUiThread {
                if (generation != reloadGeneration || isFinishing) return@runOnUiThread
                thumbs[stream.id] = bmp
                if (stream.id == activeId) {
                    activeSnap = snap
                    preview.setImageBitmap(bmp)
                    updatePreviewLabel(activeStream())
                }
                renderRows()
            }
        }
    }

    // ---------------------------------------------------------- live preview

    /**
     * Stream the active server stream live in the preview area. The
     * snapshot stays on top while connecting and comes back on any
     * failure — the preview is best-effort and never blocks the picker.
     * With [bypassCache] the meta is re-read fresh (hero refresh button).
     */
    private fun startPreviewPlayback(
        stream: CamStream,
        bypassCache: Boolean = false,
        isRetry: Boolean = false,
    ) {
        // vc14: a preview already running/connecting for this camera
        // is left alone — reload phases render the list repeatedly
        // and restarting killed the slow-connecting Fox preview
        // before its first frame, restoring the snapshot.
        if (!LiveLinks.previewRestartNeeded(previewStreamId, stream.id, bypassCache)) {
            return
        }
        if (!isRetry && (bypassCache || stream.id != previewStreamId)) previewRetries = 0
        stopPreviewPlayback()
        if (stream.isStillPhoto) return // stills have no live video to preview
        val metaUrl = stream.metaUrl ?: return // local streams: snapshot only
        previewStreamId = stream.id
        val generation = previewGeneration
        executor.execute {
            // vc13: prefer the pre-warmed resolved link (no network);
            // resolve fully only when the cache has nothing trusted,
            // or unconditionally when the hero refresh button asked
            // for a bypass.
            val resolvedLink = if (bypassCache) {
                LiveLinkLoader.resolveLink(metaUrl, allowCache = false)
            } else {
                LiveLinkLoader.cachedResolvedLink(metaUrl)
                    ?: LiveLinkLoader.resolveLink(metaUrl)
            }
            val resolved = resolvedLink?.link
            runOnUiThread {
                if (isFinishing || generation != previewGeneration) return@runOnUiThread
                if (stream.id != activeId || resolved == null) {
                    if (resolved == null) onPreviewFailed(stream, generation)
                    return@runOnUiThread
                }
                when (resolved.kind) {
                    LiveLinks.Kind.HLS -> startPreviewHls(stream, resolved.url, generation)
                    LiveLinks.Kind.MJPEG -> startPreviewMjpeg(stream, resolved.url, generation)
                    LiveLinks.Kind.YOUTUBE -> {
                        // vc12: no inline WebView embed in the picker —
                        // the hero keeps showing the snapshot, which for
                        // a YouTube cam IS the stream's current live
                        // thumbnail (grabbed server-side). The full live
                        // video plays in PlayerActivity on tap.
                        previewStreamId = null
                    }
                }
            }
        }
    }

    /**
     * vc14: hero-preview recovery. A failed preview evicts the link
     * that just failed (it must not stay trusted in the resolved
     * cache and poison every later press) and retries once with a
     * fresh, uncached resolve — the same evict-and-revalidate the
     * fullscreen player's ladder always did. After that the snapshot
     * returns, as before vc14.
     */
    private fun onPreviewFailed(stream: CamStream, generation: Int) {
        if (generation != previewGeneration || isFinishing) return
        if (stream.id != activeId) return
        stream.metaUrl?.let { LiveLinkLoader.resolvedCache.remove(it) }
        if (LiveLinks.previewRetryAllowed(previewRetries)) {
            previewRetries++
            startPreviewPlayback(stream, bypassCache = true, isRetry = true)
        } else {
            stopPreviewPlayback()
        }
    }

    private fun startPreviewHls(stream: CamStream, url: String, generation: Int) {
        val exo = PlayerFactory.tunedPlayer(this)
        previewExo = exo
        previewPlayer.player = exo
        previewPlayer.visibility = View.VISIBLE
        exo.volume = 0f // preview is muted; the fullscreen player is not
        // vc18: arm the stall watchdog. Its clock starts now —
        // connecting with no first frame yet counts as buffering, so
        // a preview whose link dies mid-connect is caught too.
        previewStallStream = stream
        previewFrameSeen = false
        previewStallSinceMs = System.currentTimeMillis()
        previewHandler.removeCallbacks(previewStallRunnable)
        previewHandler.postDelayed(previewStallRunnable, PREVIEW_STALL_CHECK_MS)
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (generation == previewGeneration) preview.visibility = View.GONE
                // vc18: frames are flowing — the stall clock clears.
                previewFrameSeen = true
                previewStallSinceMs = 0L
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // vc18: a post-frame buffering stretch restarts the
                // stall clock; recovering to READY clears it. Before
                // the first frame the connect clock from
                // startPreviewHls keeps running untouched.
                if (!previewFrameSeen) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (previewStallSinceMs == 0L) {
                            previewStallSinceMs = System.currentTimeMillis()
                        }
                    }
                    Player.STATE_READY -> previewStallSinceMs = 0L
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onPreviewFailed(stream, generation)
            }
        })
        // vc13: same live-edge item as the fullscreen player.
        exo.setMediaItem(PlayerFactory.liveHlsItem(url, url))
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun startPreviewMjpeg(stream: CamStream, url: String, generation: Int) {
        val streamer = MjpegStreamer(
            url = url,
            onFrame = { bmp ->
                runOnUiThread {
                    if (isFinishing || generation != previewGeneration) return@runOnUiThread
                    previewMjpeg.setImageBitmap(bmp)
                    if (previewMjpeg.visibility != View.VISIBLE) {
                        previewMjpeg.visibility = View.VISIBLE
                        preview.visibility = View.GONE
                    }
                }
            },
            onError = {
                runOnUiThread { onPreviewFailed(stream, generation) }
            },
        )
        previewStreamer = streamer
        streamer.start()
    }

    /** Stop preview playback and put the snapshot back on top. */
    private fun stopPreviewPlayback() {
        previewGeneration++
        previewStreamId = null
        // vc18: the preview stall watchdog stands down with the preview.
        previewHandler.removeCallbacks(previewStallRunnable)
        previewStallStream = null
        previewStallSinceMs = 0L
        previewFrameSeen = false
        previewExo?.release()
        previewExo = null
        previewStreamer?.stop()
        previewStreamer = null
        if (::previewPlayer.isInitialized) {
            previewPlayer.player = null
            previewPlayer.visibility = View.GONE
        }
        if (::previewMjpeg.isInitialized) previewMjpeg.visibility = View.GONE
        if (::preview.isInitialized) preview.visibility = View.VISIBLE
    }

    // ------------------------------------------------- vc19 live thumbnails

    /**
     * vc19: reconcile the running live thumbnails with the
     * ThumbPreviews selection — the first [ThumbPreviews.MAX_CONCURRENT]
     * eligible rows currently on screen, active camera excluded.
     * Rows are rebuilt wholesale by renderRows, so a player whose
     * row was re-inflated is re-attached to the new view here
     * rather than restarted; a player whose row left the selection
     * (scrolled away, tab switched, became the active camera) is
     * released. Called after every render, on scroll, on tab
     * switches and on row attach/detach.
     */
    private fun refreshThumbPreviews() {
        if (!::camsScroll.isInitialized || isFinishing) return
        val eligibleIds = streams
            .filter { ThumbPreviews.isEligible(it) }
            .map { it.id }
            .toSet()
        val visibleIds = HashSet<String>()
        val rect = Rect()
        for ((id, row) in thumbRowViews) {
            if (row.root.getLocalVisibleRect(rect)) visibleIds += id
        }
        val want = thumbPool.playing(
            orderedIds = streams.map { it.id },
            eligibleIds = eligibleIds,
            visibleIds = visibleIds,
            activeId = activeId,
        )
        for (id in (thumbPlayers.keys + thumbStreamers.keys).toList()) {
            if (id !in want) stopThumbPreview(id)
        }
        for (id in want) {
            val row = thumbRowViews[id] ?: continue
            val player = thumbPlayers[id]
            when {
                player != null -> {
                    // Re-attach after a re-render; the snapshot
                    // poster hides only once frames are flowing
                    // (the listener owns that), so a bare re-attach
                    // just makes the view ready.
                    if (row.playerView.player !== player) {
                        row.playerView.player = player
                        row.playerView.visibility = View.VISIBLE
                        if (id in thumbFrameSeen) row.thumb.visibility = View.GONE
                    }
                }
                thumbStreamers.containsKey(id) -> Unit // frames drive its views
                else -> streams.firstOrNull { it.id == id }?.let { startThumbPreview(it) }
            }
        }
        // The stall watchdog runs only while an HLS thumbnail does.
        previewHandler.removeCallbacks(thumbStallRunnable)
        if (thumbPlayers.isNotEmpty()) {
            previewHandler.postDelayed(thumbStallRunnable, THUMB_STALL_CHECK_MS)
        }
    }

    /**
     * vc19: start one row's live thumbnail from the vc13 resolved-
     * link cache (resolving on the executor only when the pre-warm
     * has nothing cached). The snapshot stays as poster until the
     * first frame. A YouTube or missing link leaves the snapshot —
     * eligibility already excludes YouTube, so this is the
     * belt-and-braces path, not an error.
     */
    private fun startThumbPreview(stream: CamStream) {
        val metaUrl = stream.metaUrl ?: return
        val generation = reloadGeneration
        executor.execute {
            val link = (LiveLinkLoader.cachedResolvedLink(metaUrl)
                ?: LiveLinkLoader.resolveLink(metaUrl))?.link
            runOnUiThread {
                if (isFinishing || generation != reloadGeneration) return@runOnUiThread
                val row = thumbRowViews[stream.id] ?: return@runOnUiThread
                if (stream.id == activeId) return@runOnUiThread
                if (stream.id in thumbPool.failedIds()) return@runOnUiThread
                if (thumbPlayers.containsKey(stream.id) ||
                    thumbStreamers.containsKey(stream.id)
                ) {
                    return@runOnUiThread
                }
                val playback = ThumbPreviews.playbackFor(link)
                val url = link?.url
                if (playback == null || url == null) return@runOnUiThread
                when (playback) {
                    ThumbPreviews.Playback.HLS -> startThumbHls(stream, row, url)
                    ThumbPreviews.Playback.MJPEG -> startThumbMjpeg(stream, url)
                }
            }
        }
    }

    private fun startThumbHls(stream: CamStream, row: ThumbRow, url: String) {
        // vc19: the 320×180 cap goes on a track selector built here
        // — PlayerFactory.tunedPlayer takes no selector, and
        // PlayerFactory stays untouched. setForceLowestBitrate plus
        // the size cap make the player pick the cheapest variant
        // the camera publishes; audio is muted and never requests
        // audio focus (handleAudioFocus = false).
        val trackSelector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(
                        ThumbPreviews.MAX_VIDEO_WIDTH,
                        ThumbPreviews.MAX_VIDEO_HEIGHT,
                    )
                    .setForceLowestBitrate(true)
            )
        }
        val exo = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                false,
            )
            .build()
        thumbPlayers[stream.id] = exo
        // Connecting with no frame yet counts as buffering (the
        // hero's vc18 rule): the stall clock starts now.
        thumbStallSinceMs[stream.id] = System.currentTimeMillis()
        row.playerView.player = exo
        row.playerView.visibility = View.VISIBLE
        exo.volume = 0f
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (thumbPlayers[stream.id] !== exo) return
                thumbStallSinceMs.remove(stream.id)
                thumbFrameSeen += stream.id
                // Frames are flowing: the poster steps aside.
                thumbRowViews[stream.id]?.let { it.thumb.visibility = View.GONE }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (thumbPlayers[stream.id] !== exo) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (!thumbStallSinceMs.containsKey(stream.id)) {
                            thumbStallSinceMs[stream.id] = System.currentTimeMillis()
                        }
                    }
                    Player.STATE_READY -> thumbStallSinceMs.remove(stream.id)
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onThumbFailed(stream.id)
            }
        })
        // Same live-edge item as the hero and fullscreen players.
        exo.setMediaItem(PlayerFactory.liveHlsItem(url, url))
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun startThumbMjpeg(stream: CamStream, url: String) {
        var streamer: MjpegStreamer? = null
        streamer = MjpegStreamer(
            url = url,
            onFrame = { bmp ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (thumbStreamers[stream.id] !== streamer) return@runOnUiThread
                    // The row may have been re-inflated since the
                    // streamer started: draw into the CURRENT row.
                    val row = thumbRowViews[stream.id] ?: return@runOnUiThread
                    row.mjpegView.setImageBitmap(bmp)
                    if (row.mjpegView.visibility != View.VISIBLE) {
                        row.mjpegView.visibility = View.VISIBLE
                        row.thumb.visibility = View.GONE
                    }
                }
            },
            onError = {
                runOnUiThread { onThumbFailed(stream.id) }
            },
        )
        val created = streamer!!
        thumbStreamers[stream.id] = created
        created.start()
    }

    /** Release one row's live thumbnail and restore its snapshot. */
    private fun stopThumbPreview(id: String) {
        thumbPlayers.remove(id)?.let { exo ->
            thumbRowViews[id]?.playerView?.let { playerView ->
                if (playerView.player === exo) playerView.player = null
                playerView.visibility = View.GONE
            }
            exo.release()
        }
        thumbStreamers.remove(id)?.stop()
        thumbStallSinceMs.remove(id)
        thumbFrameSeen.remove(id)
        thumbRowViews[id]?.let { row ->
            row.mjpegView.visibility = View.GONE
            row.thumb.visibility = View.VISIBLE
        }
    }

    /** Release every live thumbnail (onPause). */
    private fun stopAllThumbPreviews() {
        previewHandler.removeCallbacks(thumbStallRunnable)
        for (id in (thumbPlayers.keys + thumbStreamers.keys).toList()) {
            stopThumbPreview(id)
        }
    }

    /**
     * vc19 failure policy: no retries in the list. The thumbnail is
     * released, its cached resolved link evicted (a stalled Fox
     * link is classically a dead Angelcam token — it must not be
     * replayed blind), the row keeps its snapshot, and the freed
     * slot passes to the next eligible row. The hero/fullscreen
     * recovery ladders are untouched and keep owning recovery.
     */
    private fun onThumbFailed(id: String) {
        if (isFinishing) return
        thumbPool.onFailure(id)
        streams.firstOrNull { it.id == id }?.metaUrl?.let {
            LiveLinkLoader.resolvedCache.remove(it)
        }
        stopThumbPreview(id)
        refreshThumbPreviews()
    }

    /**
     * vc14: pressing a camera row. A live camera goes live
     * immediately — it becomes the widget/wallpaper camera and its
     * player opens (the pre-warmed link starts it with no network
     * detour). Still-photo and user-added cameras stay select-only.
     *
     * vc19: a directly playable camera's row (HLS/MJPEG) now
     * enlarges into the hero viewer instead of opening the
     * fullscreen player — Sean: "when you click on it, it just gets
     * bigger". The hero reuses the same pre-resolved link the
     * thumbnail was playing, so nothing re-resolves. YouTube rows
     * keep the vc14 behaviour: their video cannot be embedded in
     * the picker, so the player is their bigger view. Fullscreen
     * stays one tap away on the hero (picture, ⛶, LIVE badge).
     */
    private fun onRowTap(stream: CamStream) {
        when (Streams.rowTapAction(stream)) {
            Streams.RowTapAction.OPEN_LIVE_PLAYER -> {
                if (ThumbPreviews.isEligible(stream)) {
                    showInHero(stream)
                } else {
                    makeActive(stream)
                    playOrOpen(stream)
                }
            }
            Streams.RowTapAction.SELECT_ONLY -> selectStream(stream)
        }
    }

    /**
     * vc19: enlarge [stream] into the hero viewer. It becomes the
     * widget/wallpaper camera; the hero preview (re)starts it from
     * the resolved-link cache — the same link its thumbnail was
     * playing, so the enlarge is a continuation, not a restart —
     * and the list scrolls to the top so the hero is on screen.
     * The row's own thumbnail stands down via the selection (the
     * active camera is excluded from live thumbnails).
     */
    private fun showInHero(stream: CamStream) {
        makeActive(stream)
        activeSnap = null
        activeSnapStreamId = stream.id
        thumbs[stream.id]?.let { preview.setImageBitmap(it) }
        updatePreviewLabel(stream)
        settingsSelected.text = stream.name
        startPreviewPlayback(stream)
        val scroll = if (currentTab == Tab.FAVOURITES) favouritesScroll else camsScroll
        scroll.post { scroll.smoothScrollTo(0, 0) }
    }

    /** Make [stream] the widget/wallpaper camera without a reload. */
    private fun makeActive(stream: CamStream) {
        StreamPrefs.setActiveId(this, stream.id)
        activeId = stream.id
        renderRows()
        FernieCamWidgetProvider.requestUpdate(this)
    }

    private fun selectStream(stream: CamStream) {
        StreamPrefs.setActiveId(this, stream.id)
        activeId = stream.id
        Toast.makeText(
            this, "Widget & wallpaper now showing: ${stream.name}", Toast.LENGTH_SHORT
        ).show()
        reload()
    }

    private fun toggleFavourite(stream: CamStream) {
        favouriteIds = Favourites.toggle(favouriteIds, stream.id)
        StreamPrefs.saveFavouriteIds(this, favouriteIds)
        renderRows()
    }

    private fun removeStream(stream: CamStream) {
        val remaining = StreamPrefs.localStreams(this).filter { it.id != stream.id }
        StreamPrefs.saveLocalStreams(this, remaining)
        if (activeId == stream.id) {
            StreamPrefs.setActiveId(this, Streams.DEFAULT_SERVER_STREAMS[0].id)
        }
        Toast.makeText(this, "Removed: ${stream.name}", Toast.LENGTH_SHORT).show()
        reload()
    }

    /**
     * "Set as wallpaper": jump straight to the live-wallpaper preview for
     * CamWallpaperService so one tap on "Set wallpaper" there enables it.
     * The wallpaper always shows the active stream — switching streams
     * here is enough, the wallpaper engine follows on its own.
     */
    private fun openWallpaperPicker() {
        val component = ComponentName(this, CamWallpaperService::class.java)
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (e2: Exception) {
                Toast.makeText(
                    this,
                    "Open Settings → Wallpaper and choose Peak Cams",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /**
     * Server streams carry a meta JSON with a live-playback URL (vc3):
     * open the in-app player, which falls back to the stream's page on
     * its own if playback fails. Local streams open their page directly.
     * Still-photo cameras (vc7) have no live video at all: they open
     * their source page directly too, never the player.
     */
    private fun playOrOpen(stream: CamStream) {
        if (stream.isStillPhoto) {
            openLive(stream)
            return
        }
        val metaUrl = stream.metaUrl
        if (metaUrl != null) {
            val intent = Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_NAME, stream.name)
                .putExtra(PlayerActivity.EXTRA_PAGE_URL, stream.pageUrl)
                .putExtra(PlayerActivity.EXTRA_META_URL, metaUrl)
                .putExtra(PlayerActivity.EXTRA_STREAM_ID, stream.id)
                // vc11: the snapshot URL is what the TV shows while
                // casting the MJPEG camera (see CastMedia).
                .putExtra(PlayerActivity.EXTRA_IMAGE_URL, stream.imageUrl)
            startActivity(intent)
        } else {
            openLive(stream)
        }
    }

    private fun openLive(stream: CamStream) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(stream.pageUrl)))
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open ${stream.pageUrl}", Toast.LENGTH_SHORT).show()
        }
    }
}
