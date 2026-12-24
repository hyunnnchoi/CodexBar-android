package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.testing.FakeServices
import com.codexbar.android.testing.Fetch
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.assertUsed
import com.codexbar.android.testing.json
import com.codexbar.android.testing.status
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant

/** Payloads follow the services' documentation and the fixtures of upstream CodexBar. */
class ApiKeyFetchersTest {

    @get:Rule
    val services = FakeServices()

    private val clock = TestClock()

    private fun read(
        create: (HttpJson, Clock) -> UsageFetcher, url: String, body: String, region: Region? = null
    ): ProviderUsage {
        services.on(url, json(body))
        return Fetch(Credential.ApiKey("key", region)).run(create(services.http(clock), clock))
    }

    private fun error(
        create: (HttpJson, Clock) -> UsageFetcher, url: String, response: MockResponse, region: Region? = null
    ): UsageError {
        services.on(url, response)
        return Fetch(Credential.ApiKey("key", region)).error(create(services.http(clock), clock))
    }

    private fun dollars(value: Double) = UsageAmount(AmountKind.BALANCE, value, unit = "USD")

    // Copilot

    private val copilot = "https://api.github.com/copilot_internal/user"

    @Test
    fun `Copilot paid plan`() {
        val usage = read(
            ::CopilotFetcher, copilot,
            """{"copilot_plan":"individual_pro","quota_reset_date":"2027-01-01","quota_snapshots":{
                "premium_interactions":{"entitlement":500,"remaining":125,"percent_remaining":25},
                "chat":{"entitlement":0,"remaining":0,"unlimited":true}}}"""
        )
        assertEquals("Individual pro", usage.plan)
        assertUsed(0.75, usage, "premium")
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), usage.windows.single().resetsAt)
        assertEquals("token key", services.calls.single().header("Authorization"))
    }

    @Test
    fun `Copilot free plan, usage-based billing and ended subscription`() {
        val free = read(
            ::CopilotFetcher, copilot,
            """{"copilot_plan":"free","monthly_quotas":{"chat":"500","completions":300},"limited_user_quotas":{"chat":125,"completions":"75"}}"""
        )
        assertUsed(0.75, free, "chat")
        assertUsed(0.75, free, "completions")

        // "100 % remaining" of an entitlement of zero is not a quota.
        val billed = read(
            ::CopilotFetcher, copilot,
            """{"token_based_billing":true,"quota_snapshots":{
                "premium_interactions":{"entitlement":0,"remaining":0,"percent_remaining":100,"credits_used":31}}}"""
        )
        assertTrue(billed.windows.isEmpty())
        assertEquals(listOf(UsageAmount(AmountKind.SPEND_MONTH, 31.0, unit = "credits")), billed.amounts)

        // Nothing used yet is an answer, too.
        val unused = read(
            ::CopilotFetcher, copilot,
            """{"token_based_billing":true,"quota_snapshots":{"premium_interactions":{"entitlement":0,"remaining":0,"credits_used":0}}}"""
        )
        assertEquals(0.0, unused.amounts.single().value, 0.0)

        val ended = error(::CopilotFetcher, copilot, json("""{"access_type_sku":"subscription_ended"}"""))
        assertEquals(Kind.NO_PLAN, ended.kind)
    }

    // OpenRouter

    @Test
    fun `OpenRouter key limit and balance`() {
        services.on("https://openrouter.ai/api/v1/credits", json("""{"data":{"total_credits":100,"total_usage":40}}"""))
        val usage = read(
            ::OpenRouterFetcher, "https://openrouter.ai/api/v1/key",
            """{"data":{"limit":500,"limit_remaining":450,"limit_reset":"monthly","usage":433.2,"usage_daily":3.4,"usage_monthly":50}}"""
        )
        assertUsed(0.1, usage, "key-limit")
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), usage.windows.single().resetsAt)
        assertEquals(dollars(60.0), usage.amounts.first())
    }

    @Test
    fun `OpenRouter overdrawn key and key without a limit`() {
        services.on("https://openrouter.ai/api/v1/credits", status(403))
        val url = "https://openrouter.ai/api/v1/key"
        assertUsed(1.0, read(::OpenRouterFetcher, url, """{"data":{"limit":500,"limit_remaining":-5}}"""), "key-limit")

        val open = read(::OpenRouterFetcher, url, """{"data":{"limit":null,"usage":5,"usage_monthly":5}}""")
        assertTrue(open.windows.isEmpty())
        assertEquals(listOf(AmountKind.KEY_MONTH), open.amounts.map { it.kind })

        // For a management key the balance is all there is, so without it nothing was read.
        val management = """{"data":{"is_management_key":true,"usage_daily":0,"usage_monthly":0}}"""
        services.on("https://openrouter.ai/api/v1/credits", status(500))
        assertEquals(Kind.SERVER, error(::OpenRouterFetcher, url, json(management)).kind)
        services.on("https://openrouter.ai/api/v1/credits", json("""{"data":{"total_credits":100,"total_usage":40}}"""))
        assertEquals(listOf(dollars(60.0)), read(::OpenRouterFetcher, url, management).amounts)
    }

    // z.ai

    private val zai = "https://api.z.ai/api/monitor/usage/quota/limit"

    @Test
    fun `z ai plan windows and tool calls`() {
        val usage = read(
            ::ZaiFetcher, zai,
            """{"code":200,"success":true,"data":{"planName":"Pro","limits":[
                {"type":"TIME_LIMIT","unit":5,"number":1,"usage":1000,"currentValue":224,"remaining":776,"percentage":22},
                {"type":"TOKENS_LIMIT","unit":6,"number":1,"percentage":9,"nextResetTime":1798286400000},
                {"type":"CREDIT_LIMIT","unit":3,"number":5,"usage":2000,"currentValue":100,"remaining":1900,"percentage":99},
                {"type":"FUTURE_POINTS_POOL","pointsRemaining":800}]}}"""
        )
        assertEquals(listOf("session", "weekly", "mcp"), usage.windows.map { it.id })
        assertUsed(0.05, usage, "session")
        assertUsed(0.09, usage, "weekly")
        assertUsed(0.224, usage, "mcp")
        assertEquals("Pro", usage.plan)
    }

    @Test
    fun `z ai reset times that cannot be true are left out`() {
        fun resetIn(hours: Long) = read(
            ::ZaiFetcher, zai,
            """{"code":200,"success":true,"data":{"limits":[
                {"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":9,"nextResetTime":${clock.now.plusSeconds(hours * 3600).toEpochMilli()}}]}}"""
        ).windows.single().resetsAt
        assertNull(resetIn(10))
        assertEquals(clock.now.plusSeconds(4 * 3600), resetIn(4))
    }

    @Test
    fun `z ai reports errors with status 200`() {
        assertEquals(
            Kind.SIGN_IN, error(::ZaiFetcher, zai, json("""{"code":1001,"msg":"token expired","success":false}""")).kind
        )
        // First with "Bearer", then the way the vendor's own script does it.
        assertEquals(listOf("Bearer key", "key"), services.calls.map { it.header("Authorization") })
        assertEquals(
            Kind.NO_PLAN, error(::ZaiFetcher, zai, json("""{"code":200,"success":true,"data":{"limits":[]}}""")).kind
        )
    }

    // Kimi

    private val kimi = "https://api.kimi.ai/coding/v1/usages"

    @Test
    fun `Kimi counts`() {
        val usage = read(
            ::KimiFetcher, kimi,
            """{"user":{"membership":{"level":"LEVEL_ADVANCED"}},
                "usage":{"limit":"2048","used":"214","resetTime":"2027-01-09T15:23:13.716839300Z"},
                "limits":[{"window":{"duration":300,"timeUnit":"TIME_UNIT_MINUTE"},"detail":{"limit":"200","remaining":"61"}}]}"""
        )
        assertUsed(139 / 200.0, usage, "session")
        assertUsed(214 / 2048.0, usage, "weekly")
        assertEquals("Allegro", usage.plan)
    }

    @Test
    fun `Kimi placeholder ratios do not hide real counts`() {
        val same = read(
            ::KimiFetcher, kimi,
            """{"limits":[{"window":{"duration":300,"timeUnit":"TIME_UNIT_MINUTE"},"detail":{"limit":"100","used":"100","resetTime":"2026-12-24T13:23:46.9Z"}}],
                "usages":{"limit_5h":{"used_ratio":0,"reset_time":"2026-12-24T13:23:46Z"},"limit_month_total":{"used_ratio":0.5531,"reset_time":"2027-01-22T14:26:29Z"}}}"""
        )
        assertUsed(1.0, same, "session")
        assertUsed(0.5531, same, "monthly")

        // Counts of another period say nothing about this one.
        val other = read(
            ::KimiFetcher, kimi,
            """{"limits":[{"window":{"duration":300,"timeUnit":"TIME_UNIT_MINUTE"},"detail":{"limit":"100","used":"25"}}],
                "usages":{"limit_5h":{"used_ratio":0,"reset_time":"2026-12-24T13:23:46Z"}}}"""
        )
        assertUsed(0.0, other, "session")
    }

    // MiniMax

    private val miniMax = "https://api.minimax.io/backend/account/token_plan/remains_percent"

    @Test
    fun `MiniMax percentages, also as text`() {
        val usage = read(
            ::MiniMaxFetcher, miniMax,
            """{"model_remains":[{"model_name":"general","current_interval_used_percent":"8%","current_interval_total_percent":"100%",
                "current_interval_status":1,"end_time":1798128000000,"current_weekly_used_percent":"19%","current_weekly_status":1}],
                "base_resp":{"status_code":0}}"""
        )
        assertUsed(0.08, usage, "session")
        assertUsed(0.19, usage, "weekly")
    }

    @Test
    fun `MiniMax usage_count is what is left`() {
        services.on(miniMax, status(404))
        val usage = read(
            ::MiniMaxFetcher, "https://api.minimax.io/v1/token_plan/remains",
            """{"base_resp":{"status_code":"0"},"data":{"current_subscribe_title":"Max","points_balance":"14000","model_remains":[
                {"current_interval_total_count":"15000","current_interval_usage_count":"14989","start_time":1700000000000,"end_time":1700018000000,"remains_time":8941292}]}}"""
        )
        assertUsed(11 / 15000.0, usage, "session")
        assertEquals(clock.now.plusMillis(8941292), usage.windows.single().resetsAt)
        assertEquals("Max", usage.plan)
        assertEquals(listOf(UsageAmount(AmountKind.BALANCE, 14000.0, unit = "points")), usage.amounts)
    }

    @Test
    fun `MiniMax leaves out models without a limit and separates daily ones`() {
        val usage = read(
            ::MiniMaxFetcher, miniMax,
            """{"base_resp":{"status_code":0},"model_remains":[
                {"model_name":"video","current_interval_status":3,"current_interval_remaining_percent":100},
                {"model_name":"image","current_interval_status":1,"current_interval_remaining_percent":40,"start_time":1798070400000,"end_time":1798156800000},
                {"model_name":"general","current_interval_status":1,"current_interval_remaining_percent":96,"start_time":1798106400000,"end_time":1798124400000}]}"""
        )
        assertEquals(listOf("general · Session", "image · Daily").map { it.removePrefix("general · ") }, usage.windows.map { it.label })
        assertUsed(0.6, usage, "image-daily")
    }

    @Test
    fun `MiniMax refused key`() {
        listOf("backend/account/token_plan/remains_percent", "v1/token_plan/remains", "v1/api/openplatform/coding_plan/remains")
            .forEach { services.on("https://api.minimax.io/$it", json("""{"base_resp":{"status_code":1004,"status_msg":"invalid api key"}}""")) }
        assertEquals(
            Kind.SIGN_IN,
            Fetch(Credential.ApiKey("key")).error(MiniMaxFetcher(services.http(clock), clock)).kind
        )
    }

    // OpenCode Go, Ollama, Synthetic, ElevenLabs

    @Test
    fun `OpenCode Go`() {
        val usage = read(
            ::OpenCodeGoFetcher, "https://opencode.ai/zen/go/v1/usage",
            """{"usage":{"rolling":{"percent":12,"resetsAt":"2026-12-24T14:00:00.000Z"},"monthly":{"percent":100}}}"""
        )
        assertUsed(0.12, usage, "session")
        assertUsed(1.0, usage, "monthly")
    }

    @Test
    fun `Ollama session, weekly and dollar allowance`() {
        val url = "https://ollama.com/api/balance"
        val windows = read(
            ::OllamaFetcher, url,
            """{"included":{"session":{"remaining_percent":100},"weekly":{"remaining_percent":84.96}},"purchased":{"balance_usd":0}}"""
        )
        assertUsed(0.0, windows, "session")
        assertUsed(0.1504, windows, "weekly")

        val dollars = read(
            ::OllamaFetcher, url,
            """{"included":{"balance_usd":"52.50","allowance_usd":60,"period":{"from":"2026-12-01T00:00:00Z","until":"2026-12-31T00:00:00Z"}},"purchased":{"balance_usd":"18.25"}}"""
        )
        assertUsed(0.125, dollars, "monthly")
        assertEquals(listOf(dollars(18.25)), dollars.amounts)
    }

    @Test
    fun `Synthetic current and older limits`() {
        val url = "https://api.synthetic.new/v2/quotas"
        val current = read(
            ::SyntheticFetcher, url,
            """{"subscription":{"limit":500,"requests":0},"search":{"hourly":{"limit":250,"requests":25}},"planWeeklyLimit":{"percentRemaining":0.5,"nextRegenAt":"2026-12-24T12:14:00Z"}}"""
        )
        // Here 0.5 really means half a percent.
        assertUsed(0.995, current, "weekly")
        assertUsed(0.1, current, "search-hourly")
        assertNull("a small step is no reset", current.windows.first { it.id == "weekly" }.resetsAt)

        val older = read(
            ::SyntheticFetcher, url,
            """{"rollingFiveHourLimit":{"percentRemaining":0.75},"weeklyTokenLimit":{"percentRemaining":98.0}}"""
        )
        assertUsed(0.25, older, "session")
        assertUsed(0.02, older, "weekly")

        val counts = read(
            ::SyntheticFetcher, url,
            """{"rollingFiveHourLimit":{"remaining":600,"max":750},"weeklyTokenLimit":{"percentRemaining":98.0}}"""
        )
        assertUsed(0.2, counts, "session")
    }

    @Test
    fun `ElevenLabs credits and missing permission`() {
        val url = "https://api.elevenlabs.io/v1/user/subscription"
        val usage = read(
            ::ElevenLabsFetcher, url,
            """{"tier":"creator","character_count":25000,"character_limit":100000,"voice_slots_used":2,"voice_limit":10,"next_character_count_reset_unix":1798761600}"""
        )
        // Voice slots never reset, so they are no usage limit.
        assertEquals(listOf("credits"), usage.windows.map { it.id })
        assertUsed(0.25, usage, "credits")
        assertEquals("Creator", usage.plan)
        assertEquals("key", services.calls.single().header("xi-api-key"))
        assertEquals(
            Kind.MISSING_PERMISSION,
            error(::ElevenLabsFetcher, url, json("""{"detail":{"status":"missing_permissions"}}""", 401)).kind
        )
        assertEquals(
            Kind.SIGN_IN, error(::ElevenLabsFetcher, url, json("""{"detail":{"status":"invalid_api_key"}}""", 401)).kind
        )
    }

    // Balances

    @Test
    fun `DeepSeek keeps currencies apart`() {
        val url = "https://api.deepseek.com/user/balance"
        fun entry(currency: String, total: String) = """{"currency":"$currency","total_balance":"$total"}"""
        assertEquals(
            listOf(UsageAmount(AmountKind.BALANCE, 100.0, unit = "CNY"), dollars(20.0)),
            read(::DeepSeekFetcher, url, """{"balance_infos":[${entry("CNY", "100.00")},${entry("USD", "20.00")}]}""").amounts
        )
        assertEquals(
            listOf(dollars(0.0)), read(::DeepSeekFetcher, url, """{"balance_infos":[${entry("USD", "0.00")}]}""").amounts
        )
        assertEquals(
            Kind.UNEXPECTED_RESPONSE, error(::DeepSeekFetcher, url, json("""{"balance_infos":[${entry("USD", "?")}]}""")).kind
        )
    }

    @Test
    fun `Moonshot and Poe`() {
        val body = """{"code":0,"data":{"available_balance":49.58},"status":true}"""
        assertEquals(
            listOf(dollars(49.58)),
            read(::MoonshotFetcher, "https://api.moonshot.ai/v1/users/me/balance", body, Region.GLOBAL).amounts
        )
        assertEquals(
            listOf(UsageAmount(AmountKind.BALANCE, 49.58, unit = "CNY")),
            read(::MoonshotFetcher, "https://api.moonshot.cn/v1/users/me/balance", body, Region.CHINA).amounts
        )
        assertEquals(
            listOf(UsageAmount(AmountKind.BALANCE, 2500.0, unit = "points")),
            read(::PoeFetcher, "https://api.poe.com/usage/current_balance", """{"current_point_balance":"2500"}""").amounts
        )
    }

    @Test
    fun `Venice with an admin key and with an inference key`() {
        val billing = "https://api.venice.ai/api/v1/billing/balance"
        val admin = read(
            ::VeniceFetcher, billing, """{"balances":{"diem":"90.50","usd":"25.75"},"diemEpochAllocation":"100.0"}"""
        )
        assertUsed(0.095, admin, "diem")
        assertEquals(listOf(dollars(25.75)), admin.amounts)

        services.on(billing, status(401))
        val inference = Fetch(Credential.ApiKey("key")).run(
            VeniceFetcher(
                services.apply {
                    on(
                        "https://api.venice.ai/api/v1/api_keys/rate_limits",
                        json("""{"data":{"apiTier":{"id":"paid"},"balances":{"USD":12.5,"DIEM":0}}}""")
                    )
                }.http(clock),
                clock
            )
        )
        assertEquals(listOf(dollars(12.5)), inference.amounts)
        assertEquals("Paid", inference.plan)
    }

    // All of them

    @Test
    fun `a key goes only to the region it was entered for`() {
        val china = Credential.ApiKey("key", Region.CHINA)
        val hosts = listOf(::ZaiFetcher, ::KimiFetcher, ::MiniMaxFetcher, ::MoonshotFetcher).flatMap { create ->
            services.calls.clear()
            runCatching { Fetch(china).run(create(services.http(clock), clock)) }
            services.urls.map { it.substringAfter("://").substringBefore('/') }.distinct()
        }
        assertEquals(
            listOf("open.bigmodel.cn", "api.kimi.com", "api.minimax.cn", "api.moonshot.cn"), hosts
        )
    }

    @Test
    fun `a pasted key with a line break is refused without a request and without repeating it`() {
        val error = Fetch(Credential.ApiKey("secret\nvalue")).error(PoeFetcher(services.http(clock), clock))
        assertEquals(Kind.SIGN_IN, error.kind)
        assertTrue("secret" !in error.detail.orEmpty())
        assertTrue(services.calls.isEmpty())
    }

    @Test
    fun `usual HTTP errors`() {
        val url = "https://api.poe.com/usage/current_balance"
        assertEquals(Kind.SIGN_IN, error(::PoeFetcher, url, status(401)).kind)
        assertEquals(Kind.SERVER, error(::PoeFetcher, url, status(502)).kind)
        assertEquals(Kind.UNEXPECTED_RESPONSE, error(::PoeFetcher, url, status(302)).kind)
        assertEquals(Kind.UNEXPECTED_RESPONSE, error(::PoeFetcher, url, json("<html>")).kind)
        val limited = error(::PoeFetcher, url, status(429).setHeader("Retry-After", "Thu, 24 Dec 2026 12:10:00 GMT"))
        assertEquals(Instant.parse("2026-12-24T12:10:00Z"), limited.retryAt)
        assertNull(error(::PoeFetcher, url, status(401)).retryAt)
    }
}
