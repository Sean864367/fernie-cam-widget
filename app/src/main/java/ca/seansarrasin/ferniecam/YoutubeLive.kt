package ca.seansarrasin.ferniecam

/**
 * YouTube live-stream playback decisions and embed construction
 * (no Android APIs; JVM-unit-tested). vc12: Fernie Alpine's Griz,
 * Lizard Bowl and White Pass cams and the St. Eugene Resort cam are
 * YouTube live streams. Their meta JSON carries the video id plus the
 * grabber's liveness probe ("youtube_live"); PlayerActivity embeds
 * the YouTube IFrame player in a WebView using the HTML built here.
 *
 * Availability contract (Sean's requirement): a stream known to be
 * offline shows the player's unavailable state — never a frozen frame
 * or a dead embed. Three layers enforce it:
 *  1. decide(): a published youtube_live of false short-circuits to
 *     the unavailable state before any embed is loaded.
 *  2. The IFrame API events wired in playerHtml(): an embed error
 *     (video not found, embedding disabled, network) reaches the app
 *     through the PeakCamsBridge and lands on the same error panel as
 *     every other feed.
 *  3. PlayerActivity's start timeout: no PLAYING event within the
 *     timeout counts as a failure too (an offline stream's embed can
 *     sit on a waiting screen without ever erroring).
 */
object YoutubeLive {

    /** YouTube video ids are exactly 11 chars of [A-Za-z0-9_-]. */
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    fun isValidVideoId(id: String): Boolean = VIDEO_ID.matches(id.trim())

    /**
     * The privacy-enhanced embed URL for [videoId]. Autoplay is muted:
     * browser/WebView autoplay policies require it, and the resorts'
     * own pages embed these streams muted the same way. These are
     * silent webcams, so nothing is lost.
     */
    fun embedUrl(videoId: String): String =
        "https://www.youtube-nocookie.com/embed/${videoId.trim()}" +
            "?autoplay=1&mute=1&playsinline=1&rel=0&modestbranding=1"

    /** The canonical watch page (the player's "open page" fallback). */
    fun watchUrl(videoId: String): String =
        "https://www.youtube.com/watch?v=${videoId.trim()}"

    enum class Decision { LOAD_EMBED, SHOW_UNAVAILABLE }

    /**
     * What to do with a YouTube camera given the grabber's liveness
     * flag: only a definite false (the grabber probed and the stream
     * was down) short-circuits to unavailable. True — and unknown
     * (flag absent, e.g. an older cached meta) — load the embed and
     * let its events judge.
     */
    fun decide(youtubeLive: Boolean?): Decision =
        if (youtubeLive == false) Decision.SHOW_UNAVAILABLE else Decision.LOAD_EMBED

    /**
     * The WebView page hosting the IFrame player for [videoId]. The
     * page reports "playing", "buffering" (vc17: feeds the player's
     * loading indicator) and "error:<code>" to the app through
     * the PeakCamsBridge JavascriptInterface; PlayerActivity owns the
     * timeout for the "neither ever arrives" case. Loaded with the
     * youtube-nocookie origin as base URL so the embed's referer
     * checks see a consistent host.
     */
    fun playerHtml(videoId: String): String {
        val id = videoId.trim()
        return """
            <!DOCTYPE html>
            <html>
            <head>
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              html, body { margin: 0; padding: 0; background: #000; height: 100%; }
              #player { position: absolute; inset: 0; width: 100%; height: 100%; }
            </style>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
              var player;
              function onYouTubeIframeAPIReady() {
                player = new YT.Player('player', {
                  videoId: '$id',
                  playerVars: {
                    autoplay: 1, playsinline: 1, rel: 0,
                    modestbranding: 1, controls: 1
                  },
                  events: {
                    onReady: function (e) {
                      e.target.mute();
                      e.target.playVideo();
                      PeakCamsBridge.onEvent('ready');
                    },
                    onStateChange: function (e) {
                      if (e.data === YT.PlayerState.PLAYING) {
                        PeakCamsBridge.onEvent('playing');
                      } else if (e.data === YT.PlayerState.BUFFERING) {
                        PeakCamsBridge.onEvent('buffering');
                      }
                    },
                    onError: function (e) {
                      PeakCamsBridge.onEvent('error:' + e.data);
                    }
                  }
                });
              }
            </script>
            </head>
            <body><div id="player"></div></body>
            </html>
        """.trimIndent()
    }
}
