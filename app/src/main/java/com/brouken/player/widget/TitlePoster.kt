package com.brouken.player.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.brouken.player.info.TitleLookup
import com.brouken.player.tracker.Match
import com.brouken.player.tracker.Title
import com.brouken.player.tracker.TrackerOnline
import com.brouken.player.tracker.TrackerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import kotlin.math.abs

/**
 * The wide poster of the movie or show playing (its artwork with its name on it), for the video widget. The posters
 * of the last titles are kept on the device: another episode, or going back to a show, needs no connection. One
 * that couldn't be had (the connection is busy just as a video starts) is asked for again while the video plays,
 * and for Continue watching. Only a video that's no known title has none (the widget shows its frame).
 */
object TitlePoster {

    private const val STORE = "prism_watch_history"
    /** Which title a name was found to be. */
    private const val NAMES = "prism_poster_names"
    private const val WIDTH = 900
    private const val KEPT = 16
    /** This long the widget waits for the poster before it shows a frame of the video. */
    private const val PATIENCE_MS = 8_000L
    /** Continue watching without its poster: looked for again after this long, and so many times in all. */
    private const val AGAIN_MS = 10 * 60_000L
    private const val TIMES = 4

    /** The waits before each try. */
    internal var waits = longArrayOf(0, 4_000, 15_000, 60_000, 180_000)

    /** How it's looked for (the tests have their own way). */
    internal var finder: suspend (Context, Wanted) -> Found? = ::find

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    /** What a video is: its address, its name (or none), and the ids sent with it. */
    class Wanted(
        val video: String,
        val name: String,
        val year: String?,
        val series: Boolean,
        val imdb: String? = null,
        val tmdb: Int? = null,
        /** Its name may be looked up online (one the library doesn't know). */
        val online: Boolean = true,
    ) {
        val known get() = name.isNotBlank() || imdb != null || tmdb != null
        internal val byName get() = (if (series) "tv|" else "movie|${year.orEmpty()}|") + TitleLookup.normalize(name)
        internal fun same(o: Wanted) = video == o.video && byName == o.byName && imdb == o.imdb && tmdb == o.tmdb && online == o.online
    }

    /** A title's poster, and the title's id. */
    class Found(val id: String, val bitmap: Bitmap)

    @Volatile
    private var wanted: Wanted? = null

    @Volatile
    private var poster: Found? = null

    @Volatile
    private var lookingUntil = 0L
    private var looking: Job? = null

    /** A video plays (or the same one again, or it's known better by now which it is): its poster is looked for. On the main thread. */
    @JvmStatic
    fun start(context: Context, video: String, name: String?, year: String?, series: Boolean, imdb: String?, tmdb: Int, online: Boolean, found: Runnable) {
        val app = context.applicationContext
        val now = Wanted(video, name.orEmpty(), year, series, imdb, tmdb.takeIf { it > 0 }, online)
        val before = wanted
        if (before != null && before.same(now) && (poster != null || looking?.isActive == true)) return
        // (the same video, known better: the poster it has stays until there's the right one)
        if (before?.video != video) poster = null
        wanted = now
        looking?.cancel()
        if (!now.known) {
            lookingUntil = 0
            return
        }
        store(app).edit().putBoolean("wideOnline", online).apply()
        lookingUntil = SystemClock.elapsedRealtime() + PATIENCE_MS
        main.postDelayed({ if (wanted === now && poster == null) PrismWidgets.refresh(app, PrismWidgets.VIDEO) }, PATIENCE_MS + 100)
        looking = look(app, now, waits) { result ->
            if (wanted === now) {
                if (result != null) poster = result
                lookingUntil = 0
                if (result != null) found.run()
                PrismWidgets.refresh(app, PrismWidgets.VIDEO)
            }
        }
    }

    /** Tries until there's a poster. [told], on the main thread: after the first try, and once there is one. */
    private fun look(app: Context, w: Wanted, waits: LongArray, told: (Found?) -> Unit): Job = scope.launch {
        for ((i, wait) in waits.withIndex()) {
            delay(wait)
            val result = try {
                finder(app, w)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
            if (result != null || i == 0) withContext(Dispatchers.Main) { told(result) }
            if (result != null) return@launch
        }
    }

    /** The poster of the video playing, if it's there. */
    @JvmStatic
    fun playing(): Bitmap? = poster?.bitmap?.takeIf { !it.isRecycled }

    /** It's being looked for, for the first moments: no frame of the video meanwhile. */
    @JvmStatic
    fun looking(): Boolean = poster == null && SystemClock.elapsedRealtime() < lookingUntil

    /** The poster playing is also the one of what's kept as [key] in the watch history. */
    @JvmStatic
    fun keep(context: Context, key: String?) {
        val id = poster?.id ?: return
        if (key != null) store(context).edit().putString("wideKey", key).putString("wideId", id).apply()
    }

    /**
     * The poster of what was watched last: the one kept with it, or else the one its name is known by. With none,
     * it's looked for, and the widget drawn again once it's there. Reads files.
     */
    @JvmStatic
    fun kept(context: Context, entry: WatchHistory.Entry): Bitmap? {
        val app = context.applicationContext
        val store = store(app)
        if (store.getString("wideKey", null) == entry.key) store.getString("wideId", null)?.let { cached(app, it) }?.let { return it }
        val series = EPISODE.matches(entry.detail)
        val w = Wanted(entry.key, entry.title, entry.detail.takeIf { YEAR.matches(it) }, series, online = store.getBoolean("wideOnline", true))
        names(app).getString(w.byName, null)?.let { cached(app, it) }?.let { return it }
        // (a file of one's own named like a movie is one as well; its frame is shown until that's known)
        main.post { seek(app, entry.key, w) }
        return null
    }

    private var soughtAt = -AGAIN_MS

    private fun seek(app: Context, key: String, w: Wanted) {
        val store = store(app)
        val now = SystemClock.elapsedRealtime()
        val times = if (store.getString("soughtKey", null) == key) store.getInt("soughtTimes", 0) else 0
        if (times >= TIMES || times > 0 && now - soughtAt < AGAIN_MS || looking?.isActive == true) return
        soughtAt = now
        store.edit().putString("soughtKey", key).putInt("soughtTimes", times + 1).apply()
        look(app, w, longArrayOf(0)) { result ->
            if (result != null) {
                if (WatchHistory.latest(app)?.key == key) store.edit().putString("wideKey", key).putString("wideId", result.id).apply()
                PrismWidgets.refresh(app, PrismWidgets.VIDEO)
            }
        }
    }

    private val EPISODE = Regex("(?i)S\\d+ ?E\\d+.*")
    private val YEAR = Regex("\\d{4}")

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private fun names(context: Context) = context.getSharedPreferences(NAMES, Context.MODE_PRIVATE)

    // ---- Which title it is

    /** The first of the ways to know the title that leads to a poster: its ids, its name before, the library, the databases. */
    internal suspend fun find(app: Context, w: Wanted): Found? {
        TrackerStore.init(app)
        TitleLookup.init(app)
        val type = if (w.series) Title.TV else Title.MOVIE
        if (w.imdb != null || w.tmdb != null) {
            art(app, w, TrackerOnline.resolve(app, Title(Title.idOf(type, w.imdb, w.tmdb), type, w.tmdb, w.imdb, w.name)))?.let { return it }
        }
        if (w.name.isBlank()) return null
        names(app).getString(w.byName, null)?.let { id -> cached(app, id)?.let { return Found(id, it) } }
        library(w)?.let { title -> art(app, w, title)?.let { return it } }
        if (!w.online) return null
        withContext(Dispatchers.Main) { TitleLookup.findMeta(w.name, w.year, w.series) }?.let { meta ->
            val title = TrackerOnline.resolve(app, Title(Title.idOf(type, meta.imdbId, null), type, null, meta.imdbId, meta.name))
            art(app, w, title)?.let { return it }
        }
        // (an episode sent without its number isn't found among the movies)
        val results = TrackerOnline.search(app, w.name, if (w.series) TrackerOnline.Kind.TV else TrackerOnline.Kind.ALL).map { it.title }.filter { fits(w, it) }
        return results.firstOrNull { it.type == type }?.let { art(app, w, it) } ?: results.firstOrNull { it.type != type }?.let { art(app, w, it) }
    }

    /** The title of the library with that name, if there's just one. */
    internal fun library(w: Wanted): Title? {
        val same = TrackerStore.allEntries().map { it.title }.filter { fits(w, it) }
        val type = if (w.series) Title.TV else Title.MOVIE
        return same.filter { it.type == type }.ifEmpty { same }.singleOrNull()
    }

    private fun fits(w: Wanted, title: Title): Boolean {
        if (w.series && !title.isShow || TrackerOnline.matches(w.name, title) < Match.SAME) return false
        val year = w.year?.toIntOrNull() ?: return true
        val released = title.year?.toIntOrNull() ?: return true
        // (in a show's name it's often the episode's year)
        return if (title.isShow) released <= year + 1 else abs(released - year) <= 1
    }

    // ---- Its poster

    /** The title's poster, from the device or the databases. */
    private fun art(app: Context, w: Wanted, title: Title): Found? {
        val id = Title.idOf(title.type, title.imdb, title.tmdb)
        val bitmap = cached(app, id) ?: run {
            val art = TrackerOnline.wide(app, title)
            val made = download(art.titled, "w1280") ?: download(art.plain, "w1280")?.let { named(it, download(art.logo, "w500")) } ?: return null
            save(app, id, made)
            made
        }
        if (w.name.isNotBlank()) names(app).edit().putString(w.byName, id).apply()
        return Found(id, bitmap)
    }

    private fun folder(context: Context) = File(context.filesDir, "widget_wide")

    private fun file(context: Context, id: String) = File(folder(context), id.replace(Regex("[^A-Za-z0-9]"), "_") + ".jpg")

    private fun cached(context: Context, id: String): Bitmap? {
        val file = file(context, id).takeIf { it.isFile } ?: return null
        return try {
            BitmapFactory.decodeFile(file.path)?.also { file.setLastModified(System.currentTimeMillis()) }
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /** Keeps it, and only the ones shown last. */
    @Synchronized
    internal fun save(app: Context, id: String, bitmap: Bitmap) {
        folder(app).mkdirs()
        val file = file(app, id)
        val temp = File(file.path + ".tmp")
        temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        temp.renameTo(file)
        folder(app).listFiles().orEmpty().filter { it != file }.sortedByDescending { it.lastModified() }.drop(KEPT - 1).forEach { it.delete() }
        val names = names(app)
        val gone = names.all.filterValues { it is String && !file(app, it).isFile }.keys
        if (gone.isNotEmpty()) names.edit().apply { gone.forEach { remove(it) } }.apply()
        // (the single ones of versions 1.0.186 and 1.0.189)
        File(app.filesDir, "widget_poster.jpg").delete()
        File(app.filesDir, "widget_wide.jpg").delete()
    }

    private fun download(path: String?, size: String): Bitmap? {
        val address = TrackerOnline.image(path, size) ?: return null
        val bytes = try {
            TitleLookup.client.newCall(Request.Builder().url(address).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
        } catch (_: Exception) {
            null
        } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= WIDTH) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** The plain picture with the title's logo on it, at the lower left over a little shade. */
    internal fun named(picture: Bitmap, logo: Bitmap?): Bitmap {
        if (logo == null || logo.width < 2 || logo.height < 2) return picture
        val w = picture.width.toFloat()
        val h = picture.height.toFloat()
        val out = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(picture, 0f, 0f, null)
        val shade = Paint().apply { shader = LinearGradient(0f, h * 0.4f, 0f, h, 0, 0xB3000000.toInt(), Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, h * 0.4f, w, h, shade)
        val scale = minOf(w * 0.5f / logo.width, h * 0.36f / logo.height)
        val left = w * 0.06f
        val bottom = h * 0.92f
        canvas.drawBitmap(logo, null, RectF(left, bottom - logo.height * scale, left + logo.width * scale, bottom), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }
}
