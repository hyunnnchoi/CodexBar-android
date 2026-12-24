package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.network.string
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
import java.time.Duration
import java.time.Instant
import java.util.Base64

class CodexFetcherTest {

    @get:Rule
    val services = FakeServices()

    private val clock = TestClock()
    private val fetcher by lazy { CodexFetcher(services.http(clock), clock) }

    private val shared = Credential.Codex("access", "refresh", "account")
    private val owned = shared.copy(ownedByPhone = true)

    @Test
    fun `reads the plan's windows and the separate Spark limits`() {
        services.on(USAGE, json(PRO))

        val usage = Fetch(shared).run(fetcher)

        assertEquals("Pro", usage.plan)
        assertEquals(
            listOf("Session", "Weekly", "Spark · Session", "Spark · Weekly"), usage.windows.map { it.label }
        )
        assertUsed(0.22, usage, "session")
        assertUsed(1.0, usage, "codex-spark-weekly")
        assertEquals(Instant.ofEpochSecond(1766948068), usage.windows.first().resetsAt)
        assertEquals("account", services.calls.single().header("ChatGPT-Account-Id"))
    }

    @Test
    fun `names windows by length, not by slot`() {
        services.on(
            USAGE,
            json(
                """{"rate_limit":{"primary_window":{"used_percent":43,"reset_at":1767407914,"limit_window_seconds":604800},
                    "secondary_window":{"used_percent":17,"reset_at":1766948068,"limit_window_seconds":32400}}}"""
            )
        )

        assertEquals(listOf("9-hour", "Weekly"), Fetch(shared).run(fetcher).windows.map { it.label })
    }

    @Test
    fun `an undisclosed balance is not shown as zero`() {
        services.on(
            USAGE,
            json(
                """{"plan_type":"team","rate_limit":{"primary_window":{"used_percent":100,"limit_window_seconds":604800}},
                    "credits":{"has_credits":true,"unlimited":false,"balance":null},
                    "spend_control":{"individual_limit":{"limit":"1000","used":"36.5","remaining_percent":96}}}"""
            )
        )

        assertEquals(
            listOf(UsageAmount(AmountKind.EXTRA_USAGE, 36.5, 1000.0, "credits")), Fetch(shared).run(fetcher).amounts
        )
    }

    @Test
    fun `odd entries do not discard the rest`() {
        services.on(
            USAGE,
            json(
                """{"rate_limit":{"primary_window":{"used_percent":22,"limit_window_seconds":18000},"secondary_window":[]},
                    "additional_rate_limits":["garbage",{"limit_name":"X"},42]}"""
            )
        )
        assertEquals(listOf("session"), Fetch(shared).run(fetcher).windows.map { it.id })
    }

    @Test
    fun `a login shared with a computer is never renewed`() {
        services.on(USAGE, status(401))
        val old = shared.copy(refreshedAt = clock.now.minus(Duration.ofDays(30)))

        assertEquals(Kind.SHARED_LOGIN_EXPIRED, Fetch(old).error(fetcher).kind)
        assertEquals(listOf(USAGE), services.urls)
    }

    @Test
    fun `renews its own login with the complete request`() {
        services.on(USAGE, status(401), json(PRO))
        services.on(TOKEN, json("""{"access_token":"access-2","refresh_token":"refresh-2"}"""))
        val fetch = Fetch(owned)

        fetch.run(fetcher)

        assertEquals(listOf(USAGE, TOKEN, USAGE), services.urls)
        val body = services.calls[1].json
        assertEquals("refresh_token", body.string("grant_type"))
        assertEquals("refresh", body.string("refresh_token"))
        assertEquals("app_EMoamEEZ73f0CkXaXp7hrann", body.string("client_id"))
        assertEquals(
            owned.copy(accessToken = "access-2", refreshToken = "refresh-2", refreshedAt = clock.now),
            fetch.stored.single()
        )
    }

    @Test
    fun `leaves a login that is still valid alone`() {
        services.on(USAGE, json(PRO))
        services.on(TOKEN, json("""{"access_token":"access-2"}"""))

        Fetch(owned.copy(accessToken = jwt(clock.now.plusSeconds(3600)))).run(fetcher)
        Fetch(owned.copy(refreshedAt = clock.now.minus(Duration.ofDays(7)))).run(fetcher)
        assertEquals(listOf(USAGE, USAGE), services.urls)

        services.calls.clear()
        Fetch(owned.copy(accessToken = jwt(clock.now.plusSeconds(60)))).run(fetcher)
        Fetch(owned.copy(refreshedAt = clock.now.minus(Duration.ofDays(9)))).run(fetcher)
        assertEquals(listOf(TOKEN, USAGE, TOKEN, USAGE), services.urls)
    }

    @Test
    fun `tells a dead login from a temporary problem`() {
        services.on(USAGE, status(401))
        val answers = listOf(
            json("""{"error":{"code":"refresh_token_reused"}}""", 401) to Kind.SIGN_IN,
            json("""{"error":"invalid_grant"}""", 400) to Kind.SIGN_IN,
            json("""{"error":"invalid_request"}""", 400) to Kind.SERVER,
            status(503) to Kind.SERVER,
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
    fun `a 403 of the edge network does not question the login`() {
        services.on(USAGE, status(403))
        assertTrue(Fetch(owned).error(fetcher).isTransient)
        assertEquals(listOf(USAGE), services.urls)
    }

    private fun jwt(expiresAt: Instant): String {
        val payload = """{"exp":${expiresAt.epochSecond}}"""
        return "e30." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray()) + ".sig"
    }

    private companion object {
        const val USAGE = CodexFetcher.USAGE_URL
        const val TOKEN = CodexFetcher.TOKEN_URL
        const val PRO =
            """{"plan_type":"pro","rate_limit":{"primary_window":{"used_percent":22,"reset_at":1766948068,"limit_window_seconds":18000},
                "secondary_window":{"used_percent":43,"reset_at":1767407914,"limit_window_seconds":604800}},
                "additional_rate_limits":[{"limit_name":"GPT-5.3-Codex-Spark","metered_feature":"gpt_5_3_codex_spark","rate_limit":{
                  "primary_window":{"used_percent":30,"reset_at":1766948068,"limit_window_seconds":18000},
                  "secondary_window":{"used_percent":100,"reset_at":1767407914,"limit_window_seconds":604800}}}]}"""
    }
}
