package ca.seansarrasin.ferniecam

/**
 * vc17: the live player's loading-indicator decision (pure logic,
 * no Android view APIs — JVM-unit-tested; the view side lives in
 * PlayerActivity).
 *
 * Sean's request (Dec 26, 2026): while a feed is loading, show a
 * loading animation so the user can see something is happening
 * instead of wondering at a frozen or black screen. Before vc17
 * the only feedback was a small centred status text ("Loading live
 * stream…") on some paths and nothing at all on others: the HLS
 * PlayerView's built-in buffering spinner never appears before the
 * first frame, the MJPEG camera and the snapshot poster had no
 * indicator at all, and a mid-play stall on any feed just froze.
 *
 * The activity reports feed events (see [Event]) from every feed
 * type — HLS playback-state callbacks, MJPEG frame arrivals and a
 * frame watchdog, the YouTube embed's state bridge, the error
 * panel, and cast start/stop — and this object owns the resulting
 * [Stage]: whether the loading overlay (spinner + camera name +
 * label) is on screen, and what its label says.
 *
 * Two stages are sticky by design: ERROR (the error panel replaces
 * the indicator — a late frame or buffering callback must never
 * spin over it) and CASTING (playback is on the TV; the phone's
 * poster + "Casting to TV" status carry the state, and the TV's
 * own buffering is not the phone's to announce).
 *
 * vc18 adds the HLS stall rule at the bottom of this object
 * ([isHlsStalled] / [hlsStallRetryAllowed]): the indicator can say
 * a feed is buffering, but only a threshold turns that buffering
 * into a stalled-link recovery — an expiring Angelcam token never
 * raises a playback error for the ladder to catch (see SPEC vc18).
 */
object PlayerLoading {

    /** What the player is doing, as last reported by its feeds. */
    enum class Stage {
        /** Resolving the link, or a feed is up but no frame yet. */
        CONNECTING,

        /** Frames are rendering / the feed is playing. */
        PLAYING,

        /** The feed was playing and has stalled into buffering. */
        BUFFERING,

        /** The error panel is showing; it replaces the indicator. */
        ERROR,

        /** Playback is on the TV; the phone shows the cast poster. */
        CASTING,
    }

    /** Something a feed (or the player chrome) just did. */
    enum class Event {
        /** A load began: initial open, feed switch, retry, reconnect. */
        LOAD_REQUESTED,

        /** The feed rendered its first frame / reports playing. */
        FIRST_FRAME,

        /** Playback entered a buffering state. */
        BUFFERING_STARTED,

        /** Playback left a buffering state (ready again). */
        BUFFERING_ENDED,

        /** The error panel became visible. */
        ERROR_SHOWN,

        /** Playback moved to the TV. */
        CASTING_STARTED,

        /** Playback came back to the phone. */
        CASTING_ENDED,
    }

    /**
     * The stage after [event] lands on [current]. A fresh load and
     * the error panel always win outright; every other event only
     * moves the stages it legitimately applies to, so stale or
     * out-of-order callbacks (a buffering report from a feed that
     * already errored, a first frame arriving after casting
     * started) can never put the indicator somewhere it does not
     * belong. In particular, initial buffering is part of
     * CONNECTING — the label stays "Loading…" until the first
     * frame — and only a stall after playing earns BUFFERING.
     */
    fun next(current: Stage, event: Event): Stage = when (event) {
        Event.LOAD_REQUESTED -> Stage.CONNECTING
        Event.ERROR_SHOWN -> Stage.ERROR
        Event.CASTING_STARTED ->
            if (current == Stage.ERROR) Stage.ERROR else Stage.CASTING
        Event.CASTING_ENDED ->
            if (current == Stage.CASTING) Stage.CONNECTING else current
        Event.FIRST_FRAME -> when (current) {
            Stage.CONNECTING, Stage.BUFFERING, Stage.PLAYING -> Stage.PLAYING
            Stage.ERROR, Stage.CASTING -> current
        }
        Event.BUFFERING_STARTED -> when (current) {
            Stage.PLAYING, Stage.BUFFERING -> Stage.BUFFERING
            Stage.CONNECTING, Stage.ERROR, Stage.CASTING -> current
        }
        Event.BUFFERING_ENDED -> when (current) {
            Stage.BUFFERING -> Stage.PLAYING
            Stage.CONNECTING, Stage.PLAYING, Stage.ERROR, Stage.CASTING -> current
        }
    }

    /** The overlay shows exactly while a feed is on its way. */
    fun isVisible(stage: Stage): Boolean =
        stage == Stage.CONNECTING || stage == Stage.BUFFERING

    /** The overlay's label for [stage]; null when it is hidden. */
    fun label(stage: Stage): String? = when (stage) {
        Stage.CONNECTING -> "Loading…"
        Stage.BUFFERING -> "Buffering…"
        Stage.PLAYING, Stage.ERROR, Stage.CASTING -> null
    }

    /**
     * How long the MJPEG camera may go without a frame before the
     * player calls it a stall. The camera serves a few frames per
     * second, so 10 s of silence is a genuine stall — and it lands
     * well before the streamer's own 30 s read timeout turns the
     * stall into an error and the recovery ladder.
     */
    const val MJPEG_STALL_THRESHOLD_MS = 10_000L

    /**
     * True when an MJPEG feed that has already delivered a frame
     * has been silent for at least [thresholdMs]. No frame yet
     * ([lastFrameAtMs] == 0) is still CONNECTING, not a stall; a
     * backwards clock reading never counts; a non-positive
     * threshold disables the check rather than stalling instantly.
     */
    fun isMjpegStalled(
        lastFrameAtMs: Long,
        nowMs: Long,
        thresholdMs: Long = MJPEG_STALL_THRESHOLD_MS,
    ): Boolean {
        if (lastFrameAtMs <= 0L || thresholdMs <= 0L) return false
        return nowMs - lastFrameAtMs >= thresholdMs
    }

    /**
     * vc18: how long an HLS feed may sit in STATE_BUFFERING
     * continuously before the player calls the link stalled and
     * re-resolves it. The failure this catches — the Angelcam JWT
     * expiring ~2 h into a viewing — never produces a playback
     * error: ExoPlayer retries the failing playlist/segment
     * requests indefinitely, so without a stall rule the picture
     * froze behind the "Buffering…" overlay forever (Sean, Dec 31,
     * 2026: "The Fernie fox cam is freezing"). 25 s is far beyond
     * a healthy rebuffer on these cameras (segments are 6 s) and
     * far short of a token lifetime, so a genuine stall is caught
     * quickly while a transient one still recovers untouched.
     */
    const val HLS_STALL_THRESHOLD_MS = 25_000L

    /**
     * True when an HLS feed has been buffering continuously since
     * [bufferingSinceMs] for at least [thresholdMs]. Not buffering
     * ([bufferingSinceMs] == 0) is never a stall; a backwards clock
     * reading never counts; a non-positive threshold disables the
     * check rather than stalling instantly. Same shape as
     * [isMjpegStalled] — the activity owns the timestamp, this
     * object owns the rule.
     */
    fun isHlsStalled(
        bufferingSinceMs: Long,
        nowMs: Long,
        thresholdMs: Long = HLS_STALL_THRESHOLD_MS,
    ): Boolean {
        if (bufferingSinceMs <= 0L || thresholdMs <= 0L) return false
        return nowMs - bufferingSinceMs >= thresholdMs
    }

    /**
     * vc18: automatic stall recoveries (evict the cached link,
     * re-resolve fresh, restart at the live edge) before the
     * player gives up to the error panel. Two is enough: a link
     * that stalls twice more after a fresh resolve is not fixed by
     * a third identical attempt, and the panel's manual Retry
     * remains. The budget counts consecutive stall recoveries —
     * the activity resets it whenever a frame renders again.
     */
    const val MAX_HLS_STALL_RETRIES = 2

    /** True while the stall-recovery budget has attempts left. */
    fun hlsStallRetryAllowed(retriesSoFar: Int): Boolean =
        retriesSoFar < MAX_HLS_STALL_RETRIES
}
