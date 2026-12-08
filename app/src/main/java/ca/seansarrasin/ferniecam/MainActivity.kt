package ca.seansarrasin.ferniecam

import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.time.Instant
import java.util.concurrent.Executors

/**
 * Stream picker — what opens when the widget is tapped.
 * Tap a row: that stream becomes the widget's stream.
 * ▶ LIVE (and tapping the preview) opens the in-app live player for
 * server streams — they publish a playable URL in their meta JSON;
 * user-added streams have no meta JSON and open their page instead.
 * ✕ removes a user-added stream.
 *
 * Since vc4 the preview at the top also streams the active server
 * stream live (same link loading as the fullscreen player, including
 * the fresh Angelcam resolve); the snapshot still shows while the
 * stream connects and whenever live playback is unavailable. Local
 * streams keep the snapshot-only preview.
 *
 * vc7 (Sean's ruling, Dec 7, 2026): the six still-photo cameras added
 * in vc6 (kind "image" — Turtle Mountain ×2, Fernie Alpine ×4) stay in
 * the app but are labelled honestly everywhere they appear: their row
 * badge reads "📷 STILL PHOTO" (not "▶ LIVE"), their row sub-line and
 * the preview caption say the photo updates periodically, and tapping
 * one opens its source page instead of the live player — there is no
 * live video to play. True streams keep the "▶ LIVE" badge.
 *
 * vc8: the picker no longer waits on the network to show anything —
 * the saved list renders first, the fresh index and thumbnails follow,
 * and a failed refresh shows an error bar with Retry instead of the
 * silent empty screen vc7 could produce on a stalled connection.
 *
 * Back navigation (Sean's standing rule, Dec 6, 2026): this picker is
 * the app's root screen, so back asks "Leave Fernie Cam?" before
 * exiting. Back from the player or the add-stream screen returns here
 * as usual.
 */
class MainActivity : ComponentActivity() {

    private val executor = Executors.newCachedThreadPool()
    private lateinit var previewContainer: View
    private lateinit var preview: ImageView
    private lateinit var previewPlayer: PlayerView
    private lateinit var previewMjpeg: ImageView
    private lateinit var previewLabel: TextView
    private lateinit var listView: ListView
    private lateinit var errorBar: View
    private lateinit var errorText: TextView
    private var streams: List<CamStream> = emptyList()
    private var activeId: String? = null
    private var adapter: StreamAdapter? = null
    private val thumbs = mutableMapOf<String, Bitmap>()

    /** Latest snapshot of the active stream (drives the preview caption). */
    private var activeSnap: SnapshotFetcher.Snapshot? = null

    /** Bumped on every reload; stale async work checks it. */
    private var reloadGeneration = 0

    private var previewExo: ExoPlayer? = null
    private var previewStreamer: MjpegStreamer? = null

    /** Bumped on every preview stop/start; stale async work checks it. */
    private var previewGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        previewContainer = findViewById(R.id.preview_container)
        preview = findViewById(R.id.preview)
        previewPlayer = findViewById(R.id.preview_player)
        previewMjpeg = findViewById(R.id.preview_mjpeg)
        previewLabel = findViewById(R.id.preview_label)
        listView = findViewById(R.id.stream_list)
        errorBar = findViewById(R.id.error_bar)
        errorText = findViewById(R.id.error_text)
        findViewById<Button>(R.id.retry_button).setOnClickListener { reload() }
        findViewById<Button>(R.id.add_button).setOnClickListener {
            startActivity(Intent(this, AddStreamActivity::class.java))
        }
        findViewById<Button>(R.id.wallpaper_button).setOnClickListener {
            openWallpaperPicker()
        }
        previewContainer.setOnClickListener {
            activeStream()?.let { playOrOpen(it) }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Leave Fernie Cam?")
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
        stopPreviewPlayback()
        super.onPause()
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
     */
    private fun reload() {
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
            // Thumbnails last, one row at a time; they never gate the list.
            loadThumbs(loaded, nowMillis, generation)
        }
    }

    /** Put a stream list on screen: rows, preview caption, live preview. */
    private fun renderList(list: List<CamStream>) {
        streams = list
        val active = Streams.resolveActive(list, StreamPrefs.activeId(this))
        activeId = active?.id
        if (active != null && StreamPrefs.activeId(this) != active.id) {
            StreamPrefs.setActiveId(this, active.id)
        }
        if (active?.id != activeSnapStreamId) {
            activeSnap = null
            activeSnapStreamId = active?.id
        }
        thumbs[active?.id]?.let { preview.setImageBitmap(it) }
        updatePreviewLabel(active)
        val newAdapter = StreamAdapter()
        adapter = newAdapter
        listView.adapter = newAdapter
        FernieCamWidgetProvider.requestUpdate(this)
        if (active != null) startPreviewPlayback(active) else stopPreviewPlayback()
    }

    private var activeSnapStreamId: String? = null

    private fun updatePreviewLabel(active: CamStream?) {
        val snap = activeSnap // local copy: the property is mutable, no smart cast
        previewLabel.text = when {
            active == null -> "No streams yet — add one below."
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
                "${active.name}\n${SnapshotFetcher.timeText(at)} · " +
                    SnapshotFetcher.ageText(at, Instant.now()) +
                    " — tap picture for live stream"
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
                adapter?.notifyDataSetChanged()
            }
        }
    }

    // ---------------------------------------------------------- live preview

    /**
     * Stream the active server stream live in the preview area. The
     * snapshot stays on top while connecting and comes back on any
     * failure — the preview is best-effort and never blocks the picker.
     */
    private fun startPreviewPlayback(stream: CamStream) {
        stopPreviewPlayback()
        if (stream.isStillPhoto) return // stills have no live video to preview
        val metaUrl = stream.metaUrl ?: return // local streams: snapshot only
        val generation = previewGeneration
        executor.execute {
            val loaded = LiveLinkLoader.fetchMeta(metaUrl)
            var link = loaded?.info?.link
            if (loaded != null && LiveLinks.shouldResolveFresh(loaded.info, Instant.now())) {
                val fresh = loaded.info.iframeUrl?.let {
                    LiveLinkLoader.resolveFreshPlaylist(it)
                }
                link = LiveLinks.chooseLink(link, fresh)
            }
            val resolved = link
            runOnUiThread {
                if (isFinishing || generation != previewGeneration) return@runOnUiThread
                if (stream.id != activeId || resolved == null) return@runOnUiThread
                when (resolved.kind) {
                    LiveLinks.Kind.HLS -> startPreviewHls(resolved.url, generation)
                    LiveLinks.Kind.MJPEG -> startPreviewMjpeg(resolved.url, generation)
                }
            }
        }
    }

    private fun startPreviewHls(url: String, generation: Int) {
        val exo = ExoPlayer.Builder(this).build()
        previewExo = exo
        previewPlayer.player = exo
        previewPlayer.visibility = View.VISIBLE
        exo.volume = 0f // preview is muted; the fullscreen player is not
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (generation == previewGeneration) preview.visibility = View.GONE
            }

            override fun onPlayerError(error: PlaybackException) {
                if (generation == previewGeneration) stopPreviewPlayback()
            }
        })
        exo.setMediaItem(MediaItem.fromUri(url))
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun startPreviewMjpeg(url: String, generation: Int) {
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
                runOnUiThread {
                    if (generation == previewGeneration) stopPreviewPlayback()
                }
            },
        )
        previewStreamer = streamer
        streamer.start()
    }

    /** Stop preview playback and put the snapshot back on top. */
    private fun stopPreviewPlayback() {
        previewGeneration++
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

    private fun selectStream(stream: CamStream) {
        StreamPrefs.setActiveId(this, stream.id)
        activeId = stream.id
        Toast.makeText(this, "Widget now showing: ${stream.name}", Toast.LENGTH_SHORT).show()
        reload()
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
                    "Open Settings → Wallpaper and choose Fernie Cam",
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

    private inner class StreamAdapter : BaseAdapter() {
        override fun getCount(): Int = streams.size
        override fun getItem(position: Int): CamStream = streams[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_stream, parent, false)
            val stream = getItem(position)
            val thumb = view.findViewById<ImageView>(R.id.row_thumb)
            val name = view.findViewById<TextView>(R.id.row_name)
            val sub = view.findViewById<TextView>(R.id.row_sub)
            val live = view.findViewById<TextView>(R.id.row_live)
            val remove = view.findViewById<TextView>(R.id.row_remove)

            thumbs[stream.id]?.let { thumb.setImageBitmap(it) }
            name.text = if (stream.id == activeId) "● ${stream.name}" else stream.name
            sub.text = when {
                stream.id == activeId -> "Showing on widget"
                stream.removable -> "Added by you"
                stream.isStillPhoto -> "Still photo — updates periodically"
                else -> "Live stream"
            }
            if (stream.isStillPhoto) {
                live.text = "📷 STILL PHOTO"
                live.setTextColor(0xFFFFC46B.toInt())
            } else {
                live.text = "▶ LIVE"
                live.setTextColor(0xFF7FD4FF.toInt())
            }
            live.setOnClickListener { playOrOpen(stream) }
            remove.visibility = if (stream.removable) View.VISIBLE else View.GONE
            remove.setOnClickListener { removeStream(stream) }
            view.setOnClickListener { selectStream(stream) }
            return view
        }
    }
}
