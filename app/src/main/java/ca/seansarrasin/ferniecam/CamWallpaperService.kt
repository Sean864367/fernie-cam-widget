package ca.seansarrasin.ferniecam

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.util.concurrent.Executors

/**
 * Live wallpaper: the phone background is the latest frame of whichever
 * stream is active in the picker, centre-cropped to fill the screen and
 * refreshed on the widget's ~30 min cadence.
 *
 * Why a WallpaperService rather than scheduled WallpaperManager.setBitmap:
 * the engine draws only while the wallpaper is visible (home/lock screen),
 * so there is no wake-up cost while the screen is off or an app is in
 * front, no alarm that Doze can defer, and a stream switch in the picker
 * is picked up immediately (prefs listener + visibility change) instead
 * of at the next scheduled set. Frames come from the same per-stream disk
 * cache the widget uses, so the two never fight over downloads.
 */
class CamWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = CamEngine()

    inner class CamEngine : Engine() {

        private val executor = Executors.newSingleThreadExecutor()
        private val tickHandler = Handler(Looper.getMainLooper())
        private var prefs: SharedPreferences? = null

        @Volatile private var surfaceW = 0
        @Volatile private var surfaceH = 0
        @Volatile private var visible = false

        private var currentBitmap: Bitmap? = null
        private var drawnStreamId: String? = null
        private var drawnStreamName: String? = null
        private var lastFetchMillis = 0L

        // Held in a field: SharedPreferences keeps only a weak reference.
        private val prefsListener =
            SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                // Active-stream switch (or stream list edit) in the picker:
                // re-resolve; shouldFetch forces a fetch on a stream change.
                executor.execute { refresh(force = false) }
            }

        private val tick = object : Runnable {
            override fun run() {
                if (!visible) return
                executor.execute { refresh(force = false) }
                tickHandler.postDelayed(this, WallpaperLogic.REFRESH_INTERVAL_MILLIS)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            prefs = applicationContext.getSharedPreferences(
                StreamPrefs.PREFS_NAME, MODE_PRIVATE
            )
            prefs?.registerOnSharedPreferenceChangeListener(prefsListener)
            executor.execute { refresh(force = false) }
        }

        override fun onDestroy() {
            tickHandler.removeCallbacks(tick)
            prefs?.unregisterOnSharedPreferenceChangeListener(prefsListener)
            executor.shutdownNow()
            currentBitmap?.recycle()
            currentBitmap = null
            super.onDestroy()
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder, format: Int, width: Int, height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceW = width
            surfaceH = height
            executor.execute { draw() }
        }

        override fun onVisibilityChanged(nowVisible: Boolean) {
            super.onVisibilityChanged(nowVisible)
            visible = nowVisible
            tickHandler.removeCallbacks(tick)
            if (nowVisible) {
                executor.execute { refresh(force = false) }
                tickHandler.postDelayed(tick, WallpaperLogic.REFRESH_INTERVAL_MILLIS)
            }
        }

        /**
         * Resolve the active stream; fetch a fresh frame when the policy
         * says so (always on a stream change), otherwise redraw the cache.
         * Runs on the executor; ends with a draw.
         */
        private fun refresh(force: Boolean) {
            try {
                val context = applicationContext
                val now = System.currentTimeMillis()
                val streams = StreamPrefs.loadStreams(context, now)
                val active = Streams.resolveActive(streams, StreamPrefs.activeId(context))
                    ?: return
                val hasFrame = currentBitmap != null && drawnStreamId == active.id
                if (!force && !WallpaperLogic.shouldFetch(
                        drawnStreamId, active.id, hasFrame, lastFetchMillis, now
                    )
                ) {
                    draw()
                    return
                }
                val fresh = SnapshotFetcher.fetch(active, now)
                if (fresh != null) {
                    SnapshotFetcher.saveCache(context.filesDir, active.id, fresh)
                }
                // Stamp the attempt even on failure so a dead camera
                // isn't retried on every visibility change.
                lastFetchMillis = now
                val shown = fresh ?: SnapshotFetcher.loadCache(context.filesDir, active.id)
                val decoded = shown?.let { decodeCapped(it.imageBytes) }
                if (decoded != null) {
                    if (decoded !== currentBitmap) {
                        currentBitmap?.recycle()
                        currentBitmap = decoded
                    }
                    drawnStreamId = active.id
                } else if (drawnStreamId != active.id) {
                    // New stream has no frame yet: drop the old stream's
                    // picture so the wallpaper never shows the wrong cam.
                    currentBitmap?.recycle()
                    currentBitmap = null
                    drawnStreamId = active.id
                }
                drawnStreamName = active.name
            } catch (e: Exception) {
                // Keep whatever is currently drawn.
            }
            draw()
        }

        private fun draw() {
            val holder = surfaceHolder
            if (surfaceW <= 0 || surfaceH <= 0) return
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas() ?: return
                canvas.drawColor(Color.BLACK)
                val bmp = currentBitmap
                if (bmp != null) {
                    val crop = WallpaperLogic.centerCropSrcRect(
                        bmp.width, bmp.height, surfaceW, surfaceH
                    )
                    val src = Rect(crop.left, crop.top, crop.right, crop.bottom)
                    val dst = Rect(0, 0, surfaceW, surfaceH)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(bmp, src, dst, paint)
                } else {
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textAlign = Paint.Align.CENTER
                        textSize = surfaceW * 0.045f
                    }
                    val cx = surfaceW / 2f
                    val cy = surfaceH / 2f
                    canvas.drawText(drawnStreamName ?: "Fernie Cam", cx, cy, paint)
                    paint.textSize = surfaceW * 0.032f
                    canvas.drawText(
                        "Waiting for first frame…", cx, cy + surfaceW * 0.06f, paint
                    )
                }
            } catch (e: Exception) {
                // Surface went away mid-draw; the next event redraws.
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas)
                    } catch (e: Exception) {
                        // Already released.
                    }
                }
            }
        }

        /** Decode with inSampleSize so the frame is at most ~2048 px wide. */
        private fun decodeCapped(bytes: ByteArray): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 2048) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    }
}
