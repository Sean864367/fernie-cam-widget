package ca.seansarrasin.ferniecam

import android.content.Context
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
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                PlaybackTuning.MIN_BUFFER_MS,
                PlaybackTuning.MAX_BUFFER_MS,
                PlaybackTuning.BUFFER_FOR_PLAYBACK_MS,
                PlaybackTuning.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            )
            .build()
        return ExoPlayer.Builder(context).setLoadControl(loadControl).build()
    }
}
