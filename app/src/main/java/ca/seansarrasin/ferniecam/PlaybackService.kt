package ca.seansarrasin.ferniecam

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.cast.CastPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Shared playback service (vc11, Jetpack Media3 Cast integration —
 * built to the Google media3-cast skill's architecture).
 *
 * Holds ONE player for the whole app: a [CastPlayer] whose local
 * player is the vc9-tuned ExoPlayer from [PlayerFactory]. The
 * CastPlayer plays locally on the phone until a Cast session starts,
 * then hands the SAME media item to the Chromecast — the Default
 * Media Receiver (CC1AD845, via DefaultCastOptionsProvider in the
 * manifest) streams the feed URL itself — and takes playback back
 * when the session ends. PlayerActivity drives it through a
 * MediaController; the media session also gives the system media
 * notification / output switcher a handle on the same player, so a
 * cast keeps running after the player screen closes.
 *
 * The picker's hero preview deliberately keeps its own short-lived
 * player (it is a muted preview, not "the" playback) — it never
 * touches this service.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val localPlayer = PlayerFactory.tunedPlayer(this)
        val castPlayer = CastPlayer.Builder(this)
            .setLocalPlayer(localPlayer)
            .build()
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, castPlayer)
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(
        info: MediaSession.ControllerInfo,
    ): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
