package com.brouken.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A swipe for the brightness starts from the screen's own. */
class BrightnessControlTest {

    @Test
    fun levelsAndBack() {
        for (level in 0..30) assertEquals(level, BrightnessControl.brightnessToLevel(BrightnessControl.levelToBrightness(level)))
        assertEquals(0, BrightnessControl.brightnessToLevel(0f))
        assertEquals(30, BrightnessControl.brightnessToLevel(1f))
    }

    @Test
    fun aBrighterVideo() {
        // From dim to bright: more light everywhere, by a step that suits it, and never past the top
        for (level in 0..24) {
            val more = BrightnessControl.levelToBrightness(level + BrightnessControl.BRIGHTER) - BrightnessControl.levelToBrightness(level)
            assertTrue("$level", more in 0.04f..0.3f)
        }
    }
}
