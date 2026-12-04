package ca.seansarrasin.ferniecam

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Fetch/format helpers (no Android APIs; JVM-unit-tested). Bitmap decoding
 * lives in the widget provider / activities.
 */
object SnapshotFetcher {

    val FERNIE_ZONE: ZoneId = ZoneId.of("America/Edmonton")

    // Fixed locale: the label format must not vary with device/JDK locale data
    // (en-CA JDK data renders "Dec." / "a.m.", which is not the intended label).
    private val TIME_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE MMM d, h:mm a", Locale.US)

    /**
     * Parse the capture instant out of a stream's meta JSON
     * ({"captured_at_utc": "2026-12-04T10:59:29Z", ...}).
     * Returns null on any malformed input — callers fall back to download time.
     */
    fun parseCapturedAt(json: String): Instant? {
        val match = Regex("\"captured_at_utc\"\\s*:\\s*\"([^\"]+)\"").find(json)
            ?: return null
        return try {
            Instant.parse(match.groupValues[1])
        } catch (e: Exception) {
            null
        }
    }

    /** Short capture-time text, e.g. "Thu Dec 4, 3:59 AM". */
    fun timeText(capturedAt: Instant, zone: ZoneId = FERNIE_ZONE): String =
        TIME_FORMAT.format(capturedAt.atZone(zone))

    /** Human age of a frame, e.g. "just now", "12 min ago", "3 h ago", "2 d ago". */
    fun ageText(capturedAt: Instant, now: Instant): String {
        val mins = Duration.between(capturedAt, now).toMinutes()
        return when {
            mins < 2 -> "just now"
            mins < 60 -> "$mins min ago"
            mins < 60 * 24 -> "${mins / 60} h ago"
            else -> "${mins / (60 * 24)} d ago"
        }
    }

    /** Blocking download; returns null on any failure. Call off the main thread. */
    fun download(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "FernieCamWidget/1.0 (Android)")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    data class Snapshot(val imageBytes: ByteArray, val capturedAt: Instant?)

    /**
     * Fetch a stream's current frame. Server streams carry a meta JSON with
     * the true capture time; local streams fall back to download time.
     */
    fun fetch(stream: CamStream, nowMillis: Long): Snapshot? {
        val imgUrl = stream.imageUrl ?: return null
        val capturedAt = stream.metaUrl?.let { metaUrl ->
            download("$metaUrl?t=$nowMillis")?.toString(Charsets.UTF_8)
                ?.let { parseCapturedAt(it) }
        }
        val busted = if (imgUrl.contains("?")) "$imgUrl&t=$nowMillis" else "$imgUrl?t=$nowMillis"
        val image = download(busted) ?: return null
        return Snapshot(image, capturedAt)
    }

    // ------------------------------------------------------------- disk cache
    // One cached frame per stream id so the widget never goes blank offline.

    private fun safeId(streamId: String): String =
        streamId.replace(Regex("[^A-Za-z0-9._-]"), "_")

    fun saveCache(dir: File, streamId: String, snapshot: Snapshot) {
        try {
            dir.mkdirs()
            File(dir, "frame-${safeId(streamId)}.jpg").writeBytes(snapshot.imageBytes)
            File(dir, "frame-${safeId(streamId)}.txt")
                .writeText(snapshot.capturedAt?.toString() ?: "")
        } catch (e: Exception) {
            // Cache is best-effort only.
        }
    }

    fun loadCache(dir: File, streamId: String): Snapshot? {
        return try {
            val img = File(dir, "frame-${safeId(streamId)}.jpg")
            if (!img.exists()) return null
            val tsText = File(dir, "frame-${safeId(streamId)}.txt")
                .takeIf { it.exists() }?.readText()?.trim()
            val ts = tsText?.takeIf { it.isNotEmpty() }?.let {
                try { Instant.parse(it) } catch (e: Exception) { null }
            }
            Snapshot(img.readBytes(), ts)
        } catch (e: Exception) {
            null
        }
    }
}
