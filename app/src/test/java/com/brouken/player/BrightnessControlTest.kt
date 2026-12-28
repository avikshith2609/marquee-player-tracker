package com.brouken.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** A swipe for the brightness starts from the screen's own. */
class BrightnessControlTest {

    @Test
    fun levelsAndBack() {
        for (level in 0..30) assertEquals(level, BrightnessControl.brightnessToLevel(BrightnessControl.levelToBrightness(level)))
        assertEquals(0, BrightnessControl.brightnessToLevel(0f))
        assertEquals(30, BrightnessControl.brightnessToLevel(1f))
    }
}
