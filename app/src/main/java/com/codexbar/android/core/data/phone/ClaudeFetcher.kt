package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.JsonResponse
import com.codexbar.android.core.network.boolean
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.objects
import com.codexbar.android.core.network.percentToFraction
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import java.time.Instant
import java.util.Locale
import javax.inject.Inject

class ClaudeFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.CLAUDE

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        if (isExpired(session.claude())) renew(session)
        var response = requestUsage(session.claude())
        if (response.code == 401) {
            renew(session)
            response = requestUsage(session.claude())
        }
        if (response.code == 403 && "user:profile" in response.text) {
            throw UsageException(Kind.MISSING_PERMISSION, "user:profile")
        }
        return map(response.requireObject(), session.claude().plan)
    }

    private fun CredentialSession.claude() = credential as Credential.Claude

    private fun isExpired(credential: Credential.Claude): Boolean {
        val margin = if (credential.ownedByPhone) RENEW_MARGIN_SECONDS else 0
        return credential.expiresAt?.isAfter(clock.instant().plusSeconds(margin)) == false
    }

    private suspend fun requestUsage(credential: Credential.Claude): JsonResponse = http.get(
        USAGE_URL,
        mapOf(
            "Authorization" to "Bearer ${credential.accessToken}",
            "anthropic-beta" to "oauth-2025-04-20"
        )
    )

    /** Uses up the stored refresh token, so this runs only for a login that belongs to this phone. */
    private suspend fun renew(session: CredentialSession) {
        val credential = session.claude()
        val refreshToken = credential.refreshToken
        if (!credential.ownedByPhone) throw UsageException(Kind.SHARED_LOGIN_EXPIRED)
        if (refreshToken.isNullOrBlank()) throw UsageException(Kind.SIGN_IN, "No refresh token")
        val response = http.renewToken(
            TOKEN_URL,
            mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to CLIENT_ID)
        )
        if (!response.isSuccessful) {
            val rejected = response.code in setOf(400, 401) &&
                response.jsonOrNull?.string("error").equals("invalid_grant", ignoreCase = true)
            if (rejected) throw UsageException(Kind.SIGN_IN, "invalid_grant")
            // Any other answer says nothing about the login itself; keep it and try again later.
            if (response.code == 429) throw response.failure()
            throw UsageException(Kind.SERVER, "Token renewal: HTTP ${response.code}")
        }
        val body = response.requireObject()
        val accessToken = body.string("access_token") ?: throw unexpected("Token renewal returned no token")
        session.update(
            credential.copy(
                accessToken = accessToken,
                refreshToken = body.string("refresh_token") ?: refreshToken,
                expiresAt = body.number("expires_in")?.let { clock.instant().plusSeconds(it.toLong()) }
            )
        )
    }

    private fun map(body: JsonObject, plan: String?): ProviderUsage {
        val windows = buildList {
            window(body, "five_hour", "session", "Session", UsageWindow.FIVE_HOURS)?.let(::add)
            (window(body, "seven_day", "weekly", "Weekly", UsageWindow.WEEK)
                ?: window(body, "seven_day_oauth_apps", "weekly", "Weekly", UsageWindow.WEEK))?.let(::add)
            window(body, "seven_day_sonnet", "sonnet", "Sonnet", UsageWindow.WEEK)?.let(::add)
            window(body, "seven_day_opus", "opus", "Opus", UsageWindow.WEEK)?.let(::add)
            addAll(body.objects("limits").mapNotNull(::scopedWeekly).distinctBy { it.id })
            ROUTINE_KEYS.firstNotNullOfOrNull {
                window(body, it, "claude-routines", "Daily Routines", UsageWindow.WEEK)
            }?.let(::add)
        }
        val amounts = listOfNotNull(extraUsage(body), cloudCredits(body))
        if (windows.isEmpty() && amounts.isEmpty()) throw unexpected("No usage in response")
        return service.usage(clock.instant(), windows, amounts, plan)
    }

    private fun window(body: JsonObject, key: String, id: String, label: String, seconds: Long): UsageWindow? {
        val source = body.obj(key) ?: return null
        val used = percentToFraction(source.number("utilization")) ?: return null
        return UsageWindow(id, label, used, source.instant("resets_at"), seconds)
    }

    /** Weekly caps for single models. They replaced `seven_day_sonnet` and `seven_day_opus`. */
    private fun scopedWeekly(entry: JsonObject): UsageWindow? {
        if (entry.string("kind") != "weekly_scoped") return null
        val model = entry.obj("scope")?.obj("model") ?: return null
        val name = model.string("display_name") ?: return null
        val key = slug(model.string("id") ?: name)
        if (slug(name) == "all-models" || key.endsWith("all-models")) return null
        val used = percentToFraction(entry.number("percent")) ?: return null
        return UsageWindow(
            "claude-weekly-scoped-$key", "$name only", used, entry.instant("resets_at"), UsageWindow.WEEK
        )
    }

    /** `extra_usage` counts in cents. */
    private fun extraUsage(body: JsonObject): UsageAmount? {
        val extra = body.obj("extra_usage")?.takeIf { it.boolean("is_enabled") == true } ?: return null
        val used = extra.number("used_credits") ?: return null
        return UsageAmount(
            AmountKind.EXTRA_USAGE,
            value = used / 100,
            limit = extra.number("monthly_limit")?.div(100),
            unit = extra.string("currency") ?: "USD"
        )
    }

    /** Promotional credit, published under a code name. In dollars, unlike `extra_usage`. */
    private fun cloudCredits(body: JsonObject): UsageAmount? {
        val credit = body.obj("iguana_necktie") ?: return null
        if (credit.string("locked_reason") != null) return null
        if (credit.instant("resets_at")?.isAfter(clock.instant()) == false) return null
        val limit = credit.number("limit_dollars")
        val left = credit.number("remaining_dollars")
            ?: limit?.minus(credit.number("used_dollars") ?: 0.0)
            ?: return null
        return UsageAmount(AmountKind.BALANCE, left.coerceAtLeast(0.0), unit = "USD")
    }

    companion object {
        const val USAGE_URL = "https://api.anthropic.com/api/oauth/usage"
        const val TOKEN_URL = "https://platform.claude.com/v1/oauth/token"
        private const val CLIENT_ID = "9d1c250a-e61b-44d9-88ed-5944d1962f5e"
        private const val RENEW_MARGIN_SECONDS = 300L
        private val ROUTINE_KEYS = listOf(
            "seven_day_routines", "seven_day_claude_routines", "claude_routines", "routines", "routine",
            "seven_day_cowork", "cowork"
        )

        /**
         * The tier adds the size of a Max plan: "default_claude_max_20x" → "Max 20x". It says nothing
         * about the plan itself when the subscription is known: Team seats can have a Max tier too.
         */
        fun planName(subscriptionType: String?, rateLimitTier: String?): String? {
            val tier = rateLimitTier.orEmpty().lowercase(Locale.ROOT)
            return planIn(subscriptionType.orEmpty().lowercase(Locale.ROOT), tier) ?: planIn(tier, tier)
        }

        private fun planIn(source: String, tier: String): String? = when {
            "max" in source -> Regex("max_(\\d+x)").find(tier)?.let { "Max ${it.groupValues[1]}" } ?: "Max"
            "enterprise" in source -> "Enterprise"
            "team" in source -> "Team"
            "pro" in source -> "Pro"
            else -> null
        }
    }
}

internal fun slug(text: String): String =
    text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-')
