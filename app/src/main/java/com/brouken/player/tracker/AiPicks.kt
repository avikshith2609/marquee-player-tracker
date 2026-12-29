package com.brouken.player.tracker

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.preference.PreferenceManager
import com.brouken.player.R
import com.brouken.player.info.TitleLookup
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Recommendations from an AI (Google's [Gemini], with the user's own key): it's told what's been watched, and
 * says what to watch next and why, for what's asked ("a slow crime show") or in general. Each title it names is
 * looked up in the databases as it comes; one that isn't there isn't shown.
 */
object AiPicks {

    const val KEY = "geminiKey"

    /** How long the general ones are kept before new ones are asked for by themselves. */
    private const val KEPT_MS = 72 * 3600_000L
    /** And after it couldn't. */
    private const val AGAIN_MS = 10 * 60_000L

    fun key(context: Context): String =
        PreferenceManager.getDefaultSharedPreferences(context).getString(KEY, "")?.trim().orEmpty()

    // ---- What's asked for, as it comes in (main thread)

    /** An answer, or as much of it as there is. It isn't the screen's: turned or left meanwhile, it isn't asked for twice. */
    class Answer internal constructor(val wish: String?, internal val key: String) {
        var picks: List<Recommender.Pick> = emptyList()
            internal set
        var loading = true
            internal set
        /** No word from Gemini for a while. */
        var slow = false
            internal set
        var error: String? = null
            internal set
        /** When it came, or couldn't. */
        internal var at = 0L
    }

    /** What to watch next in general. */
    var general: Answer? = null
        private set
    /** For what was asked last. */
    var wished: Answer? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private val screens = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(changed: () -> Unit) {
        screens += changed
    }

    fun removeListener(changed: () -> Unit) {
        screens -= changed
    }

    private fun post(change: () -> Unit) {
        main.post {
            change()
            screens.forEach { it() }
        }
    }

    /** The general ones: the ones kept, and new ones when they're old (or asked for [again]). */
    fun load(context: Context, snapshot: Snapshot, again: Boolean) {
        val key = key(context)
        val last = general?.takeIf { it.key == key }
        if (last != null) {
            if (last.loading) return
            if (!again && System.currentTimeMillis() - last.at < (if (last.error == null) KEPT_MS else AGAIN_MS)) return
        }
        val app = context.applicationContext
        val answer = Answer(null, key).apply { picks = last?.picks.orEmpty() }
        general = answer
        Library.net.execute {
            val kept = Recommender.kept(app, "ai")
            if (kept != null) {
                val enough = !again && System.currentTimeMillis() - kept.second < KEPT_MS
                post {
                    answer.picks = kept.first
                    if (enough) {
                        answer.at = kept.second
                        answer.loading = false
                    }
                }
                if (enough) return@execute
            }
            fill(app, snapshot, answer)
        }
    }

    /** For [wish]: what they feel like. */
    fun askFor(context: Context, snapshot: Snapshot, wish: String): Answer {
        val app = context.applicationContext
        val answer = Answer(wish, key(context))
        wished = answer
        Library.net.execute { fill(app, snapshot, answer) }
        return answer
    }

    private fun fill(app: Context, snapshot: Snapshot, answer: Answer) {
        // (the last ones stay, below the new ones, until all of those are in)
        var before: List<Recommender.Pick>? = null
        val came = ArrayList<Recommender.Pick>()
        var error: String? = null
        val picks = try {
            ask(app, snapshot, answer.wish, { post { answer.slow = true } }) { pick ->
                post {
                    val last = before ?: answer.picks.also { before = it }
                    came += pick
                    answer.slow = false
                    answer.picks = came + last.filter { b -> came.none { it.title.id == b.title.id } }
                }
            }
        } catch (e: Failed) {
            error = e.message
            null
        } catch (_: Exception) {
            error = app.getString(R.string.tracker_ai_busy)
            null
        }
        post {
            answer.loading = false
            answer.slow = false
            answer.error = error
            answer.at = System.currentTimeMillis()
            if (picks != null) answer.picks = picks
        }
    }

    /** Couldn't, with something to tell the user. */
    class Failed(message: String) : Exception(message)

    private val gemini by lazy {
        Gemini(TitleLookup.client.newBuilder().cache(null).connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS).build())
    }

    /** Asks for picks ([wish]: what they feel like, or null), each given to [found] as it's found. Blocks. */
    private fun ask(context: Context, snapshot: Snapshot, wish: String?, slow: () -> Unit, found: (Recommender.Pick) -> Unit): List<Recommender.Pick> {
        val ids = (snapshot.shows.map { it.entry.title } + snapshot.movies.map { it.entry.title })
            .mapNotNull { t -> t.tmdb?.let { "${t.type}:$it" } }.toHashSet()
        val hidden = Recommender.hidden(context)
        val picks = ArrayList<Recommender.Pick>()
        val seen = Collections.synchronizedSet(HashSet<String>())
        val lookups = Executors.newFixedThreadPool(6)
        try {
            gemini.ask(key(context), prompt(snapshot, wish, System.currentTimeMillis()), slow) { named ->
                lookups.execute {
                    val title = try {
                        find(context, named)
                    } catch (_: Exception) {
                        null
                    }
                    if (title != null && "${title.type}:${title.tmdb}" !in ids && !Recommender.isHidden(hidden, title)
                        && TrackerOnline.libraryId(title) == null && seen.add(title.id)) {
                        val pick = Recommender.Pick(title, emptyList(), named.reason)
                        synchronized(picks) {
                            picks += pick
                            found(pick)
                        }
                    }
                }
            }
            lookups.shutdown()
            lookups.awaitTermination(30, TimeUnit.SECONDS)
        } catch (e: Gemini.Failed) {
            throw Failed(when (e.why) {
                Gemini.Why.BUSY -> context.getString(R.string.tracker_ai_busy)
                Gemini.Why.LIMIT -> context.getString(R.string.tracker_ai_limit)
                Gemini.Why.OFFLINE -> context.getString(R.string.tracker_ai_offline)
                else -> context.getString(R.string.tracker_ai_failed, e.message)
            })
        } finally {
            lookups.shutdownNow()
        }
        val all = synchronized(picks) { picks.toList() }
        if (all.isEmpty()) throw Failed(context.getString(R.string.tracker_ai_nothing))
        // (not a few it stopped after)
        if (wish == null && all.size >= 6) Recommender.save(context, "ai", all)
        return all
    }

    // ---- What it's told

    fun prompt(snapshot: Snapshot, wish: String?, now: Long): String {
        val month = SimpleDateFormat("MMM yyyy", Locale.ENGLISH)
        fun line(t: Title, rating: Int, at: Long, more: String? = null) = buildString {
            append(t.title)
            append(" (").append(listOfNotNull(t.year, if (t.anime) "anime" else if (t.isShow) "TV" else "movie", more,
                if (rating > 0) "rated $rating/10" else null, if (at > 0) month.format(Date(at)) else null).joinToString(", ")).append(')')
        }

        val shows = snapshot.shows.associateBy { it.entry.title.id }
        val watched = Taste.liked(snapshot, now).take(110).map { l ->
            val s = shows[l.title.id]
            line(l.title, l.rating, l.lastWatchedAt, s?.let { if (it.state == State.COMPLETED) "finished" else "${it.watched} episodes" })
        }
        val dropped = snapshot.shows.filter { it.state == State.DROPPED }.sortedByDescending { it.lastWatchedAt }.take(40).map { it.entry.title.title }
        val list = (snapshot.shows.filter { it.state == State.WATCHLIST || it.state == State.UPCOMING }.map { it.entry.title.title } +
            snapshot.movies.filter { it.state == State.WATCHLIST || it.state == State.UPCOMING }.sortedByDescending { it.entry.addedAt }
                .map { it.entry.title.title }).take(160)
        return buildString {
            append("You recommend movies, TV shows and anime to one person, from their viewing history.\n\n")
            append("WATCHED (the most telling first; the date is when they last watched it):\n").append(watched.joinToString("\n")).append("\n\n")
            if (dropped.isNotEmpty()) append("GAVE UP ON (a sign of what they don't like):\n").append(dropped.joinToString("; ")).append("\n\n")
            if (list.isNotEmpty()) append("ALREADY ON THEIR LIST (don't recommend these):\n").append(list.joinToString("; ")).append("\n\n")
            if (wish != null) {
                append("They ask for: ").append(JSONObject.quote(wish.take(300))).append('\n')
                append("Everything you recommend must fit that request; use the history to choose what they'd like among it.\n")
            } else {
                append("Mix movies, shows and anime in the proportion they watch them, some well known and some they may have missed.\n")
            }
            append("Recommend 18 titles that exist, are already released, and aren't in any list above. ")
            append("For each: \"title\" (its usual English title), \"year\" (first released), \"type\" (\"movie\" or \"tv\"; anime series are \"tv\"), ")
            append("and \"reason\": one short sentence (at most 18 words) to them, naming what in their history it's for. No spoilers.\n")
            append("Answer with nothing but those, the best first, one JSON object to a line: ")
            append("{\"title\": \"\", \"year\": 2020, \"type\": \"tv\", \"reason\": \"\"}")
        }
    }

    /** The title it means, from the databases: by name, and within a year of its date. */
    private fun find(context: Context, named: Gemini.Named): Title? {
        val kind = if (named.type == Title.MOVIE) TrackerOnline.Kind.MOVIES else TrackerOnline.Kind.TV
        return TrackerOnline.search(context, named.title, kind).map { it.title }.filter { t ->
            val year = t.year?.toIntOrNull()
            TrackerOnline.matches(named.title, t) >= 0.9 && (named.year == 0 || year == null || Math.abs(year - named.year) <= 1)
        }.maxByOrNull { TrackerOnline.matches(named.title, it) }
    }
}
