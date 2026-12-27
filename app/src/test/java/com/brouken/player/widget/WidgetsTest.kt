package com.brouken.player.widget

import android.app.Application
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationListenerService
import java.time.Duration

/** Which widget shows what plays, how a poster is laid out, and that the listener is asked for when it's missing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetsTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private fun plays(name: String, category: Int, title: String, album: String?, width: Int, height: Int) {
        val info = PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply { packageName = name; this.category = category; this.name = name }
        }
        shadowOf(app.packageManager).installPackage(info)
        val controller = MediaController(app, MediaSession(app, name).sessionToken)
        shadowOf(controller).setPackageName(name)
        shadowOf(controller).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album).putString(MediaMetadata.METADATA_KEY_ARTIST, "Someone")
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)).build())
        shadowOf(controller).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(controller)
    }

    private fun widget(id: Int, kind: Int) = shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(id,
        AppWidgetProviderInfo().apply { provider = PrismWidgets.provider(app, kind) })

    @Before
    fun fresh() {
        MediaListener.connected = false
        ShadowNotificationListenerService.reset()
    }

    @Test
    fun musicIsMusicWhateverItsPicture() {
        widget(1, PrismWidgets.MUSIC)
        widget(2, PrismWidgets.VIDEO)
        plays("a.music.app", ApplicationInfo.CATEGORY_AUDIO, "A Song", null, 1280, 720)
        assertEquals("A Song", MediaSessions.music(app)?.title)
        assertNull(MediaSessions.video(app))
    }

    @Test
    fun anAlbumIsMusic() {
        widget(1, PrismWidgets.MUSIC)
        widget(2, PrismWidgets.VIDEO)
        plays("any.app", ApplicationInfo.CATEGORY_UNDEFINED, "A Song", "An Album", 1280, 720)
        assertEquals("A Song", MediaSessions.music(app)?.title)
    }

    @Test
    fun aVideoGoesToTheVideoWidgetWhenThereIsOne() {
        widget(1, PrismWidgets.MUSIC)
        plays("video.app", ApplicationInfo.CATEGORY_VIDEO, "A Clip", null, 1280, 720)
        assertEquals("nowhere else to show it", "A Clip", MediaSessions.music(app)?.title)
        widget(2, PrismWidgets.VIDEO)
        assertNull(MediaSessions.music(app))
        assertEquals("A Clip", MediaSessions.video(app)?.title)
    }

    @Test
    fun theListenerIsAskedForWhenItIsMissing() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(MediaSessions.listener(app), true)
        var ended = 0
        MediaSessions.ensure(app) { ended++ }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
        assertEquals("no widget: nothing to follow", 0, ShadowNotificationListenerService.getRebindRequestCount())
        widget(1, PrismWidgets.MUSIC)
        MediaSessions.ensure(app) { ended++ }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
        assertEquals(1, ShadowNotificationListenerService.getRebindRequestCount())
        MediaListener.connected = true
        MediaSessions.ensure(app) { ended++ }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(80))
        assertEquals("connected: left alone", 1, ShadowNotificationListenerService.getRebindRequestCount())
        assertEquals(3, ended)
    }

    /** TMDB's list of a title's pictures: the ones with its name on them, in the device's language first. */
    @Test
    fun theWidePosterHasTheTitleOnIt() {
        fun picture(path: String, language: String?, ratio: Double) = org.json.JSONObject().put("file_path", path)
            .put("iso_639_1", language ?: org.json.JSONObject.NULL).put("aspect_ratio", ratio)
        val images = org.json.JSONObject()
            .put("backdrops", org.json.JSONArray().put(picture("/plain.jpg", null, 1.78)).put(picture("/en.jpg", "en", 1.78)).put(picture("/en2.jpg", "en", 1.78)).put(picture("/de.jpg", "de", 1.78)))
            .put("logos", org.json.JSONArray().put(picture("/logo.svg", "en", 3.0)).put(picture("/logo.png", "en", 3.0)))
        val english = com.brouken.player.tracker.TrackerOnline.pickWide(images, listOf("en"))
        assertEquals("/en.jpg", english.titled)
        assertEquals("/plain.jpg", english.plain)
        assertEquals("/logo.png", english.logo)
        assertEquals("/de.jpg", com.brouken.player.tracker.TrackerOnline.pickWide(images, listOf("de", "en")).titled)
        assertEquals("/en.jpg", com.brouken.player.tracker.TrackerOnline.pickWide(images, listOf("fr", "en")).titled)
    }

    @Test
    fun aPosterKeepsItsShape() {
        val beside = PrismWidgets.Plan.of(true, true, 507f, 182f, 1f)
        assertEquals(PrismWidgets.Plan.WIDE, beside.type)
        assertEquals(150f, beside.artHeight, .1f)
        assertEquals(100f, beside.artWidth, .1f)
        assertEquals(PrismWidgets.Plan.COVER, PrismWidgets.Plan.of(true, true, 300f, 300f, 1f).type)
        assertEquals(PrismWidgets.Plan.COVER, PrismWidgets.Plan.of(true, true, 260f, 420f, 1f).type)
        // (the tablet held sideways: nearly square, and the whole wide picture on top)
        val square = PrismWidgets.Plan.of(true, false, 343f, 342f, 1f)
        assertEquals(PrismWidgets.Plan.BIG, square.type)
        assertEquals(311f, square.artWidth, .1f)
        assertEquals(311f * 9 / 16, square.artHeight, .1f)
        val frame = PrismWidgets.Plan.of(true, false, 507f, 182f, 1f)
        assertTrue("a frame of the video stays wide", frame.artWidth > frame.artHeight * 1.7f)
    }
}
