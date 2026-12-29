package com.brouken.player.picture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A picture with black bars of its own fits the screen, unless it changes its shape. */
class BuiltInBarsTest {

    private val wide = 16 / 9f
    private val bars = BuiltInBars()
    private var now = 0L

    /** The video plays for this long: read four times a second. */
    private fun play(seconds: Double, sides: Float = 0f, topBottom: Float = 0f) {
        repeat((seconds * 4).toInt()) {
            now += 250
            bars.read(sides, topBottom, sides == 0f, topBottom == 0f, now)
        }
    }

    /** On his tablet, held sideways. */
    private fun tablet() = bars.enlarge(wide, 2960f, 1848f)

    @Test
    fun `an old show fills the height, with bars at the sides only`() {
        assertEquals(1f, tablet(), 0f)
        play(0.5, sides = 0.125f)
        assertEquals("not at once", 1f, tablet(), 0f)
        play(2.0, sides = 0.125f)
        val larger = tablet()
        assertEquals("the picture is as high as the screen", 1848f, 2960 / wide * larger, 1f)
        val picture = 2960 * 0.75f * larger
        assertEquals("and 4:3", 4 / 3f, picture / 1848f, 0.01f)
        assertTrue("nothing cut", picture <= 2960f)
        play(1200.0, sides = 0.125f)
        assertEquals("the whole episode", larger, tablet(), 0f)
        assertEquals("held upright, it's as wide as the screen", 1 / 0.75f, bars.enlarge(wide, 1848f, 2960f), 0.01f)
        assertEquals("a TV has no room to give", 1f, bars.enlarge(wide, 3840f, 2160f), 0f)
    }

    @Test
    fun `a wide film fills a wide phone`() {
        play(3.0, topBottom = 0.128f)
        assertEquals(2400 / 1920f, bars.enlarge(wide, 2400f, 1080f), 0.01f)
        assertEquals("the tablet's width is all there is", 1f, tablet(), 0f)
    }

    @Test
    fun `a film that opens wide and then has bars is left alone`() {
        play(60.0)
        play(300.0, sides = 0.125f)
        assertEquals(1f, tablet(), 0f)
    }

    @Test
    fun `a short logo first doesn't count`() {
        play(8.0)
        play(3.0, sides = 0.125f)
        assertTrue(tablet() > 1.1f)
    }

    @Test
    fun `the picture gets wider, it's shown whole at once and from then on`() {
        play(600.0, sides = 0.125f)
        assertTrue(tablet() > 1.1f)
        play(0.5)
        assertEquals(1f, tablet(), 0f)
        play(5.0)
        play(600.0, sides = 0.125f)
        assertEquals("not back and forth", 1f, tablet(), 0f)
    }

    @Test
    fun `a flash over the bars passes`() {
        play(10.0, sides = 0.125f)
        play(0.25)
        assertTrue("one reading", tablet() > 1.1f)
        play(10.0, sides = 0.125f)
        play(1.0)
        assertEquals(1f, tablet(), 0f)
        play(4.0, sides = 0.125f)
        assertEquals("a while longer to be sure", 1f, tablet(), 0f)
        play(3.0, sides = 0.125f)
        assertTrue(tablet() > 1.1f)
        play(1.0)
        play(60.0, sides = 0.125f)
        assertEquals("twice is enough", 1f, tablet(), 0f)
    }

    @Test
    fun `the next episode of the same show, sooner`() {
        bars.expect()
        play(0.5, sides = 0.125f)
        assertTrue(tablet() > 1.1f)
        bars.reset()
        assertEquals(1f, tablet(), 0f)
        play(0.5, sides = 0.125f)
        assertEquals(1f, tablet(), 0f)
    }

    @Test
    fun `no bars, nothing more to look for`() {
        play(10.0)
        assertFalse(bars.isDone)
        play(15.0)
        assertTrue(bars.isDone)
    }

    @Test
    fun `paused in between isn't time it played`() {
        play(5.0)
        now += 600_000
        play(1.0)
        play(3.0, sides = 0.125f)
        assertTrue(tablet() > 1.1f)
    }
}
