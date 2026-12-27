package com.brouken.player.tracker

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What the player finishes, marked in a made-up library, and taken back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class FinishedTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun library() {
        TrackerStore.init(app)
        for (entry in TrackerStore.allEntries()) TrackerStore.remove(entry.title.id)
        TrackerStore.putTitle(Title("tv:tt0000001", Title.TV, 11, "tt0000001", "A Show"))
        TrackerStore.putEpisodes("tv:tt0000001", (1..8).map { Episode(1, it, "Part $it", airDate = "2020-01-0$it") }, true)
        TrackerStore.setList("tv:tt0000001", TrackerStore.WATCHLIST)
        TrackerStore.putTitle(Title("movie:tt0000002", Title.MOVIE, 12, "tt0000002", "A Film"))
        TrackerStore.setList("movie:tt0000002", TrackerStore.WATCHLIST)
    }

    private fun undo(mark: Finished.Mark) {
        Finished.undo(listOf(mark))
        val done = CountDownLatch(1)
        // (on the same thread, after it)
        val io = TrackerStore::class.java.getDeclaredField("io").apply { isAccessible = true }.get(TrackerStore) as java.util.concurrent.Executor
        io.execute { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun anEpisode() {
        val mark = Finished.episode(app, "tt0000001", null, null, 1, 3, false)!!
        assertEquals("A Show S1 E3", mark.label)
        assertTrue(TrackerStore.watched("tv:tt0000001").containsKey(1 to 3))
        assertEquals(TrackerStore.TRACKING, TrackerStore.list("tv:tt0000001"))
        assertNull("marked once", Finished.episode(app, "tt0000001", null, null, 1, 3, true))
        assertNull("no such episode", Finished.episode(app, "tt0000001", null, null, 4, 40, true))
        undo(mark)
        assertTrue(TrackerStore.watched("tv:tt0000001").isEmpty())
        assertEquals(TrackerStore.WATCHLIST, TrackerStore.list("tv:tt0000001"))
    }

    @Test
    fun aMovie() {
        val mark = Finished.movie(app, null, 12, null, 100, false)!!
        assertEquals(TrackerStore.WATCHED, TrackerStore.list("movie:tt0000002"))
        assertTrue(TrackerStore.entry("movie:tt0000002")!!.watchedAt > 0)
        undo(mark)
        assertEquals(TrackerStore.WATCHLIST, TrackerStore.list("movie:tt0000002"))
        assertNull("an episode without its number isn't a movie", Finished.movie(app, "tt0000001", null, null, 100, true))
    }

    @Test
    fun notInTheLibrary() {
        assertNull("only its name was looked up", Finished.movie(app, "tt0000003", null, "Another", 100, false))
        assertNull("too short for a movie", Finished.movie(app, "tt0000003", null, "Another", 20, true))
        val mark = Finished.movie(app, "tt0000003", null, "Another", 100, true)
        assertNotNull(mark)
        assertEquals(TrackerStore.WATCHED, TrackerStore.list("movie:tt0000003"))
        undo(mark!!)
        assertNull(TrackerStore.list("movie:tt0000003"))
    }
}
