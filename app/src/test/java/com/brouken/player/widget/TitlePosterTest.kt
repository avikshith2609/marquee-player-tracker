package com.brouken.player.widget

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import com.brouken.player.tracker.Title
import com.brouken.player.tracker.TrackerStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** The video widget's poster: there for every video of a known title, not just the first one. Titles are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TitlePosterTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val find = TitlePoster.finder

    @Before
    fun fresh() {
        TrackerStore.init(app)
        for (entry in TrackerStore.allEntries()) TrackerStore.remove(entry.title.id)
        TitlePoster.waits = longArrayOf(0, 30, 30)
        LiveFrame.set(null)
    }

    @After
    fun back() {
        TitlePoster.finder = find
    }

    private fun picture(width: Int = 1280) = Bitmap.createBitmap(width, width * 9 / 16, Bitmap.Config.ARGB_8888)

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(what, System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun plays(video: String, name: String?, series: Boolean = true, online: Boolean = false, key: String = video) =
        TitlePoster.start(app, video, name, null, series, null, -1, online) { TitlePoster.keep(app, key) }

    private fun entry(key: String, title: String, detail: String) = WatchHistory.Entry(key, title, detail, 1000, 2000, false, null)

    @Test
    fun aFailedTryIsNotTheLast() {
        val tries = AtomicInteger()
        TitlePoster.finder = { _, _ -> if (tries.incrementAndGet() < 3) throw java.io.IOException("busy") else TitlePoster.Found("tv:tt1", picture()) }
        plays("http://a/1", "First Show")
        assertTrue("no frame in its place at first", TitlePoster.looking())
        waitFor("the third try") { TitlePoster.playing() != null }
        assertEquals(3, tries.get())
        assertFalse(TitlePoster.looking())
    }

    @Test
    fun theSecondVideoHasOneToo() {
        TitlePoster.save(app, "tv:tt0000011", picture())
        TitlePoster.save(app, "movie:tt0000012", picture(640))
        for ((id, type, name) in listOf(Triple("tt0000011", Title.TV, "First Show!"), Triple("tt0000012", Title.MOVIE, "Second: The Film"))) {
            TrackerStore.putTitle(Title("$type:$id", type, null, id, name))
            TrackerStore.setList("$type:$id", TrackerStore.WATCHLIST)
        }
        plays("http://a/s1e1", "First Show", key = "s1e1")
        waitFor("the first") { TitlePoster.playing()?.width == 1280 }
        plays("http://a/film", "Second The Film", series = false, key = "film")
        assertNull("not the first one's", TitlePoster.playing())
        waitFor("the second") { TitlePoster.playing()?.width == 640 }
        assertEquals(640, TitlePoster.kept(app, entry("film", "Second The Film", ""))?.width)
        // (the next episode, whose address is another; nothing is asked online)
        plays("http://a/s1e2", "First Show", key = "s1e2")
        waitFor("the first again") { TitlePoster.playing()?.width == 1280 }
        assertEquals(1280, TitlePoster.kept(app, entry("s1e2", "First Show", "S1 E2"))?.width)
        assertEquals("known by its name", 1280, TitlePoster.kept(app, entry("another link", "First Show", "S1 E3"))?.width)
        assertNull(TitlePoster.kept(app, entry("other", "Someone's Holiday", "")))
    }

    @Test
    fun theVideoKnownBetterKeepsItsPoster() {
        val poster = picture()
        TitlePoster.finder = { _, w -> if (w.year == null) TitlePoster.Found("movie:tt2", poster) else null }
        plays("http://a/2", "A Film", series = false)
        waitFor("found") { TitlePoster.playing() != null }
        TitlePoster.start(app, "http://a/2", "A Film", "2021", false, null, -1, false) { }
        assertSame(poster, TitlePoster.playing())
        plays("http://a/3", null)
        assertNull("no title", TitlePoster.playing())
        assertFalse(TitlePoster.looking())
    }

    @Test
    fun continueWatchingGetsItsPosterLater() {
        plays("http://a/none", null)
        WatchHistory.record(app, entry("k9", "Late Show", "S2 E4"))
        val asked = AtomicInteger()
        TitlePoster.finder = { context, w ->
            asked.incrementAndGet()
            assertTrue(w.series)
            TitlePoster.save(context, "tv:tt9", picture())
            TitlePoster.Found("tv:tt9", picture())
        }
        assertNull(TitlePoster.kept(app, WatchHistory.latest(app)!!))
        waitFor("looked for") { asked.get() > 0 }
        waitFor("kept") { TitlePoster.kept(app, WatchHistory.latest(app)!!) != null }
        assertEquals(1, asked.get())
    }

    @Test
    fun theLibraryKnowsWhichItIs() {
        fun add(id: String, type: String, name: String, date: String) {
            TrackerStore.putTitle(Title("$type:$id", type, null, id, name, releaseDate = date))
            TrackerStore.setList("$type:$id", TrackerStore.WATCHLIST)
        }
        add("tt0000021", Title.MOVIE, "Same Name", "1984-01-01")
        add("tt0000022", Title.MOVIE, "Same Name", "2021-01-01")
        add("tt0000023", Title.TV, "Numberless", "2010-01-01")
        fun known(name: String, year: String?, series: Boolean) = TitlePoster.library(TitlePoster.Wanted("v", name, year, series))?.imdb
        assertEquals("tt0000022", known("Same.Name".replace('.', ' '), "2021", false))
        assertNull("either of two", known("Same Name", null, false))
        assertEquals("an episode sent without its number", "tt0000023", known("numberless", null, false))
        assertNull(known("Same Name", null, true))
        assertNull(known("Numb", null, true))
    }

    /** Playing in Marquee: the poster, not a frame of the video nor the picture in the file. */
    @Test
    fun aFrameNeverReplacesThePoster() {
        val controller = MediaController(app, MediaSession(app, "own").sessionToken)
        shadowOf(controller).setPackageName(app.packageName)
        shadowOf(controller).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Third Show · S01E01").build())
        shadowOf(controller).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(controller)
        val poster = picture()
        val frame = picture(320)
        val gate = java.util.concurrent.CountDownLatch(1)
        TitlePoster.finder = { _, _ -> gate.await(); TitlePoster.Found("tv:tt3", poster) }
        plays("http://a/s3", "Third Show")
        LiveFrame.set(frame)
        assertNull("not while it's looked for", MediaSessions.video(app)!!.art)
        gate.countDown()
        waitFor("found") { TitlePoster.playing() != null }
        LiveFrame.set(frame)
        assertSame(poster, MediaSessions.video(app)!!.art)
        plays("http://a/home", null)
        assertSame("no known title", frame, MediaSessions.video(app)!!.art)
    }

    @Test
    fun onlyTheLastOnesAreKept() = runBlocking {
        for (i in 1..20) TitlePoster.save(app, "movie:tt$i", picture(64))
        val folder = java.io.File(app.filesDir, "widget_wide")
        assertEquals(16, folder.listFiles()!!.size)
        assertNotNull(folder.listFiles()!!.firstOrNull { it.name == "movie_tt20.jpg" })
    }
}
