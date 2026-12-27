package com.brouken.player.widget

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.util.Base64
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w1056dp-h1691dp-xlarge-port-night-hdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetPreviewTest {
    @Test
    fun pictures() {
        val app: Context = RuntimeEnvironment.getApplication()
        val entry = WatchHistory.Entry("key", "South Park", "S10 E9", 11_000, 1_283_000, false, null)
        WatchHistory.record(app, entry)
        TitlePoster.start("video")
        TitlePoster.find(app, "video", "tt0121955", -1, true) { TitlePoster.keep(app, "key") }
        val end = System.currentTimeMillis() + 30_000
        while (TitlePoster.playing() == null && System.currentTimeMillis() < end) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() }
        println("SHOTBEGIN poster ${TitlePoster.playing()?.width}x${TitlePoster.playing()?.height} kept=${TitlePoster.kept(app, "key") != null}")
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        for ((name, w, h) in listOf(Triple("wide", 507f, 182f), Triple("square", 343f, 342f), Triple("tall", 300f, 380f), Triple("small", 280f, 270f), Triple("strip", 360f, 80f), Triple("big", 520f, 330f))) {
            val views = PrismWidgets.preview(app, PrismWidgets.VIDEO, SizeF(w, h), WidgetLook.standard().withVisible(false))
            val box = FrameLayout(a)
            val v = views.apply(a, box)
            box.addView(v)
            val d = a.resources.displayMetrics.density
            val pw = (w * d).toInt(); val ph = (h * d).toInt()
            box.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
            box.layout(0, 0, pw, ph)
            val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.drawColor(0xFF3A3F36.toInt()); box.draw(c)
            val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 88, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP).chunked(3000).forEach { println("SHOTDATA $name $it") }
        }
    }
}
