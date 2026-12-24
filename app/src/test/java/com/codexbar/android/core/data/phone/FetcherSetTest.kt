package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.di.NetworkModule
import com.codexbar.android.testing.FakeServices
import com.codexbar.android.testing.TestClock
import com.codexbar.android.ui.format.providerIcon
import com.codexbar.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FetcherSetTest {

    @Test
    fun `every service has a fetcher and an icon`() {
        val clock = TestClock()
        val http = FakeServices().http(clock)
        val fetchers = NetworkModule.usageFetchers(
            ClaudeFetcher(http, clock), CodexFetcher(http, clock), GeminiFetcher(http, clock),
            CopilotFetcher(http, clock), OpenRouterFetcher(http, clock), ZaiFetcher(http, clock),
            KimiFetcher(http, clock), MiniMaxFetcher(http, clock), OpenCodeGoFetcher(http, clock),
            OllamaFetcher(http, clock), SyntheticFetcher(http, clock), ElevenLabsFetcher(http, clock),
            DeepSeekFetcher(http, clock), MoonshotFetcher(http, clock), PoeFetcher(http, clock), VeniceFetcher(http, clock)
        )
        assertEquals(AiService.entries.toSet(), fetchers.map { it.service }.toSet())
        assertEquals(AiService.entries.size, AiService.entries.map { it.id }.toSet().size)
        AiService.entries.forEach { assertNotEquals(it.id, R.drawable.ic_quota, providerIcon(it.id)) }
    }
}
