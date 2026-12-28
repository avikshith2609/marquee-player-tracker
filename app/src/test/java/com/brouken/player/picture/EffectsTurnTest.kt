package com.brouken.player.picture

import android.app.Application
import androidx.media3.common.Effect
import androidx.media3.effect.GlEffect
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.PassthroughShaderProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The effects are never changed twice before the first change is in, which stopped the player for good. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class EffectsTurnTest {

    private val program = PassthroughShaderProgram()
    private val upscaler = GlEffect { _, _ -> program }
    private val adjustments = GlEffect { _, _ -> PassthroughShaderProgram() }
    private var asked = 0
    private val turn = EffectsTurn({ it.run() }, { asked++ })

    /** What Media3 does as it takes the effects in. */
    private fun setUp(given: List<Effect>) =
        given.filterIsInstance<GlEffect>().map { it.toGlShaderProgram(RuntimeEnvironment.getApplication(), false) }

    @Test
    fun `a second change waits for the first, however often it's asked for`() {
        assertTrue(turn.mayChange())
        val portrait = turn.give(listOf(upscaler))
        // Turned back and forth while paused
        repeat(5) { assertFalse(turn.mayChange()) }
        assertEquals(0, asked)
        setUp(portrait)
        assertEquals("asked for once, when the first is in", 1, asked)
        assertTrue(turn.mayChange())
        setUp(turn.give(listOf(upscaler)))
        assertEquals("nothing else was wanted", 1, asked)
        assertFalse(turn.isWaiting)
    }

    @Test
    fun `the effects stay the ones given, in their order`() {
        val given = turn.give(listOf(upscaler, adjustments))
        assertEquals(2, given.size)
        assertSame(program, setUp(given)[0])
        assertSame(adjustments, given[1])
    }

    @Test
    fun `turned off, the first frame without them tells`() {
        setUp(turn.give(listOf(upscaler)))
        val none = turn.give(emptyList())
        assertFalse(turn.mayChange())
        val frame = none.single() as MatrixTransformation
        assertTrue("drawn as it is", frame.getMatrix(0).isIdentity)
        assertTrue(frame.getMatrix(41_708).isIdentity)
        assertEquals(1, asked)
        assertTrue(turn.mayChange())
    }

    @Test
    fun `another player owes nothing to the last one`() {
        val before = turn.give(listOf(upscaler))
        assertFalse(turn.mayChange())
        turn.reset()
        assertTrue(turn.mayChange())
        val now = turn.give(listOf(upscaler))
        // (the last player's effects come in late)
        setUp(before)
        assertTrue(turn.isWaiting)
        assertEquals(0, asked)
        setUp(now)
        assertFalse(turn.isWaiting)
    }
}
