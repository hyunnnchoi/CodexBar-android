package com.codexbar.android.testing

import com.codexbar.android.core.network.HttpJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.rules.ExternalResource
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Plays every service on the internet. Requests keep the address they were meant for, so a test sees
 * exactly what would have gone to whom, and an address without an answer fails the test.
 */
class FakeServices : ExternalResource() {

    class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String) {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        val json: JsonObject get() = Json.parseToJsonElement(body).jsonObject
        val form: Map<String, String>
            get() = body.split('&').associate { pair ->
                val (name, value) = pair.split('=', limit = 2)
                java.net.URLDecoder.decode(name, "UTF-8") to java.net.URLDecoder.decode(value, "UTF-8")
            }
    }

    private val server = MockWebServer()
    private val answers = mutableMapOf<String, ArrayDeque<(Call) -> MockResponse>>()

    val calls = CopyOnWriteArrayList<Call>()
    val urls: List<String> get() = calls.map { it.url }

    /** Answers in the given order; the last one repeats. */
    fun on(url: String, vararg responses: MockResponse) =
        onCall(url, *responses.map { response -> { _: Call -> response } }.toTypedArray())

    fun onCall(url: String, vararg responses: (Call) -> MockResponse) {
        synchronized(answers) { answers[url] = ArrayDeque(responses.toList()) }
    }

    fun http(clock: Clock): HttpJson = HttpJson(client, clock)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .callTimeout(Duration.ofSeconds(5))
            .addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(
                    request.newBuilder()
                        .url(server.url("/"))
                        .header(ORIGINAL_URL, request.url.toString())
                        .build()
                )
            }
            .build()
    }

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.getHeader(ORIGINAL_URL)!!
                val call = Call(
                    request.method!!, url,
                    request.headers.toMap().filterKeys { !it.equals(ORIGINAL_URL, true) },
                    request.body.readUtf8()
                )
                calls += call
                val answer = synchronized(answers) {
                    val queue = answers[url] ?: return json("""{"error":"no answer prepared for $url"}""", 599)
                    if (queue.size > 1) queue.removeFirst() else queue.first()
                }
                return answer(call)
            }
        }
        server.start()
    }

    override fun after() = server.shutdown()

    private companion object {
        const val ORIGINAL_URL = "X-Original-Url"
    }
}

fun json(body: String, code: Int = 200): MockResponse =
    MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

fun status(code: Int): MockResponse = json("{}", code)

class TestClock(var now: Instant = NOON) : Clock() {
    constructor(time: String) : this(Instant.parse(time))

    override fun instant(): Instant = now
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this
    fun advance(duration: Duration) {
        now = now.plus(duration)
    }

    companion object {
        val NOON: Instant = Instant.parse("2026-12-24T12:00:00Z")
    }
}
