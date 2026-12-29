package com.brouken.player.picture

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Mirror light around a picture with bars on all sides (4:3, smaller than the screen): its corners aren't left black. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AmbientMirrorTest {

    private val width = 1400
    private val height = 760

    /** The light on black, around a picture with a colour of its own in each quarter. */
    private fun light(video: RectF): Bitmap {
        val picture = Bitmap.createBitmap(200, 150, Bitmap.Config.ARGB_8888)
        Canvas(picture).apply {
            fun quarter(x: Int, y: Int, color: Int) = save().also {
                clipRect(x, y, x + 100, y + 75)
                drawColor(color)
                restoreToCount(it)
            }
            quarter(0, 0, Color.RED)
            quarter(100, 0, Color.GREEN)
            quarter(0, 75, Color.BLUE)
            quarter(100, 75, Color.WHITE)
        }
        val view = AmbientLightView(RuntimeEnvironment.getApplication())
        view.configure(AmbientLightView.MIRROR, 100, 100, false)
        fun field(name: String) = AmbientLightView::class.java.getDeclaredField(name).apply { isAccessible = true }
        (field("video").get(view) as RectF).set(video)
        field("sharp").set(view, picture)
        (field("sharpPicture").get(view) as Rect).set(0, 0, 200, 150)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out).apply { drawColor(Color.BLACK) }
        val f = Float::class.javaPrimitiveType
        AmbientLightView::class.java.getDeclaredMethod("drawMirror", Canvas::class.java, f, f, f, f).apply { isAccessible = true }
            .invoke(view, canvas, video.left, video.top, width - video.right, height - video.bottom)
        return out
    }

    private fun Bitmap.light(x: Int, y: Int) = getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) }

    @Test
    fun `each corner goes on from the reflections beside it`() {
        val video = RectF(300f, 80f, 1100f, 680f)
        val lit = light(video)
        for ((x, away, side) in listOf(Triple(299, -1, "left"), Triple(1100, 1, "right"))) {
            // Down the border between the side's reflection and the corner's: no step anywhere along it
            for (out in listOf(2, 60, 140, 220)) {
                val at = x + away * out
                assertEquals("$side, top, $out out", lit.light(at, 84), lit.light(at, 76), 50)
                assertEquals("$side, bottom, $out out", lit.light(at, 675), lit.light(at, 683), 50)
            }
        }
        // And along the border with the reflections above and below
        for (y in listOf(70, 40, 690, 720)) {
            assertEquals("left, $y", lit.light(303, y), lit.light(296, y), 50)
            assertEquals("right, $y", lit.light(1096, y), lit.light(1103, y), 50)
        }
        assertTrue("lit", lit.light(290, 74) > 120)
        val topLeft = lit.getPixel(290, 74)
        assertTrue("in the colour of the picture's corner", Color.red(topLeft) > 120 && Color.green(topLeft) + Color.blue(topLeft) < 20)
        for ((x, y) in listOf(2 to 2, 1397 to 2, 2 to 757, 1397 to 757)) assertTrue("gone at the screen's corners", lit.light(x, y) < 12)
    }

    @Test
    fun `with bars at the sides only, there are no corners`() {
        val lit = light(RectF(193f, 0f, 1207f, 760f))
        assertTrue(lit.light(180, 5) > 120)
        assertTrue(lit.light(1220, 755) > 120)
        assertTrue(lit.light(3, 380) < 12)
    }

    private fun assertEquals(message: String, expected: Int, actual: Int, give: Int) =
        assertEquals(message, expected.toDouble(), actual.toDouble(), give.toDouble())
}
