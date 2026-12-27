package com.brouken.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PipTapsTest {
    /** The buttons are about 150 dp from the middle, whatever the window's size. */
    @Test
    fun whichButton() {
        assertEquals(-1, PipTaps.button(-260f, 1.75f))
        assertEquals(0, PipTaps.button(40f, 1.75f))
        assertEquals(1, PipTaps.button(260f, 1.75f))
        assertEquals(1, PipTaps.button(180f, 1.75f))
    }
}
