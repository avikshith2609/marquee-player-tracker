package com.brouken.player

import android.app.Activity
import android.app.Application
import android.provider.Settings
import android.view.WindowManager
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** "Video brightness": which videos it's for, and how much brighter the screen gets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class VideoBrightnessTest {

    private val saved get() = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())

    @Test
    fun `off, for HDR, or for all`() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        assertFalse("off by itself", prefs.brighten(true) || prefs.brighten(false))
        prefs.videoBrightness = "hdr"
        assertTrue(prefs.brighten(true))
        assertFalse(prefs.brighten(false))
        prefs.videoBrightness = "bright"
        assertTrue(prefs.brighten(true) && prefs.brighten(false))
    }

    @Test
    fun `the switch there was before is carried over, once`() {
        saved.edit().putBoolean("hdrBrightness", true).commit()
        assertEquals("hdr", Prefs(RuntimeEnvironment.getApplication()).videoBrightness)
        assertFalse(saved.contains("hdrBrightness"))
        saved.edit().putString(Prefs.VIDEO_BRIGHTNESS, "normal").commit()
        assertEquals("normal", Prefs(RuntimeEnvironment.getApplication()).videoBrightness)
        saved.edit().remove(Prefs.VIDEO_BRIGHTNESS).putBoolean("hdrBrightness", false).commit()
        assertEquals("normal", Prefs(RuntimeEnvironment.getApplication()).videoBrightness)
    }

    @Test
    fun `brighter than the screen is, and back to its own`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val control = BrightnessControl(activity)
        fun device(level: Int) = Settings.System.putInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, level)
        for (own in listOf(10, 60, 128, 200)) {
            device(own)
            control.setLevel(control.brighterThan(-1))
            assertTrue("$own", activity.window.attributes.screenBrightness > own / 255f + 0.03f)
        }
        device(255)
        control.setLevel(control.brighterThan(-1))
        assertEquals("already at the top", 1f, activity.window.attributes.screenBrightness, 0.001f)
        assertEquals("than what was set by hand", 15, control.brighterThan(10))
        control.setLevel(-1)
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE, activity.window.attributes.screenBrightness, 0f)
    }
}
