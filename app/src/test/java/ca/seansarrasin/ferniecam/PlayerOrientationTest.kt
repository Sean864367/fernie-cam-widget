package ca.seansarrasin.ferniecam

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc16: the player's orientation → presentation decision (see
 * PlayerOrientation). Landscape goes true fullscreen (fill +
 * cutout); everything else stays the standard letterboxed view, so
 * an exotic or transient configuration can never crop the picture
 * by accident.
 */
class PlayerOrientationTest {

    @Test
    fun landscape_goesFullscreen() {
        assertEquals(
            PlayerOrientation.Presentation.LANDSCAPE_FULLSCREEN,
            PlayerOrientation.presentationFor(Configuration.ORIENTATION_LANDSCAPE),
        )
    }

    @Test
    fun portrait_staysStandard() {
        assertEquals(
            PlayerOrientation.Presentation.STANDARD,
            PlayerOrientation.presentationFor(Configuration.ORIENTATION_PORTRAIT),
        )
    }

    @Test
    fun undefinedOrientation_staysStandard() {
        // Foldables and multi-window can report ORIENTATION_UNDEFINED
        // mid-transition; that must not flip the player into crop mode.
        assertEquals(
            PlayerOrientation.Presentation.STANDARD,
            PlayerOrientation.presentationFor(Configuration.ORIENTATION_UNDEFINED),
        )
    }

    @Test
    fun squareOrientation_staysStandard() {
        @Suppress("DEPRECATION")
        assertEquals(
            PlayerOrientation.Presentation.STANDARD,
            PlayerOrientation.presentationFor(Configuration.ORIENTATION_SQUARE),
        )
    }

    @Test
    fun unexpectedOrientationValues_stayStandard() {
        assertEquals(
            PlayerOrientation.Presentation.STANDARD,
            PlayerOrientation.presentationFor(-1),
        )
        assertEquals(
            PlayerOrientation.Presentation.STANDARD,
            PlayerOrientation.presentationFor(99),
        )
    }

    @Test
    fun isChange_onlyWhenModeActuallyDiffers() {
        val std = PlayerOrientation.Presentation.STANDARD
        val full = PlayerOrientation.Presentation.LANDSCAPE_FULLSCREEN
        assertFalse(PlayerOrientation.isChange(std, std))
        assertFalse(PlayerOrientation.isChange(full, full))
        assertTrue(PlayerOrientation.isChange(std, full))
        assertTrue(PlayerOrientation.isChange(full, std))
    }

    @Test
    fun cutoutExtension_onlyInLandscapeFullscreen() {
        assertTrue(
            PlayerOrientation.extendsIntoCutout(
                PlayerOrientation.Presentation.LANDSCAPE_FULLSCREEN
            )
        )
        assertFalse(
            PlayerOrientation.extendsIntoCutout(
                PlayerOrientation.Presentation.STANDARD
            )
        )
    }
}
