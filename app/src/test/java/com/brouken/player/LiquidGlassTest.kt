package com.brouken.player

import android.app.Activity
import android.app.Application
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The dock's glass shows the picture from the moment it slides in: it was black until the next video frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LiquidGlassTest {

    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private var redrawn = 0

    private fun host(glass: LiquidGlassDrawable): View {
        val view = object : View(activity) {
            override fun invalidateDrawable(drawable: Drawable) {
                super.invalidateDrawable(drawable)
                if (drawable === glass) redrawn++
            }
        }
        view.background = glass
        val root = FrameLayout(activity).apply { addView(view) }
        activity.setContentView(root)
        root.layout(0, 0, 1000, 600)
        view.layout(100, 450, 900, 560)
        redrawn = 0
        return view
    }

    @Test
    fun `sliding in, the dock sees what's behind the place it slides to`() {
        val glass = LiquidGlassDrawable.dock(activity, 30f)
        val dock = host(glass)
        val rest = glass.seenFrom(dock).copyOf()
        for (below in listOf(300f, 171.4f, 12.6f, 0f)) {
            dock.translationY = below
            assertArrayEquals("$below", rest, glass.seenFrom(dock))
            glass.follow(dock)
        }
        assertEquals("nothing to draw again on the way", 0, redrawn)
    }

    @Test
    fun `laid out elsewhere, it's drawn again`() {
        val glass = LiquidGlassDrawable.dock(activity, 30f)
        val dock = host(glass)
        glass.follow(dock)
        assertEquals("not drawn yet", 0, redrawn)
        glass.seenFrom(dock)
        dock.offsetTopAndBottom(-40)
        redrawn = 0
        glass.follow(dock)
        assertEquals(1, redrawn)
        glass.seenFrom(dock)
        glass.follow(dock)
        assertEquals(1, redrawn)
    }

    @Test
    fun `glass that's put in place by moving it sees where it is`() {
        val glass = LiquidGlassDrawable.regular(activity, GlassDrawable.SHAPE_CAPSULE, 0f)
        val bubble = host(glass)
        val at = glass.seenFrom(bubble).copyOf()
        bubble.translationX = 200f
        assertEquals(at[0] + 200, glass.seenFrom(bubble)[0])
    }
}
