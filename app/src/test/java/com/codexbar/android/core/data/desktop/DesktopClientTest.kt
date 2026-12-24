package com.codexbar.android.core.data.desktop

import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.parseJsonOrNull
import com.codexbar.android.testing.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class DesktopClientTest {

    private val server = MockWebServer()
    private val here = InetAddress.getByName("127.0.0.1")

    /** The test runs on one computer, so its own address plays the phone's part. */
    private var phoneAddresses = setOf(here)
    private val document = javaClass.getResource("/dashboard-v1.json")!!.readText()

    @Before
    fun start() = server.start(InetAddress.getByName("127.0.0.1"), 0)

    @After
    fun stop() = server.shutdown()

    /** Every name leads to the test server, which counts as a tailnet device unless [allowsServer] is false. */
    private fun client(allowsServer: Boolean = true, isNameKnown: Boolean = true) = DesktopClient(
        OkHttpClient.Builder()
            .dns(object : Dns {
                override fun lookup(hostname: String) =
                    if (isNameKnown) listOf(here) else throw UnknownHostException(hostname)
            })
            .retryOnConnectionFailure(false)
            .callTimeout(5, TimeUnit.SECONDS)
            .addNetworkInterceptor(TailnetGuard({ phoneAddresses }, { allowsServer }))
            .build(),
        tailnet = { phoneAddresses },
        retryDelayMillis = 1
    )

    private val connection get() = DesktopConnection("my-mac:${server.port}", "token")

    private fun errorKind(client: DesktopClient = client(), connection: DesktopConnection = this.connection): Kind {
        try {
            runBlocking { client.snapshot(connection, false) }
        } catch (e: UsageException) {
            return e.error.kind
        }
        fail("Expected an error")
        error("unreachable")
    }

    @Test
    fun `asks for the snapshot with the token`() = runBlocking {
        repeat(3) { server.enqueue(json(document)) }

        client().snapshot(connection, forceRefresh = false)
        client().snapshot(connection, forceRefresh = true)
        client().check(connection)

        val first = server.takeRequest()
        assertEquals("Bearer token", first.getHeader("Authorization"))
        assertEquals("/dashboard/v1/snapshot", first.path)
        assertEquals("/dashboard/v1/snapshot?refresh=1", server.takeRequest().path)
        assertEquals("/dashboard/v1/snapshot?detail=shell", server.takeRequest().path)
    }

    @Test
    fun `reads the document`() {
        val snapshot = parseSnapshot(parseJsonOrNull(document) as JsonObject)

        assertEquals("0.88.2", snapshot.codexBarVersion)
        assertEquals(listOf("codex", "claude", "gemini"), snapshot.providers.map { it.id }.take(3))
        val codex = snapshot.providers.first()
        assertEquals("Pro", codex.plan)
        assertEquals(0xFF49A3B0, codex.accentColor)
        assertEquals(0.28, codex.windows.first().usedFraction!!, 1e-9)
        assertEquals(UsageWindow.FIVE_HOURS, codex.windows.first().windowSeconds)
        assertNull(codex.windows.last().resetsAt)
        assertEquals(UsageAmount(AmountKind.BALANCE, 112.4, unit = "credits"), codex.amounts.single())
        assertEquals(Instant.parse("2026-12-24T05:00:09Z"), codex.fetchedAt)
        // An error can accompany good readings.
        assertEquals("codex cost refresh timed out", codex.error?.detail)
        // One account repeats what is shown already, two are worth a list.
        assertEquals(0, codex.accounts.size)
        val claude = snapshot.providers[1]
        assertEquals(2, claude.accounts.size)
        assertEquals("Token expired. Switch to this account in claude-swap to refresh it.", claude.accounts[1].error)
        assertEquals(listOf(AmountKind.ESTIMATE_30_DAYS), claude.amounts.map { it.kind })
    }

    @Test
    fun `an unknown shape hides only itself`() {
        val snapshot = parseSnapshot(
            parseJsonOrNull(
                """{"schemaVersion":2,"providers":[7,{"name":"no id"},{"id":"off","enabled":false},{"id":"new","windows":[
                    {"kind":"session","usedPercent":"soon"},{"label":"no kind"},{"kind":"weekly","label":"Weekly","idle":true,"usedPercent":0}]}]}"""
            ) as JsonObject
        )
        val provider = snapshot.providers.single()
        assertEquals("new", provider.name)
        assertEquals(listOf("session" to null), provider.windows.map { it.id to it.usedFraction })
    }

    @Test
    fun `explains each refusal`() {
        val answers = listOf(
            json("""{"error":"unauthorized"}""", 401) to Kind.DESKTOP_UNAUTHORIZED,
            json("""{"error":"not found"}""", 404) to Kind.DESKTOP_NOT_FOUND,
            json("""{"error":"x"}""", 500) to Kind.SERVER,
            json("""{"error":"x"}""", 400) to Kind.UNEXPECTED_RESPONSE,
            json("{}") to Kind.UNEXPECTED_RESPONSE,
            json("<html>router login</html>") to Kind.UNEXPECTED_RESPONSE,
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START) to Kind.DESKTOP_UNREACHABLE
        )
        for ((answer, expected) in answers) {
            server.enqueue(answer)
            assertEquals(expected, errorKind())
        }
    }

    @Test
    fun `tries the local host name when CodexBar refuses the public one`() = runBlocking {
        server.enqueue(json("""{"error":"forbidden host"}""", 403))
        server.enqueue(json(document))

        client().snapshot(connection, false)

        assertEquals("my-mac:${server.port}", server.takeRequest().getHeader("Host"))
        assertEquals("127.0.0.1", server.takeRequest().getHeader("Host"))

        repeat(2) { server.enqueue(json("""{"error":"forbidden host"}""", 403)) }
        assertEquals(Kind.DESKTOP_HOST_REJECTED, errorKind())
    }

    @Test
    fun `waits for a computer that is still measuring, but not forever`() = runBlocking {
        server.enqueue(json("{}", 504))
        server.enqueue(json(document))
        client().snapshot(connection, false)
        assertEquals(2, server.requestCount)

        repeat(3) { server.enqueue(json("{}", 504)) }
        assertEquals(Kind.SERVER, errorKind())
        assertEquals(5, server.requestCount)
    }

    @Test
    fun `sends nothing while Tailscale is off`() {
        phoneAddresses = emptySet()
        assertEquals(Kind.TAILSCALE_OFF, errorKind())
        // Over HTTPS the name could be reachable without it, so that is known only after trying.
        val serve = DesktopConnection("https://mac.tail1234.ts.net", "token")
        assertEquals(Kind.TAILSCALE_OFF, errorKind(client(isNameKnown = false), serve))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `sends nothing when the name leads out of the tailnet`() {
        assertEquals(Kind.DESKTOP_WRONG_ADDRESS, errorKind(client(allowsServer = false)))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `sends nothing when the connection does not go through Tailscale`() {
        phoneAddresses = setOf(InetAddress.getByName("100.64.0.7"))
        assertEquals(Kind.DESKTOP_WRONG_ADDRESS, errorKind())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `tells a wrong address from a sleeping computer`() {
        assertEquals(Kind.DESKTOP_WRONG_ADDRESS, errorKind(client(isNameKnown = false)))
        ServerSocket(0, 1, here).use { plain ->
            thread { runCatching { plain.accept().use { it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) } } }
            val connection = DesktopConnection("https://my-mac:${plain.localPort}", "token")
            assertEquals(Kind.DESKTOP_NO_HTTPS, errorKind(connection = connection))
        }
        val port = server.port
        server.shutdown()
        assertEquals(Kind.DESKTOP_UNREACHABLE, errorKind(connection = DesktopConnection("my-mac:$port", "token")))
    }

    @Test
    fun `Synthetic's small steps are not taken for resets`() {
        val snapshot = parseSnapshot(
            parseJsonOrNull(
                """{"schemaVersion":2,"providers":[{"id":"synthetic","windows":[
                    {"kind":"weekly","label":"Weekly","usedPercent":95,"resetAt":"2026-12-24T12:14:00Z"},
                    {"kind":"search","label":"Search","usedPercent":5,"resetAt":"2026-12-24T12:40:00Z"}]}]}"""
            ) as JsonObject
        )
        assertEquals(
            listOf(null, Instant.parse("2026-12-24T12:40:00Z")), snapshot.providers.single().windows.map { it.resetsAt }
        )
    }

    @Test
    fun `never sends the token to an address it would not accept in the settings`() {
        assertEquals(
            Kind.DESKTOP_NOT_CONFIGURED,
            errorKind(connection = DesktopConnection("http://192.168.0.10:${server.port}", "token"))
        )
        assertEquals(0, server.requestCount)
    }
}
