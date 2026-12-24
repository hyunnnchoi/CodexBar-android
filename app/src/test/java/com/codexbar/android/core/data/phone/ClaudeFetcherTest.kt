package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.testing.FakeServices
import com.codexbar.android.testing.Fetch
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.assertUsed
import com.codexbar.android.testing.json
import com.codexbar.android.testing.status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class ClaudeFetcherTest {

    @get:Rule
    val services = FakeServices()

    private val clock = TestClock("2026-07-02T20:00:00Z")
    private val fetcher by lazy { ClaudeFetcher(services.http(clock), clock) }

    private val shared = Credential.Claude("access", "refresh", expiresAt = null)
    private val owned = shared.copy(ownedByPhone = true)

    @Test
    fun `reads windows, reset times and caps of single models`() {
        services.on(USAGE, json(CURRENT_FORMAT))

        val usage = Fetch(shared.copy(plan = "Max 20x")).run(fetcher)

        assertEquals(listOf("Session", "Weekly", "Fable only"), usage.windows.map { it.label })
        assertUsed(0.11, usage, "session")
        assertUsed(0.09, usage, "weekly")
        assertUsed(0.05, usage, "claude-weekly-scoped-fable")
        // Offsets written as +00:00 used to be lost on Android 8 to 13.
        assertEquals(Instant.parse("2026-07-03T00:30:00.282668Z"), usage.windows.first().resetsAt)
        assertEquals("Max 20x", usage.plan)
        val call = services.calls.single()
        assertEquals("Bearer access", call.header("Authorization"))
        assertEquals("oauth-2025-04-20", call.header("anthropic-beta"))
    }

    @Test
    fun `odd entries do not discard the rest`() {
        services.on(
            USAGE,
            json(
                """{"five_hour":{"utilization":11.0,"resets_at":"soon"},"seven_day":"n/a","limits":[null,7,
                   {"kind":"weekly_scoped","percent":5,"resets_at":1791800000,"scope":{"model":{"id":null,"display_name":"Fable"}}}]}"""
            )
        )

        val usage = Fetch(shared).run(fetcher)

        assertEquals(listOf("session", "claude-weekly-scoped-fable"), usage.windows.map { it.id })
        assertEquals(null, usage.windows.first().resetsAt)
        assertEquals(Instant.ofEpochSecond(1791800000), usage.windows.last().resetsAt)
    }

    @Test
    fun `extra usage arrives in cents and promotional credit in dollars`() {
        services.on(
            USAGE,
            json(
                """{"five_hour":{"utilization":12},"extra_usage":{"is_enabled":true,"monthly_limit":2000,"used_credits":763,"currency":"EUR"},
                    "iguana_necktie":{"limit_dollars":100,"used_dollars":25,"remaining_dollars":75,"resets_at":"2099-11-05T07:59:00Z","locked_reason":null}}"""
            )
        )

        assertEquals(
            listOf(
                UsageAmount(AmountKind.EXTRA_USAGE, 7.63, 20.0, "EUR"),
                UsageAmount(AmountKind.BALANCE, 75.0, null, "USD")
            ),
            Fetch(shared).run(fetcher).amounts
        )
    }

    @Test
    fun `a login shared with Claude Code is never renewed`() {
        services.on(USAGE, status(401))
        val fetch = Fetch(shared)

        assertEquals(Kind.SHARED_LOGIN_EXPIRED, fetch.error(fetcher).kind)

        assertEquals(listOf(USAGE), services.urls)
        assertTrue(fetch.stored.isEmpty())
    }

    @Test
    fun `an expired shared login is reported without any request`() {
        val expired = shared.copy(expiresAt = clock.now.minusSeconds(1))

        assertEquals(Kind.SHARED_LOGIN_EXPIRED, Fetch(expired).error(fetcher).kind)
        assertTrue(services.calls.isEmpty())
    }

    @Test
    fun `renews its own login, stores the rotated tokens and asks again`() {
        services.on(USAGE, status(401), json(CURRENT_FORMAT))
        services.on(TOKEN, json("""{"access_token":"access-2","refresh_token":"refresh-2","expires_in":3600}"""))
        val fetch = Fetch(owned)

        assertUsed(0.11, fetch.run(fetcher), "session")

        assertEquals(listOf(USAGE, TOKEN, USAGE), services.urls)
        assertEquals(
            mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to "refresh",
                "client_id" to "9d1c250a-e61b-44d9-88ed-5944d1962f5e"
            ),
            services.calls[1].form
        )
        assertEquals("Bearer access-2", services.calls[2].header("Authorization"))
        assertEquals(
            owned.copy(accessToken = "access-2", refreshToken = "refresh-2", expiresAt = clock.now.plusSeconds(3600)),
            fetch.stored.single()
        )
    }

    @Test
    fun `renews its own login shortly before it expires`() {
        services.on(USAGE, json(CURRENT_FORMAT))
        services.on(TOKEN, json("""{"access_token":"access-2","expires_in":3600}"""))
        val fetch = Fetch(owned.copy(expiresAt = clock.now.plusSeconds(120)))

        fetch.run(fetcher)

        assertEquals(listOf(TOKEN, USAGE), services.urls)
        // No new refresh token means the old one stays valid.
        assertEquals("refresh", (fetch.stored.single() as Credential.Claude).refreshToken)
    }

    @Test
    fun `only invalid_grant means signing in again`() {
        services.on(USAGE, status(401))
        val answers = listOf(
            json("""{"error":"invalid_grant"}""", 400) to Kind.SIGN_IN,
            json("""{"error":"invalid_request"}""", 400) to Kind.SERVER,
            status(500) to Kind.SERVER,
            status(429) to Kind.RATE_LIMITED
        )
        for ((answer, expected) in answers) {
            services.on(TOKEN, answer)
            val fetch = Fetch(owned)
            assertEquals(expected, fetch.error(fetcher).kind)
            assertTrue(fetch.stored.isEmpty())
        }
    }

    @Test
    fun `a rate limit names the time to ask again`() {
        services.on(USAGE, status(429).setHeader("Retry-After", "600"))

        val error = Fetch(shared).error(fetcher)

        assertEquals(Kind.RATE_LIMITED, error.kind)
        assertEquals(clock.now.plusSeconds(600), error.retryAt)
    }

    @Test
    fun `a token without the profile scope is told apart from a refused one`() {
        services.on(USAGE, json("""{"error":"Missing required scope user:profile"}""", 403))
        assertEquals(Kind.MISSING_PERMISSION, Fetch(shared).error(fetcher).kind)

        services.on(USAGE, status(403))
        assertEquals(Kind.SIGN_IN, Fetch(shared).error(fetcher).kind)
    }

    @Test
    fun `an answer without any usage is an error, not zero`() {
        services.on(USAGE, json("""{"five_hour":null,"limits":[]}"""))
        assertEquals(Kind.UNEXPECTED_RESPONSE, Fetch(shared).error(fetcher).kind)
    }

    @Test
    fun `plan names`() {
        assertEquals("Max 20x", ClaudeFetcher.planName("max", "default_claude_max_20x"))
        assertEquals("Max", ClaudeFetcher.planName("max", null))
        assertEquals("Pro", ClaudeFetcher.planName("pro", "default_claude_ai"))
        assertEquals("Team", ClaudeFetcher.planName("team", "default_claude_max_5x"))
        assertEquals("Max 5x", ClaudeFetcher.planName(null, "default_claude_max_5x"))
        assertEquals(null, ClaudeFetcher.planName(null, "default_claude_ai"))
    }

    private companion object {
        const val USAGE = ClaudeFetcher.USAGE_URL
        const val TOKEN = ClaudeFetcher.TOKEN_URL
        const val CURRENT_FORMAT =
            """{"five_hour":{"utilization":11.0,"resets_at":"2026-07-03T00:30:00.282668+00:00"},
                "seven_day":{"utilization":9.0,"resets_at":"2026-07-08T09:00:00.282694+00:00"},
                "seven_day_opus":null,"seven_day_sonnet":null,
                "limits":[
                  {"kind":"session","group":"session","percent":11,"resets_at":"2026-07-03T00:30:00.282668+00:00","scope":null,"is_active":true},
                  {"kind":"weekly_all","group":"weekly","percent":9,"resets_at":"2026-07-08T09:00:00.282694+00:00","scope":null,"is_active":false},
                  {"kind":"weekly_scoped","group":"weekly","percent":5,"resets_at":"2026-07-08T09:00:00.283070+00:00",
                   "scope":{"model":{"id":null,"display_name":"Fable"},"surface":null},"is_active":false}]}"""
    }
}
