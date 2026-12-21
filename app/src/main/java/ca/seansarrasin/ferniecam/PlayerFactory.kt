package ca.seansarrasin.ferniecam

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer

/**
 * Builds ExoPlayers with the vc9 live tuning (PlaybackTuning): render
 * after ~one segment instead of the default cushion, which is what
 * makes the slow Nest/Powderkeg chain feel responsive. Used by both
 * the picker hero preview and the fullscreen player.
 */
object PlayerFactory {

    fun tunedPlayer(context: Context): ExoPlayer {
        // vc10: if the tuned build ever throws (vc9's invalid buffer
        // durations crashed the app on open), fall back to a default
        // player — playback with stock buffering beats no app at all.
        // The constants themselves are pinned by PlaybackTuningTest,
        // which executes the same media3 call that threw in vc9.
        return try {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    PlaybackTuning.MIN_BUFFER_MS,
                    PlaybackTuning.MAX_BUFFER_MS,
                    PlaybackTuning.BUFFER_FOR_PLAYBACK_MS,
                    PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                )
                .build()
            ExoPlayer.Builder(context).setLoadControl(loadControl).build()
        } catch (e: Exception) {
            ExoPlayer.Builder(context).build()
        }
    }

    /**
     * vc13: an HLS media item pinned to the live edge via a Media3
     * LiveConfiguration (offsets in [PlaybackTuning]). Every HLS item
     * the app plays — fullscreen player and picker hero preview —
     * is built here so no playback path can drift back to starting
     * deep in the playlist window (for Angelcam: on its black
     * "loading" slate segment). When the item is cast, the TV streams
     * the URL itself and the configuration is simply not used.
     */
    @OptIn(UnstableApi::class)
    fun liveHlsItem(url: String, mediaId: String): MediaItem =
        MediaItem.Builder()
            .setUri(url)
            .setMediaId(mediaId)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(PlaybackTuning.LIVE_TARGET_OFFSET_MS)
                    .setMinOffsetMs(PlaybackTuning.LIVE_MIN_OFFSET_MS)
                    .setMaxOffsetMs(PlaybackTuning.LIVE_MAX_OFFSET_MS)
                    .build()
            )
            .build()
}
