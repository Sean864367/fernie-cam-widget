package ca.seansarrasin.ferniecam

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import java.time.Instant
import java.util.concurrent.Executors

/**
 * Home-screen widget: shows the active stream's latest frame.
 * Tap opens the app's stream picker (per Sean's multi-stream requirement).
 * Refresh is driven by updatePeriodMillis (30 min) in the widget info XML;
 * every fetch is cached per-stream so the widget never goes blank offline.
 */
class FernieCamWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        EXECUTOR.execute {
            try {
                val nowMillis = System.currentTimeMillis()
                val streams = StreamPrefs.loadStreams(context, nowMillis)
                val active = Streams.resolveActive(streams, StreamPrefs.activeId(context))
                if (active != null) {
                    val fresh = SnapshotFetcher.fetch(active, nowMillis)
                    if (fresh != null) {
                        SnapshotFetcher.saveCache(context.filesDir, active.id, fresh)
                    }
                    val shown = fresh ?: SnapshotFetcher.loadCache(context.filesDir, active.id)
                    val bitmap = shown?.let { decodeDownscaled(it.imageBytes) }
                    val capturedAt = shown?.capturedAt
                    for (id in appWidgetIds) {
                        appWidgetManager.updateAppWidget(
                            id, buildViews(context, active, bitmap, capturedAt)
                        )
                    }
                }
            } catch (e: Exception) {
                // Leave whatever the widget already shows.
            } finally {
                pending.finish()
            }
        }
    }

    private fun buildViews(
        context: Context,
        stream: CamStream,
        bitmap: Bitmap?,
        capturedAt: Instant?,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_fernie_cam)
        if (bitmap != null) {
            views.setImageViewBitmap(R.id.widget_image, bitmap)
        }
        views.setTextViewText(R.id.widget_name, stream.name)
        views.setTextViewText(
            R.id.widget_time,
            when {
                capturedAt != null ->
                    "${SnapshotFetcher.timeText(capturedAt)} · " +
                        SnapshotFetcher.ageText(capturedAt, Instant.now())
                bitmap != null -> "Live frame"
                else -> "Waiting for first frame — tap to open"
            }
        )
        val openPicker = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, openPicker,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
        return views
    }

    companion object {
        private val EXECUTOR = Executors.newSingleThreadExecutor()

        /** Decode and cap width at 1024 px to stay within RemoteViews limits. */
        fun decodeDownscaled(bytes: ByteArray): Bitmap? {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            if (bmp.width <= 1024) return bmp
            val scaled = Bitmap.createScaledBitmap(
                bmp, 1024, (bmp.height * 1024f / bmp.width).toInt().coerceAtLeast(1), true
            )
            if (scaled !== bmp) bmp.recycle()
            return scaled
        }

        /** Ask the system to refresh every placed widget right now. */
        fun requestUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                android.content.ComponentName(context, FernieCamWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) {
                val intent = Intent(context, FernieCamWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(intent)
            }
        }
    }
}
