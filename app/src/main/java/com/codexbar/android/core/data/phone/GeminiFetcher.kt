package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.JsonResponse
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.objects
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Clock
import javax.inject.Inject

/**
 * Gemini CLI quota. Google closed this to personal, AI Pro and AI Ultra accounts on 2026-06-18; Code
 * Assist Standard, Enterprise and Workspace accounts still work. The closure is reported as its own
 * error so that nobody keeps signing in again to fix it.
 */
class GeminiFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.GEMINI

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val expiresAt = session.gemini().expiresAt
        if (expiresAt != null && !expiresAt.isAfter(clock.instant().plusSeconds(60))) renew(session)

        var account = codeAssist(session, "loadCodeAssist", CLIENT_METADATA)
        if (account.code == 401) {
            renew(session)
            account = codeAssist(session, "loadCodeAssist", CLIENT_METADATA)
        }
        if (saysEnded(account)) throw UsageException(Kind.GEMINI_ENDED)
        val info = account.jsonOrNull.takeIf { account.isSuccessful }
        val tier = info?.obj("currentTier")?.string("id")
        val paidTier = info?.obj("paidTier")?.string("name")
        val isWorkspace = session.gemini().idToken?.let(::jwtClaims)?.string("hd") != null
        val ended = paidTier == null && !isWorkspace && tier != "standard-tier" &&
            info?.objects("ineligibleTiers").orEmpty().any {
                mentionsShutdown("${it.string("reasonCode")} ${it.string("reasonMessage")}")
            }
        if (ended && tier == null) throw UsageException(Kind.GEMINI_ENDED)

        val project = info?.string("cloudaicompanionProject")
            ?: info?.obj("cloudaicompanionProject")?.let { it.string("id") ?: it.string("projectId") }
        val quota = codeAssist(session, "retrieveUserQuota", buildJsonObject { project?.let { put("project", it) } })
        if (saysEnded(quota) || (quota.code == 403 && ended)) throw UsageException(Kind.GEMINI_ENDED)
        if (quota.code == 403) throw UsageException(Kind.MISSING_PERMISSION, "HTTP 403")

        val windows = mapWindows(quota.requireObject())
        if (windows.isEmpty()) throw unexpected("No quota in response")
        return service.usage(clock.instant(), windows, plan = planName(tier, paidTier, isWorkspace))
    }

    private fun CredentialSession.gemini() = credential as Credential.Gemini

    private suspend fun codeAssist(session: CredentialSession, method: String, body: JsonObject): JsonResponse =
        http.postJson(
            "https://cloudcode-pa.googleapis.com/v1internal:$method",
            mapOf("Authorization" to "Bearer ${session.gemini().accessToken}"),
            body
        )

    private suspend fun renew(session: CredentialSession) {
        val credential = session.gemini()
        val response = http.renewToken(
            TOKEN_URL,
            mapOf(
                "client_id" to credential.clientId,
                "client_secret" to credential.clientSecret,
                "refresh_token" to credential.refreshToken,
                "grant_type" to "refresh_token"
            )
        )
        if (!response.isSuccessful) {
            if (saysEnded(response)) throw UsageException(Kind.GEMINI_ENDED)
            if (response.code in setOf(400, 401)) {
                throw UsageException(Kind.SIGN_IN, response.jsonOrNull?.string("error") ?: "HTTP ${response.code}")
            }
            throw response.failure()
        }
        val body = response.requireObject()
        session.update(
            credential.copy(
                accessToken = body.string("access_token") ?: throw unexpected("Token renewal returned no token"),
                refreshToken = body.string("refresh_token") ?: credential.refreshToken,
                expiresAt = clock.instant().plusSeconds(body.number("expires_in")?.toLong() ?: 3600),
                idToken = body.string("id_token") ?: credential.idToken
            )
        )
    }

    /** One window per model family: the most used model decides, together with its own reset time. */
    private fun mapWindows(body: JsonObject): List<UsageWindow> {
        val byFamily = body.objects("buckets").mapNotNull { bucket ->
            val model = bucket.string("modelId")?.lowercase() ?: return@mapNotNull null
            val remaining = bucket.number("remainingFraction") ?: return@mapNotNull null
            val family = when {
                "flash-lite" in model -> "Flash Lite"
                "flash" in model -> "Flash"
                "pro" in model -> "Pro"
                else -> return@mapNotNull null
            }
            family to UsageWindow(
                id = slug(family),
                label = family,
                usedFraction = (1.0 - remaining).coerceIn(0.0, 1.0),
                resetsAt = bucket.instant("resetTime"),
                windowSeconds = UsageWindow.DAY
            )
        }.groupBy({ it.first }, { it.second })
        return listOf("Pro", "Flash", "Flash Lite").mapNotNull { family ->
            byFamily[family]?.maxByOrNull { it.usedFraction!! }
        }
    }

    private fun planName(tier: String?, paidTier: String?, isWorkspace: Boolean): String? = when {
        paidTier != null -> paidTier
        tier == "standard-tier" -> "Paid"
        tier == "free-tier" -> if (isWorkspace) "Workspace" else "Free"
        tier == "legacy-tier" -> "Legacy"
        else -> null
    }

    private fun saysEnded(response: JsonResponse) = !response.isSuccessful && mentionsShutdown(response.text)

    private fun mentionsShutdown(text: String): Boolean {
        val message = text.lowercase()
        return "unsupported_client" in message || "ineligibletiererror" in message ||
            ("migrate" in message && "antigravity" in message && "gemini" in message) ||
            ("no longer supported" in message && "gemini code assist" in message)
    }

    companion object {
        const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private val CLIENT_METADATA = buildJsonObject {
            putJsonObject("metadata") {
                put("ideType", "GEMINI_CLI")
                put("pluginType", "GEMINI")
            }
        }
    }
}
