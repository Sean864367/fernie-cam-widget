package ca.seansarrasin.ferniecam

/**
 * Pure wallpaper math + refresh policy (no Android APIs; JVM-unit-tested).
 * The drawing itself lives in CamWallpaperService.
 */
object WallpaperLogic {

    /** Same cadence as the widget's updatePeriodMillis (30 min). */
    const val REFRESH_INTERVAL_MILLIS: Long = 30L * 60L * 1000L

    /** A rectangle in source-image pixels. */
    data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /**
     * The largest centred region of the source image that has the
     * destination's aspect ratio — drawing that region into the full
     * destination fills the screen with no distortion and no bars.
     */
    fun centerCropSrcRect(srcW: Int, srcH: Int, dstW: Int, dstH: Int): CropRect {
        require(srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0) {
            "all dimensions must be positive"
        }
        val srcAspect = srcW.toDouble() / srcH.toDouble()
        val dstAspect = dstW.toDouble() / dstH.toDouble()
        return if (srcAspect > dstAspect) {
            // Source is wider than the destination: crop left/right.
            val cropW = (srcH * dstAspect).toInt().coerceIn(1, srcW)
            val left = (srcW - cropW) / 2
            CropRect(left, 0, left + cropW, srcH)
        } else {
            // Source is taller (or equal): crop top/bottom.
            val cropH = (srcW / dstAspect).toInt().coerceIn(1, srcH)
            val top = (srcH - cropH) / 2
            CropRect(0, top, srcW, top + cropH)
        }
    }

    /**
     * Whether the wallpaper engine should hit the network/disk pipeline:
     * always when there is no frame yet or the active stream changed
     * (the wallpaper follows the picker), otherwise only once the
     * refresh interval has elapsed since the last fetch attempt.
     */
    fun shouldFetch(
        drawnStreamId: String?,
        activeStreamId: String?,
        hasFrame: Boolean,
        lastFetchMillis: Long,
        nowMillis: Long,
    ): Boolean {
        if (!hasFrame) return true
        if (activeStreamId != drawnStreamId) return true
        if (lastFetchMillis <= 0L) return true
        return nowMillis - lastFetchMillis >= REFRESH_INTERVAL_MILLIS
    }
}
