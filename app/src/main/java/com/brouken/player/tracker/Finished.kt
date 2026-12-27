package com.brouken.player.tracker

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the player plays to its end is marked watched in the tracker by itself. The tracker says so the next time
 * it's opened, with an Undo.
 */
object Finished {

    private const val KEY = "finished"
    /** The tracker tells of what was marked in the last hours, not of last week's. */
    private const val TELL_MS = 12 * 60 * 60 * 1000L

    /** A title marked: where it was before ([list], null: not in the library), and the episode, if it's a show. */
    class Mark(val id: String, val name: String, val season: Int, val number: Int, val list: String?, val at: Long) {
        val label get() = if (season > 0) "$name S$season E$number" else name
    }

    /**
     * Marks what was watched, named by its [imdb] or [tmdb] id: the episode, or the movie. One that isn't in the
     * library is added when it's [sure] which it is (the app that opened it said so), not when its name was
     * looked up. [marked] is called, on the main thread, with what was marked, if anything was.
     */
    @JvmStatic
    fun mark(context: Context, imdb: String?, tmdb: Int, name: String?, season: Int, number: Int, minutes: Int, sure: Boolean, marked: (String) -> Unit) {
        val app = context.applicationContext
        val byTmdb = tmdb.takeIf { it > 0 }
        if (imdb == null && byTmdb == null) return
        TrackerStore.init(app)
        Library.net.execute {
            val mark = try {
                if (season > 0 && number > 0) episode(app, imdb, byTmdb, name, season, number, sure)
                else movie(app, imdb, byTmdb, name, minutes, sure)
            } catch (_: Exception) {
                null
            } ?: return@execute
            save(app, load(app) + mark)
            TrackerStore.changed()
            Handler(Looper.getMainLooper()).post { marked(mark.label) }
        }
    }

    internal fun episode(app: Context, imdb: String?, tmdb: Int?, name: String?, season: Int, number: Int, sure: Boolean): Mark? {
        val known = TrackerStore.existingId(Title.TV, imdb, tmdb)
        val list = known?.let { TrackerStore.list(it) }
        if (list == null && !sure) return null
        val id = known.takeIf { list != null } ?: add(app, Title.TV, imdb, tmdb, name, TrackerStore.TRACKING) ?: return null
        val episodes = TrackerStore.episodes(id)
        // (numbered another way than the databases do, as some anime are: none is better than the wrong one)
        if (episodes.isNotEmpty() && episodes.none { it.season == season && it.number == number }) {
            if (list == null) TrackerStore.remove(id)
            return null
        }
        if (TrackerStore.watched(id).containsKey(season to number)) return null
        TrackerStore.setWatched(id, listOf(season to number), true)
        return Mark(id, TrackerStore.title(id)?.title ?: name.orEmpty(), season, number, list, System.currentTimeMillis())
    }

    internal fun movie(app: Context, imdb: String?, tmdb: Int?, name: String?, minutes: Int, sure: Boolean): Mark? {
        // (an episode whose number wasn't sent)
        if (TrackerStore.existingId(Title.TV, imdb, null) != null) return null
        val known = TrackerStore.existingId(Title.MOVIE, imdb, tmdb)
        val list = known?.let { TrackerStore.list(it) }
        if (list == TrackerStore.WATCHED || list == null && (!sure || minutes < 60)) return null
        val id = known.takeIf { list != null } ?: add(app, Title.MOVIE, imdb, tmdb, name, TrackerStore.WATCHLIST) ?: return null
        TrackerStore.setList(id, TrackerStore.WATCHED, System.currentTimeMillis())
        return Mark(id, TrackerStore.title(id)?.title ?: name.orEmpty(), 0, 0, list, System.currentTimeMillis())
    }

    private fun add(app: Context, type: String, imdb: String?, tmdb: Int?, name: String?, list: String): String? {
        val bare = Title(Title.idOf(type, imdb, tmdb), type, tmdb, imdb, name.orEmpty())
        val title = try {
            TrackerOnline.resolve(app, bare)
        } catch (_: Exception) {
            bare
        }
        if (title.title.isBlank()) return null
        TrackerStore.putTitle(title)
        TrackerStore.setList(title.id, list)
        try {
            TrackerOnline.update(app, title)
        } catch (_: Exception) {
        }
        return title.id
    }

    /** What was marked since the tracker last told of it, which it does now. */
    fun news(context: Context): List<Mark> {
        val marks = load(context).filter { System.currentTimeMillis() - it.at < TELL_MS }
        if (marks.isNotEmpty()) save(context, emptyList())
        return marks
    }

    fun undo(marks: List<Mark>) = TrackerStore.run({
        for (mark in marks.asReversed()) {
            if (mark.season > 0) TrackerStore.setWatched(mark.id, listOf(mark.season to mark.number), false)
            if (mark.list == null) TrackerStore.remove(mark.id) else TrackerStore.setList(mark.id, mark.list)
        }
        TrackerStore.changed()
    })

    private fun prefs(context: Context) = context.getSharedPreferences("tracker", Context.MODE_PRIVATE)

    @Synchronized
    private fun load(context: Context): List<Mark> = try {
        val all = JSONArray(prefs(context).getString(KEY, null) ?: "[]")
        (0 until all.length()).map { all.getJSONObject(it) }.map {
            Mark(it.getString("id"), it.getString("name"), it.getInt("season"), it.getInt("number"),
                if (it.has("list")) it.getString("list") else null, it.getLong("at"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    private fun save(context: Context, marks: List<Mark>) {
        val all = JSONArray()
        for (m in marks.takeLast(20)) all.put(JSONObject().put("id", m.id).put("name", m.name).put("season", m.season).put("number", m.number).put("list", m.list).put("at", m.at))
        prefs(context).edit().putString(KEY, all.toString()).apply()
    }
}
