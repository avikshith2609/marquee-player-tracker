package com.brouken.player.subtitle

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The box behind the subtitles, drawn by Media3's own subtitle view: wider than the text, and under it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubtitleBackgroundTest {

    private class Drawn(val box: IntRange, val white: IntRange, val whitePixels: Int)

    private fun draw(edge: Int, embedded: Boolean, background: Int): Drawn {
        val view = SubtitleView(RuntimeEnvironment.getApplication())
        view.setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, edge, Color.RED, Typeface.DEFAULT))
        view.setApplyEmbeddedStyles(embedded)
        view.setCues(SubtitleBackground.behind(listOf(Cue.Builder().setText("Hello there").build()), background, edge))
        view.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(450, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 800, 450)
        val picture = Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture).apply { drawColor(Color.GREEN) })
        var boxFrom = 800; var boxTo = -1; var whiteFrom = 800; var whiteTo = -1; var whites = 0
        for (y in 0 until 450) for (x in 0 until 800) when (picture.getPixel(x, y)) {
            Color.BLUE -> { boxFrom = minOf(boxFrom, x); boxTo = maxOf(boxTo, x) }
            Color.WHITE -> { whiteFrom = minOf(whiteFrom, x); whiteTo = maxOf(whiteTo, x); whites++ }
        }
        return Drawn(boxFrom..boxTo, whiteFrom..whiteTo, whites)
    }

    @Test
    fun aBoxWiderThanItsText() {
        val plain = draw(CaptionStyleCompat.EDGE_TYPE_NONE, true, Color.TRANSPARENT)
        assertTrue("no box", plain.box.isEmpty())
        for (edge in listOf(CaptionStyleCompat.EDGE_TYPE_NONE, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, CaptionStyleCompat.EDGE_TYPE_RAISED)) for (embedded in listOf(true, false)) {
            val drawn = draw(edge, embedded, Color.BLUE)
            val name = "edge $edge, embedded $embedded"
            assertTrue("$name: ${drawn.box} around ${drawn.white}", drawn.box.first < drawn.white.first - 2 && drawn.box.last > drawn.white.last + 2)
            val sides = (drawn.white.first - drawn.box.first) - (drawn.box.last - drawn.white.last)
            assertTrue("$name: as wide on both sides ($sides)", sides in -4..4)
            assertEquals("$name: the text is over it", plain.whitePixels.toDouble(), drawn.whitePixels.toDouble(), plain.whitePixels * 0.15)
        }
    }

    @Test
    fun nothingChangedWithoutABackground() {
        val cues = listOf(Cue.Builder().setText("Hello").build())
        assertSame(cues, SubtitleBackground.behind(cues, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE))
        val picture = Cue.Builder().setBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)).build()
        assertSame(picture, SubtitleBackground.behind(listOf(picture), Color.BLUE, CaptionStyleCompat.EDGE_TYPE_NONE)[0])
    }
}
