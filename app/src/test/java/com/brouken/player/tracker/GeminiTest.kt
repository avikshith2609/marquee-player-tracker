package com.brouken.player.tracker

import android.app.Application
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The AI picks come in as they're written, and never wait for a model that says nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class GeminiTest {

    private val flash = Gemini.MODELS[0]
    private val lite = Gemini.MODELS[1]
    /** The models asked, in order; those let go of; what each was sent. */
    private val asked = Collections.synchronizedList(ArrayList<String>())
    private val letGo = Collections.synchronizedList(ArrayList<String>())
    private val sent = Collections.synchronizedList(ArrayList<JSONObject>())
    private var slow = 0
    private val named = ArrayList<Gemini.Named>()

    private fun gemini(slowMs: Long = 200, giveUpMs: Long = 1500, answer: (String, Interceptor.Chain) -> Response): Gemini {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            assertFalse("the key isn't in the address", url.toString().contains("secret"))
            assertEquals("secret", chain.request().header("x-goog-api-key"))
            assertEquals("sse", url.queryParameter("alt"))
            val model = url.pathSegments.last().substringBefore(':')
            asked += model
            sent += JSONObject(Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8())
            answer(model, chain)
        }.build()
        return Gemini(client, slowMs, giveUpMs)
    }

    private fun ask(gemini: Gemini) = gemini.ask("secret", "What next?", { slow++ }) { named += it }

    private fun failure(gemini: Gemini): Gemini.Why {
        try {
            ask(gemini)
        } catch (e: Gemini.Failed) {
            return e.why
        }
        fail("it should have said why")
        throw AssertionError()
    }

    private fun response(chain: Interceptor.Chain, code: Int) = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")

    private fun error(chain: Interceptor.Chain, code: Int, message: String, more: String = "") = response(chain, code)
        .body("[{\"error\": {\"code\": $code, \"message\": \"$message\", \"details\": [\"$more\"]}}]".toResponseBody("application/json".toMediaType())).build()

    private fun event(text: String, thought: Boolean = false) = "data: " + JSONObject().put("candidates", JSONArray().put(JSONObject().put("content",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("thought", thought).put("text", text)))))) + "\r\n\r\n"

    private fun answer(chain: Interceptor.Chain, vararg texts: String) =
        response(chain, 200).body(texts.joinToString("") { event(it) }.toResponseBody("text/event-stream".toMediaType())).build()

    private fun line(title: String, type: String = "tv") = "{\"title\": \"$title\", \"year\": 2020, \"type\": \"$type\", \"reason\": \"For {you}.\"}\n"

    /** Took the request, and says nothing until it's let go of. */
    private fun silent(model: String, chain: Interceptor.Chain): Response {
        while (!chain.call().isCanceled()) Thread.sleep(5)
        letGo += model
        throw IOException("Canceled")
    }

    @Test
    fun `each title is passed on as soon as it's written`() {
        val pieces = LinkedBlockingQueue<String>()
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val piece = pieces.poll(5, TimeUnit.SECONDS) ?: throw IOException("nothing more was asked for")
                if (piece.isEmpty()) return -1
                sink.writeUtf8(piece)
                return piece.length.toLong()
            }

            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }
        pieces += event("{\"title\": \"A thought\"}", thought = true)
        pieces += event("{\"title\": \"Da")
        pieces += event("rk\", \"year\": 2017, \"type\": \"tv\", \"reason\": \"A \\\"slow\\\" {one}.\"}\n{\"tit")
        val gemini = gemini { _, chain -> response(chain, 200).body(source.buffer().asResponseBody("text/event-stream".toMediaType(), -1)).build() }
        gemini.ask("secret", "What next?", { slow++ }) {
            named += it
            // (the second is only written once the first has been heard)
            if (named.size == 1) {
                pieces += event("le\": \"Heat\", \"year\": 1995, \"type\": \"movie\"}")
                pieces += ""
            }
        }
        assertEquals(listOf("Dark", "Heat"), named.map { it.title })
        assertEquals(listOf(Title.TV, Title.MOVIE), named.map { it.type })
        assertEquals("A \"slow\" {one}.", named[0].reason)
        assertEquals(2017, named[0].year)
        assertEquals(listOf(flash), asked)
        assertEquals(0, slow)
    }

    @Test
    fun `with no word from the first, the small one is asked too`() {
        ask(gemini { model, chain -> if (model == flash) silent(model, chain) else answer(chain, line("Dark"), line("Heat")) })
        assertEquals(listOf("Dark", "Heat"), named.map { it.title })
        assertEquals(listOf(flash, lite), asked)
        assertEquals("said once", 1, slow)
        until { letGo.contains(flash) }
    }

    @Test
    fun `the first may still be first`() {
        ask(gemini { model, chain ->
            if (model == lite) silent(model, chain) else {
                Thread.sleep(500)
                answer(chain, line("Dark"))
            }
        })
        assertEquals(listOf("Dark"), named.map { it.title })
        until { letGo.contains(lite) }
    }

    @Test
    fun `silent both, it says so and lets go`() {
        val began = System.nanoTime()
        assertEquals(Gemini.Why.BUSY, failure(gemini { model, chain -> silent(model, chain) }))
        assertTrue("in time", (System.nanoTime() - began) / 1_000_000 in 1400..5000)
        until { letGo.toSet() == setOf(flash, lite) }
    }

    @Test
    fun `turned away, the small one is asked at once`() {
        ask(gemini(slowMs = 60_000) { model, chain -> if (model == flash) error(chain, 503, "Overloaded") else answer(chain, line("Dark")) })
        assertEquals(listOf("Dark"), named.map { it.title })
        assertEquals(0, slow)
    }

    @Test
    fun `why it couldn't`() {
        assertEquals(Gemini.Why.LIMIT, failure(gemini { _, chain -> error(chain, 429, "Quota", "GenerateRequestsPerDayPerProjectPerModel-FreeTier") }))
        assertEquals("the minute's limit is over soon", Gemini.Why.BUSY,
            failure(gemini { _, chain -> error(chain, 429, "Quota", "GenerateRequestsPerMinutePerProjectPerModel-FreeTier") }))
        assertEquals(Gemini.Why.OFFLINE, failure(gemini { _, _ -> throw java.net.UnknownHostException("generativelanguage.googleapis.com") }))
        asked.clear()
        assertEquals(Gemini.Why.REFUSED, failure(gemini { _, chain -> error(chain, 400, "API key not valid. Please pass a valid API key.") }))
        assertEquals("the key is the same for the other", listOf(flash), asked)
    }

    @Test
    fun `a setting a version doesn't take is left out`() {
        ask(gemini { _, chain -> if (sent.last().has("generationConfig")) error(chain, 400, "Thinking level is not supported") else answer(chain, line("Dark")) })
        assertEquals(listOf("Dark"), named.map { it.title })
        assertEquals(listOf(flash, flash), asked)
        assertFalse(sent.last().has("generationConfig"))
    }

    @Test
    fun `titles however they're wrapped, and no others`() {
        fun read(text: String) = Gemini.Reader().add(text).map { it.title }
        assertEquals(listOf("Dark", "Heat"), read("Here you go:\n```json\n{\"picks\":[{\"title\":\"Dark\"},{\"title\":\"\"},{\"title\":\"Heat\"}]}\n```"))
        assertEquals(listOf("Dark"), read("It's \"slow\": " + line("Dark")))
        assertTrue(read("Sorry, no. }{").isEmpty())
    }

    private fun until(done: () -> Boolean) {
        repeat(400) { if (done()) return else Thread.sleep(5) }
        fail("it never happened")
    }
}
