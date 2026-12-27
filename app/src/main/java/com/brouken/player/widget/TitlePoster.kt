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
import com.brouken.player.info.TitleLookup
import com.brouken.player.tracker.Title
import com.brouken.player.tracker.TrackerOnline
import com.brouken.player.tracker.TrackerStore
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors

/**
 * The wide poster of the movie or show playing (its artwork with its name on it), for the video widget: found once it's known which title it is, and
 * kept on the device for Continue watching. A video that's no known title has none (the widget shows its frame).
 */
object TitlePoster {

    private const val STORE = "prism_watch_history"
    private const val WIDTH = 900
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** The video playing (its address), and its poster once found. */
    @Volatile
    private var video: String? = null

    @Volatile
    private var poster: Bitmap? = null

    /** Another video (or the same one again): no poster yet. */
    @JvmStatic
    fun start(video: String) {
        if (video != this.video) poster = null
        this.video = video
    }

    /** The poster of the video playing, if it's known. */
    @JvmStatic
    fun playing(): Bitmap? = poster?.takeIf { !it.isRecycled }

    /** Looks for the poster of [video], the title with this IMDb or TMDB id; [found] is called, on the main thread, once there is one. */
    @JvmStatic
    fun find(context: Context, video: String, imdb: String?, tmdb: Int, series: Boolean, found: Runnable) {
        if (imdb == null && tmdb < 1) return
        val app = context.applicationContext
        worker.execute {
            val bitmap = try {
                load(app, imdb, tmdb.takeIf { it > 0 }, series)
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            } ?: return@execute
            main.post {
                if (video != this.video) return@post
                poster = bitmap
                found.run()
                PrismWidgets.refresh(app, PrismWidgets.VIDEO)
            }
        }
    }

    /** The poster playing is also the one of what's kept as [key] in the watch history. */
    @JvmStatic
    fun keep(context: Context, key: String?) {
        if (key != null && playing() != null) store(context).edit().putString("wideKey", key).apply()
    }

    /** The poster kept for [key], or null (none, or one of another title). Reads a file. */
    @JvmStatic
    fun kept(context: Context, key: String): Bitmap? {
        if (store(context).getString("wideKey", null) != key) return null
        return try {
            file(context).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private fun file(context: Context) = File(context.filesDir, "widget_wide.jpg")

    private fun load(app: Context, imdb: String?, tmdb: Int?, series: Boolean): Bitmap? {
        val type = if (series) Title.TV else Title.MOVIE
        val id = imdb ?: "$type:$tmdb"
        val file = file(app)
        // (the next episode of the same show)
        if (store(app).getString("wideTitle", null) == id && file.isFile) BitmapFactory.decodeFile(file.path)?.let { return it }
        TrackerStore.init(app)
        val title = TrackerOnline.resolve(app, Title(Title.idOf(type, imdb, tmdb), type, tmdb, imdb, ""))
        val art = TrackerOnline.wide(app, title)
        val bitmap = download(art.titled, "w1280") ?: download(art.plain, "w1280")?.let { named(it, download(art.logo, "w500")) } ?: return null
        val temp = File(file.path + ".tmp")
        temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        // (the file was another title's until now: what was kept with it isn't any more)
        if (temp.renameTo(file)) store(app).edit().putString("wideTitle", id).remove("wideKey").remove("posterTitle").remove("posterKey").apply()
        // (upright ones, from version 1.0.186)
        File(app.filesDir, "widget_poster.jpg").delete()
        return bitmap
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
