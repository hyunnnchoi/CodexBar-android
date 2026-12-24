package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.network.string
import com.codexbar.android.testing.FakeServices
import com.codexbar.android.testing.Fetch
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.assertUsed
import com.codexbar.android.testing.json
import com.codexbar.android.testing.status
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class GeminiFetcherTest {

    @get:Rule
    val services = FakeServices()

    private val clock = TestClock()
    private val fetcher by lazy { GeminiFetcher(services.http(clock), clock) }
    private val credential = Credential.Gemini("access", "refresh", null, "client", "secret")

    @Test
    fun `groups models into families and shows the most used one`() {
        services.on(ACCOUNT, json(PAID))
        services.on(
            QUOTA,
            json(
                """{"buckets":[{"modelId":"gemini-2.5-pro","remainingFraction":0.6,"resetTime":"2027-01-01T00:00:00Z"},
                    {"modelId":"gemini-2.5-flash","remainingFraction":0.9},{"modelId":"gemini-3-flash","remainingFraction":0.4},
                    {"modelId":"gemini-2.5-flash-lite","remainingFraction":0.8},{"modelId":"embedding","remainingFraction":0}]}"""
            )
        )

        val usage = Fetch(credential).run(fetcher)

        assertEquals(listOf("Pro", "Flash", "Flash Lite"), usage.windows.map { it.label })
        assertUsed(0.4, usage, "pro")
        assertUsed(0.6, usage, "flash")
        assertUsed(0.2, usage, "flash-lite")
        assertEquals("Gemini Code Assist in Google One AI Pro", usage.plan)
        assertEquals("cloudaicompanion-123", services.calls[1].json.string("project"))
    }

    @Test
    fun `renews an expired login with the complete request`() {
        services.on(TOKEN, json("""{"access_token":"access-2","expires_in":3599}"""))
        services.on(ACCOUNT, json(PAID))
        services.on(QUOTA, json("""{"buckets":[{"modelId":"gemini-2.5-pro","remainingFraction":1}]}"""))
        val fetch = Fetch(credential.copy(expiresAt = clock.now))

        fetch.run(fetcher)

        assertEquals(
            mapOf(
                "client_id" to "client", "client_secret" to "secret",
                "refresh_token" to "refresh", "grant_type" to "refresh_token"
            ),
            services.calls[0].form
        )
        assertEquals("Bearer access-2", services.calls[1].header("Authorization"))
        assertEquals(
            credential.copy(accessToken = "access-2", expiresAt = clock.now.plusSeconds(3599)), fetch.stored.single()
        )
    }

    @Test
    fun `says when Google ended the service for the account`() {
        services.on(
            ACCOUNT,
            json(
                """{"allowedTiers":[{"id":"standard-tier"}],"ineligibleTiers":[{"reasonCode":"UNSUPPORTED_CLIENT",
                    "reasonMessage":"This client is no longer supported for Gemini Code Assist for individuals.","tierId":"free-tier"}]}"""
            )
        )
        assertEquals(Kind.GEMINI_ENDED, Fetch(credential).error(fetcher).kind)

        services.on(ACCOUNT, status(500))
        services.on(QUOTA, json("""{"error":{"code":403,"message":"IneligibleTierError / UNSUPPORTED_CLIENT"}}""", 403))
        assertEquals(Kind.GEMINI_ENDED, Fetch(credential).error(fetcher).kind)
    }

    @Test
    fun `a missing license is not a sign-in problem`() {
        services.on(ACCOUNT, json("{}"))
        services.on(QUOTA, json("""{"error":{"code":403,"status":"PERMISSION_DENIED"}}""", 403))
        assertEquals(Kind.MISSING_PERMISSION, Fetch(credential).error(fetcher).kind)
    }

    private companion object {
        const val ACCOUNT = "https://cloudcode-pa.googleapis.com/v1internal:loadCodeAssist"
        const val QUOTA = "https://cloudcode-pa.googleapis.com/v1internal:retrieveUserQuota"
        const val TOKEN = GeminiFetcher.TOKEN_URL
        const val PAID = """{"currentTier":{"id":"standard-tier","name":"standard"},
            "cloudaicompanionProject":"cloudaicompanion-123","paidTier":{"name":"Gemini Code Assist in Google One AI Pro"}}"""
    }
}
