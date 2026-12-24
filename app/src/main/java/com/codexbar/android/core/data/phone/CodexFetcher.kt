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
import com.codexbar.android.core.network.parseJsonOrNull
import com.codexbar.android.core.network.percentToFraction
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Duration
import java.util.Base64
import javax.inject.Inject

class CodexFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.CODEX

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        if (shouldRenew(session.codex())) renew(session)
        var response = requestUsage(session.codex())
        if (response.code == 401) {
            renew(session)
            response = requestUsage(session.codex())
        }
        // Only 401 speaks about the login. 403 also comes from the edge network in front of ChatGPT.
        if (response.code == 403) throw UsageException(Kind.SERVER, "HTTP 403")
        return map(response.requireObject())
    }

    private fun CredentialSession.codex() = credential as Credential.Codex

    /** Renews early only what this phone owns, and by the rule of the official client. */
    private fun shouldRenew(credential: Credential.Codex): Boolean {
        if (!credential.ownedByPhone || credential.refreshToken.isNullOrBlank()) return false
        val now = clock.instant()
        jwtClaims(credential.accessToken)?.instant("exp")?.let { return !it.isAfter(now.plus(RENEW_MARGIN)) }
        return credential.refreshedAt?.let { it.plus(MAX_TOKEN_AGE).isBefore(now) } ?: false
    }

    private suspend fun requestUsage(credential: Credential.Codex): JsonResponse {
        val headers = buildMap {
            put("Authorization", "Bearer ${credential.accessToken}")
            (credential.accountId ?: accountId(credential.accessToken))?.let { put("ChatGPT-Account-Id", it) }
        }
        return http.get(USAGE_URL, headers)
    }

    private suspend fun renew(session: CredentialSession) {
        val credential = session.codex()
        val refreshToken = credential.refreshToken
        if (!credential.ownedByPhone) throw UsageException(Kind.SHARED_LOGIN_EXPIRED)
        if (refreshToken.isNullOrBlank()) throw UsageException(Kind.SIGN_IN, "No refresh token")
        val response = http.renewToken(TOKEN_URL, buildJsonObject {
            put("client_id", CLIENT_ID)
            put("grant_type", "refresh_token")
            put("refresh_token", refreshToken)
        })
        if (!response.isSuccessful) {
            val code = errorCode(response.jsonOrNull)
            if (response.code == 401 || code in DEAD_TOKEN_CODES || (response.code == 400 && code == "invalid_grant")) {
                throw UsageException(Kind.SIGN_IN, code ?: "HTTP ${response.code}")
            }
            if (response.code == 429) throw response.failure()
            throw UsageException(Kind.SERVER, "Token renewal: HTTP ${response.code}")
        }
        val body = response.requireObject()
        val accessToken = body.string("access_token") ?: throw unexpected("Token renewal returned no token")
        session.update(
            credential.copy(
                accessToken = accessToken,
                refreshToken = body.string("refresh_token") ?: refreshToken,
                accountId = credential.accountId ?: body.string("id_token")?.let(::accountId),
                refreshedAt = clock.instant()
            )
        )
    }

    private fun errorCode(body: JsonObject?): String? =
        (body?.string("error") ?: body?.obj("error")?.string("code") ?: body?.string("code"))?.lowercase()

    private fun map(body: JsonObject): ProviderUsage {
        val limits = body.obj("rate_limit")
        val main = listOfNotNull(
            limits?.obj("primary_window")?.let(::window),
            limits?.obj("secondary_window")?.let(::window)
        ).sortedBy { it.windowSeconds ?: Long.MAX_VALUE }
        val extra = body.objects("additional_rate_limits").flatMap(::additional)
        val windows = (main + extra).distinctBy { it.id }
        val amounts = listOfNotNull(credits(body), spendLimit(body))
        if (windows.isEmpty() && amounts.isEmpty() && limits == null) throw unexpected("No usage in response")
        return service.usage(clock.instant(), windows, amounts, planName(body.string("plan_type")))
    }

    /** The slot says nothing about the length: a weekly window can arrive as the primary one. */
    private fun window(source: JsonObject): UsageWindow? {
        val used = percentToFraction(source.number("used_percent")) ?: return null
        val seconds = source.number("limit_window_seconds")?.toLong()?.takeIf { it > 0 }
        val (id, label) = nameFor(seconds)
        return UsageWindow(id, label, used, source.instant("reset_at"), seconds)
    }

    private fun nameFor(seconds: Long?): Pair<String, String> = when {
        seconds == null || seconds == UsageWindow.FIVE_HOURS -> "session" to "Session"
        seconds == UsageWindow.WEEK -> "weekly" to "Weekly"
        seconds == 30 * UsageWindow.DAY -> "monthly" to "Monthly"
        seconds % UsageWindow.DAY == 0L -> (seconds / UsageWindow.DAY).let { "window-${it}d" to "$it-day" }
        else -> (seconds / 3600).coerceAtLeast(1).let { "window-${it}h" to "$it-hour" }
    }

    private fun additional(entry: JsonObject): List<UsageWindow> {
        val name = entry.string("limit_name") ?: entry.string("metered_feature") ?: return emptyList()
        val limits = entry.obj("rate_limit") ?: return emptyList()
        val spark = listOfNotNull(name, entry.string("metered_feature")).any { it.contains("spark", true) }
        val prefix = if (spark) "codex-spark" else "codex-" + slug(entry.string("metered_feature") ?: name)
        val title = if (spark) "Spark" else name
        return listOfNotNull(
            limits.obj("primary_window")?.let(::window),
            limits.obj("secondary_window")?.let(::window)
        ).map { it.copy(id = "$prefix-${it.id}", label = "$title · ${it.label}") }
    }

    private fun credits(body: JsonObject): UsageAmount? {
        val credits = body.obj("credits") ?: return null
        if (credits.boolean("unlimited") == true) return null
        // A null balance means "not disclosed", never zero.
        val balance = credits.number("balance") ?: return null
        if (balance <= 0 && credits.boolean("has_credits") != true) return null
        return UsageAmount(AmountKind.BALANCE, balance, unit = "credits")
    }

    private fun spendLimit(body: JsonObject): UsageAmount? {
        val source = listOfNotNull(
            body.obj("individual_limit"),
            body.obj("rate_limit")?.obj("individual_limit"),
            body.obj("spend_control")?.obj("individual_limit")
        ).firstOrNull { (it.number("limit") ?: 0.0) > 0 } ?: return null
        val limit = source.number("limit")!!
        val used = source.number("used")
            ?: source.number("remaining_percent")?.let { limit * (100 - it) / 100 }
            ?: return null
        val unit = source.string("unit")?.let { if (it.equals("usd", true)) "USD" else it } ?: "credits"
        return UsageAmount(AmountKind.EXTRA_USAGE, used, limit, unit)
    }

    companion object {
        const val USAGE_URL = "https://chatgpt.com/backend-api/wham/usage"
        const val TOKEN_URL = "https://auth.openai.com/oauth/token"
        private const val CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        private const val AUTH_CLAIM = "https://api.openai.com/auth"
        private val RENEW_MARGIN: Duration = Duration.ofMinutes(5)
        private val MAX_TOKEN_AGE: Duration = Duration.ofDays(8)
        private val DEAD_TOKEN_CODES =
            setOf("refresh_token_expired", "refresh_token_reused", "refresh_token_invalidated")

        fun accountId(jwt: String): String? = jwtClaims(jwt)?.let {
            it.obj(AUTH_CLAIM)?.string("chatgpt_account_id") ?: it.string("chatgpt_account_id")
        }

        fun planName(raw: String?): String? = when (raw?.lowercase()) {
            null -> null
            "prolite", "pro_lite" -> "Pro Lite"
            "promax", "pro_max" -> "Pro Max"
            "k12" -> "K12"
            else -> raw.split('_', '-').filter { it.isNotEmpty() }
                .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
        }
    }
}

/** Reads the payload of a JWT without checking its signature: only dates and ids are taken from it. */
internal fun jwtClaims(jwt: String): JsonObject? {
    val payload = jwt.split('.').takeIf { it.size == 3 }?.get(1) ?: return null
    val decoded = runCatching { String(Base64.getUrlDecoder().decode(payload.trimEnd('='))) }.getOrNull()
    return decoded?.let(::parseJsonOrNull) as? JsonObject
}
