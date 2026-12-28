package com.brouken.player.picture.upscale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Which pictures go through the upscaler, how often, and how big they come out. */
class UpscalePlanTest {

    private fun shader(name: String): List<MpvShader.Pass> {
        val file = listOf("src/main/assets/upscale", "app/src/main/assets/upscale").map { File(it, name) }.first { it.isFile }
        return MpvShader.parse(file.readText())
    }

    private val film = shader("FSRCNNX_x2_8-0-4-1.glsl")
    private val anime = shader("Anime4K_Restore_CNN_M.glsl") + shader("Anime4K_Upscale_CNN_x2_M.glsl")
    private val animeAgain = shader("Anime4K_Upscale_CNN_x2_M.glsl")

    private fun film(width: Int, height: Int, screenWidth: Int = 2960, screenHeight: Int = 1848, twice: Boolean = true) =
        UpscalePlan.build(Upscaler.chain(film, if (twice) film else null, width, height), UpscalePlan.Path.LUMA, false,
            width, height, screenWidth, screenHeight)

    private fun size(plan: UpscalePlan) = plan.outputWidth to plan.outputHeight

    @Test
    fun aSmallPictureTwice() {
        for ((width, height) in listOf(854 to 480, 640 to 360, 960 to 540, 720 to 576, 1024 to 576)) {
            val plan = film(width, height)
            assertTrue("$width x $height", plan.upscales && plan.twice)
            assertTrue("no bigger than the screen: ${size(plan)}", plan.outputWidth <= 2960 && plan.outputHeight <= 1848)
            assertTrue("more than doubled: ${size(plan)}", plan.outputWidth > width * 2)
            assertEquals("its shape", width / height.toFloat(), plan.outputWidth / plan.outputHeight.toFloat(), 0.01f)
        }
        assertEquals("four times, when the screen has room", 2560 to 1440, size(film(640, 360)))
    }

    @Test
    fun othersOnceAsBefore() {
        for ((width, height) in listOf(1280 to 720, 1920 to 1080, 1920 to 800)) {
            val plan = film(width, height)
            assertTrue(plan.upscales)
            assertFalse("$width x $height", plan.twice)
            assertEquals(width * 2 to height * 2, size(plan))
            assertEquals(film(width, height, twice = false).steps.map { it.fragment }, plan.steps.map { it.fragment })
        }
        val eased = film(854, 480, twice = false)
        assertFalse("not on a device that couldn't keep up", eased.twice)
        assertEquals(1708 to 960, size(eased))
    }

    @Test
    fun onlyAsFarAsTheScreenGoes() {
        val phone = film(854, 480, 2340, 1080)
        assertFalse("doubled, it's nearly the screen's size", phone.twice)
        assertTrue(phone.upscales)
        assertFalse("already the screen's size", film(960, 540, 1000, 560).upscales)
    }

    @Test
    fun animeToo() {
        val plan = UpscalePlan.build(Upscaler.chain(anime, animeAgain, 854, 480), UpscalePlan.Path.RGB, false, 854, 480, 2960, 1848)
        assertTrue(plan.twice)
        assertEquals(2960 to 1664, size(plan))
    }
}
