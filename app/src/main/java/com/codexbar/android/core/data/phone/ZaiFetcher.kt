package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.JsonResponse
import com.codexbar.android.core.network.boolean
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.list
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.objects
import com.codexbar.android.core.network.percentToFraction
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import java.time.Instant
import javax.inject.Inject

class ZaiFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.ZAI

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val credential = session.apiKey()
        val host = if (credential.region == Region.CHINA) "open.bigmodel.cn" else "api.z.ai"
        val url = "https://$host/api/monitor/usage/quota/limit"
        var response = http.get(url, mapOf("Authorization" to "Bearer ${credential.key}"))
        // The vendor's own script sends the key without "Bearer"; some accounts accept only that.
        if (isAuthFailure(response)) response = http.get(url, mapOf("Authorization" to credential.key))
        return map(response)
    }

    private fun isAuthFailure(response: JsonResponse): Boolean {
        if (response.code == 401 || response.code == 403) return true
        val code = response.jsonOrNull?.number("code")?.toInt() ?: return false
        return code == 401 || code in 1000..1005
    }

    private fun map(response: JsonResponse): ProviderUsage {
        if (isAuthFailure(response)) throw UsageException(Kind.SIGN_IN, response.jsonOrNull?.string("msg"))
        val body = response.requireObject()
        // Errors arrive with HTTP 200.
        if (body.boolean("success") != true || body.number("code") != 200.0) {
            val message = body.string("msg")
            val noPlan = message?.contains("coding plan", ignoreCase = true) == true
            throw UsageException(if (noPlan) Kind.NO_PLAN else Kind.UNEXPECTED_RESPONSE, message)
        }
        val data = body.obj("data")
        if (data?.list("limits") == null) throw unexpected("No limits in response")
        val limits = data.objects("limits")
        val plan = limits.filter { it.string("type") in PLAN_TYPES }
            .mapNotNull { entry -> usedFraction(entry)?.let { entry to it } }
            .map { (entry, used) ->
                val seconds = windowSeconds(entry)
                val (id, label) = when (seconds) {
                    UsageWindow.FIVE_HOURS -> "session" to "Session"
                    UsageWindow.WEEK -> "weekly" to "Weekly"
                    null -> "plan" to "Plan"
                    else -> "window-$seconds" to "${seconds / 3600}-hour"
                }
                UsageWindow(id, label, used, resetOf(entry, seconds), seconds)
            }
            .sortedBy { it.windowSeconds ?: Long.MAX_VALUE }
        // Unit 5 / number 1 would read "one minute" but marks the monthly allowance of tool calls.
        val tools = limits.lastOrNull { it.string("type") == "TIME_LIMIT" }
            ?.let { entry -> usedFraction(entry)?.let { UsageWindow("mcp", "MCP tools", it, entry.instant("nextResetTime")) } }
        val windows = (plan + listOfNotNull(tools)).distinctBy { it.id }
        if (windows.isEmpty()) throw UsageException(Kind.NO_PLAN)
        val name = PLAN_KEYS.firstNotNullOfOrNull { data.string(it) }
        return service.usage(clock.instant(), windows, plan = name?.replaceFirstChar { it.uppercase() })
    }

    /** The five-hour entry sometimes names a time further away than the window is long. */
    private fun resetOf(entry: JsonObject, seconds: Long?): Instant? {
        val latest = clock.instant().plusSeconds(UsageWindow.FIVE_HOURS + 60)
        return entry.instant("nextResetTime")
            ?.takeUnless { seconds == UsageWindow.FIVE_HOURS && it.isAfter(latest) }
    }

    /** `usage` is the allowance and `currentValue` what was used of it. */
    private fun usedFraction(entry: JsonObject): Double? {
        val allowance = entry.number("usage")
        val current = entry.number("currentValue")
        val remaining = entry.number("remaining")
        if (allowance != null && allowance > 0 && (current != null || remaining != null)) {
            val used = maxOf(remaining?.let { allowance - it } ?: 0.0, current ?: 0.0)
            return (used / allowance).coerceIn(0.0, 1.0)
        }
        return percentToFraction(entry.number("percentage"))
    }

    private fun windowSeconds(entry: JsonObject): Long? {
        val count = entry.number("number")?.toLong()?.takeIf { it > 0 } ?: return null
        val unit = when (entry.number("unit")?.toInt()) {
            1 -> UsageWindow.DAY
            3 -> 3600L
            5 -> 60L
            6 -> UsageWindow.WEEK
            else -> return null
        }
        return count * unit
    }

    private companion object {
        val PLAN_TYPES = setOf("TOKENS_LIMIT", "CREDIT_LIMIT")
        val PLAN_KEYS = listOf("planName", "plan", "plan_type", "packageName", "level")
    }
}
