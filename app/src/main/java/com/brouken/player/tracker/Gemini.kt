package com.brouken.player.tracker

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Asks Google's Gemini for titles, and passes each on as it's written. When its free models are busy they often
 * take a request and then say nothing, for minutes: with no word after [slowMs] the small model, which has
 * capacity to spare, is asked beside the first, and whichever speaks first is listened to; with no word from
 * either after [giveUpMs], that's said.
 */
internal class Gemini(private val client: Call.Factory, private val slowMs: Long = 12_000L, private val giveUpMs: Long = 50_000L) {

    /** What went wrong, the one worth telling first. */
    enum class Why { REFUSED, BUSY, LIMIT, OFFLINE, OTHER }

    class Failed(val why: Why, message: String?, val code: Int = 0) : Exception(message)

    class Named(val title: String, val year: Int, val type: String, val reason: String)

    /** From one of the models: a title, that it couldn't, or (neither) that it's done. */
    private class Event(val from: Int, val named: Named? = null, val failed: Failed? = null)

    /** Blocks until all are named. */
    fun ask(key: String, prompt: String, slow: () -> Unit, named: (Named) -> Unit) {
        val events = LinkedBlockingQueue<Event>()
        val asked = ArrayList<Attempt>()
        fun start() {
            val attempt = Attempt(asked.size, key, prompt, events)
            asked += attempt
            thread(name = "gemini-${attempt.index}", isDaemon = true) { attempt.run() }
        }

        val failures = ArrayList<Failed>()
        var speaking = -1
        var over = 0
        var since = System.nanoTime()
        try {
            start()
            while (true) {
                val another = speaking < 0 && asked.size < MODELS.size
                val left = (if (another) slowMs else giveUpMs) - (System.nanoTime() - since) / 1_000_000
                val event = events.poll(maxOf(0L, left), TimeUnit.MILLISECONDS)
                when {
                    event == null && another -> {
                        slow()
                        start()
                    }
                    // (fallen silent in the middle: what came is kept)
                    event == null -> if (speaking >= 0) return else throw Failed(Why.BUSY, null)
                    speaking >= 0 && event.from != speaking -> Unit
                    event.named != null -> {
                        if (speaking < 0) {
                            speaking = event.from
                            asked.forEach { if (it.index != speaking) it.cancel() }
                        }
                        since = System.nanoTime()
                        named(event.named)
                    }
                    speaking >= 0 -> return
                    else -> {
                        over++
                        event.failed?.let { failures += it }
                        // (the other would refuse the key too)
                        if (event.failed?.why == Why.REFUSED) throw event.failed
                        if (asked.size < MODELS.size) start()
                        else if (over == asked.size) throw failures.minByOrNull { it.why } ?: return
                    }
                }
            }
        } finally {
            asked.forEach { it.cancel() }
        }
    }

    private inner class Attempt(val index: Int, val key: String, val prompt: String, val events: LinkedBlockingQueue<Event>) {
        @Volatile
        private var call: Call? = null
        @Volatile
        private var cancelled = false

        fun cancel() {
            cancelled = true
            call?.cancel()
        }

        fun run() {
            val failed = try {
                try {
                    read(true)
                } catch (e: Failed) {
                    // (not every version takes the setting)
                    if (e.code != 400 || e.why == Why.REFUSED) throw e
                    read(false)
                }
                null
            } catch (e: Failed) {
                e
            } catch (e: InterruptedIOException) {
                // (timed out)
                Failed(Why.BUSY, e.message)
            } catch (e: IOException) {
                Failed(Why.OFFLINE, e.message)
            } catch (e: Exception) {
                Failed(Why.OTHER, e.message)
            }
            events.put(Event(index, failed = failed))
        }

        private fun read(quick: Boolean) {
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            // (it needn't think long about this)
            if (quick) body.put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", "low")))
            // (the key goes in a header, never in the address)
            val request = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/${MODELS[index]}:streamGenerateContent?alt=sse")
                .header("x-goog-api-key", key).post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val call = client.newCall(request)
            this.call = call
            if (cancelled) call.cancel()
            call.execute().use { response ->
                if (!response.isSuccessful) throw failure(response.code, response.body.string())
                val reader = Reader()
                val source = response.body.source()
                val data = StringBuilder()
                while (true) {
                    val line = source.readUtf8Line()
                    if (line != null && line.startsWith("data:")) {
                        data.append(line, 5, line.length).append('\n')
                    } else if (line.isNullOrEmpty() && data.isNotEmpty()) {
                        val piece = data.toString()
                        data.setLength(0)
                        for (n in reader.add(text(piece))) events.put(Event(index, n))
                    }
                    if (line == null) return
                }
            }
        }

        /** What a piece of the answer says (its thoughts aside). */
        private fun text(piece: String): String {
            val o = JSONObject(piece)
            o.optJSONObject("error")?.let { throw failure(it.optInt("code"), piece) }
            val parts = o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            return (0 until parts.length()).map { parts.getJSONObject(it) }.filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
        }
    }

    /** The titles in the text as it comes in: every object with a title that's complete, however they're wrapped. */
    class Reader {
        private val text = StringBuilder()
        private var at = 0
        private val open = ArrayDeque<Int>()
        private var quoted = false
        private var escaped = false

        fun add(piece: String): List<Named> {
            text.append(piece)
            val found = ArrayList<Named>()
            while (at < text.length) {
                val c = text[at++]
                when {
                    escaped -> escaped = false
                    quoted -> if (c == '\\') escaped = true else if (c == '"') quoted = false
                    c == '"' -> quoted = open.isNotEmpty()
                    c == '{' -> open.addLast(at - 1)
                    c == '}' && open.isNotEmpty() -> named(text.substring(open.removeLast(), at))?.let { found += it }
                }
            }
            return found
        }

        private fun named(json: String): Named? = try {
            val o = JSONObject(json)
            val title = o.optString("title").trim()
            if (title.isEmpty()) null
            else Named(title, o.optInt("year"), if (o.optString("type") == "movie") Title.MOVIE else Title.TV, o.optString("reason").trim())
        } catch (_: JSONException) {
            null
        }
    }

    companion object {
        /**
         * Always Google's current Flash model (it has a free tier), so it doesn't stop as they're retired; and the
         * small one, whose free tier allows many more a day.
         */
        val MODELS = listOf("gemini-flash-latest", "gemini-flash-lite-latest")

        /** What an answer other than the picks means. */
        fun failure(code: Int, body: String): Failed {
            val message = try {
                JSONObject(body.substring(body.indexOf('{'), body.lastIndexOf('}') + 1)).getJSONObject("error").getString("message")
                    .lineSequence().first().take(200)
            } catch (_: Exception) {
                "HTTP $code"
            }
            val why = when {
                code == 401 || code == 403 || code == 400 && message.contains("API key", true) -> Why.REFUSED
                // (the day's requests used up; the minute's, or its own, is over soon)
                code == 429 && body.contains("PerDay") -> Why.LIMIT
                code == 429 || code >= 500 -> Why.BUSY
                else -> Why.OTHER
            }
            return Failed(why, message, code)
        }
    }
}
