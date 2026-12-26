package ca.seansarrasin.ferniecam

import android.content.res.Configuration

/**
 * vc16: the live player's orientation-driven presentation (pure
 * decision logic, no Android view APIs — JVM-unit-tested; the view
 * side lives in PlayerActivity.applyPresentation).
 *
 * Sean's request (Dec 25, 2026): with a camera up in the player,
 * rotating the phone from portrait to landscape should take the
 * camera true fullscreen; rotating back restores the normal view.
 * The player already hid the system bars and its chrome in both
 * orientations (vc4) and already survives rotation without a
 * restart (the manifest declares configChanges for orientation, so
 * playback is never interrupted). What was missing was the picture
 * itself: every live view letterboxed with a fit scale, so in
 * landscape a 16:9 camera sat between black bars on the phone's
 * wider screen — fullscreen in name only.
 *
 * The decision: landscape presents [Presentation.LANDSCAPE_FULLSCREEN]
 * (the picture is scaled to FILL the screen, cropping the overflow,
 * and the window extends into the display-cutout area so no strip
 * is held back); portrait and anything else — undefined orientation
 * on foldables, square — presents [Presentation.STANDARD] (the whole
 * picture letterboxed, exactly the pre-vc16 behaviour).
 */
object PlayerOrientation {

    enum class Presentation {
        /** Portrait/standard: whole picture visible, letterboxed (fit). */
        STANDARD,

        /** Landscape: picture fills the whole screen, overflow cropped. */
        LANDSCAPE_FULLSCREEN,
    }

    /**
     * The presentation for a [Configuration] orientation value.
     * Only an explicit landscape asks for fullscreen; portrait,
     * undefined, square and any unexpected value stay standard, so
     * a transient or exotic configuration can never flip the player
     * into the cropped mode by accident.
     */
    fun presentationFor(orientation: Int): Presentation =
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            Presentation.LANDSCAPE_FULLSCREEN
        } else {
            Presentation.STANDARD
        }

    /**
     * True when moving from [current] to [next] must re-apply the
     * view settings. Rotation callbacks also fire for unrelated
     * configuration changes (keyboard, screen-size rounding), and
     * re-applying the same mode mid-flap would churn the video
     * surface for nothing — callers skip no-change transitions.
     */
    fun isChange(current: Presentation, next: Presentation): Boolean = current != next

    /**
     * True when the window should extend into the display cutout so
     * the picture reaches the physical edge of the screen: only in
     * the landscape fullscreen presentation, where the cutout sits
     * on the long edge the picture is filling toward.
     */
    fun extendsIntoCutout(presentation: Presentation): Boolean =
        presentation == Presentation.LANDSCAPE_FULLSCREEN
}
