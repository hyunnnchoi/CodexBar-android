package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageAmount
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
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

class MiniMaxFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.MINIMAX

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val credential = session.apiKey()
        val urls = if (credential.region == Region.CHINA) CHINA_URLS else GLOBAL_URLS
        var failure: UsageException? = null
        for (url in urls) {
            val response = http.get(url, mapOf("Authorization" to "Bearer ${credential.key}"))
            // A busy or broken server is not a reason to try an older address.
            if (response.code == 429 || response.code >= 500) throw response.failure()
            try {
                return map(response)
            } catch (e: UsageException) {
                // Keep the most telling error: a refused key beats "not found" on the other address.
                if (failure == null || e.error.kind == Kind.SIGN_IN) failure = e
            }
        }
        throw failure!!
    }

    private fun map(response: JsonResponse): ProviderUsage {
        val root = response.requireObject()
        val body = root.obj("data") ?: root
        val status = root.obj("base_resp") ?: body.obj("base_resp")
        val code = status?.number("status_code")?.toInt() ?: 0
        if (code != 0) {
            val message = status?.string("status_msg")
            val refused = code in setOf(1003, 1004, 1016) ||
                message?.contains("invalid api key", ignoreCase = true) == true
            throw UsageException(if (refused) Kind.SIGN_IN else Kind.UNEXPECTED_RESPONSE, message ?: "Status $code")
        }
        val models = body.objects("model_remains").sortedByDescending { it.string("model_name") == "general" }
        if (models.isEmpty()) throw unexpected("No quota in response")
        val now = clock.instant()
        val several = models.count { interval(it, now) != null } > 1
        val windows = models.flatMap { model ->
            val name = model.string("model_name") ?: "general"
            val prefix = if (name == "general") "" else slug(name) + "-"
            val title = if (name == "general" || !several) "" else "$name · "
            listOfNotNull(
                interval(model, now)?.let { it.copy(id = prefix + it.id, label = title + it.label) },
                weekly(model, name, now)?.let { it.copy(id = prefix + it.id, label = title + it.label) }
            )
        }
        val points = POINT_KEYS.firstNotNullOfOrNull { body.number(it) }
        return service.usage(
            clock.instant(),
            windows,
            listOfNotNull(points?.let { UsageAmount(AmountKind.BALANCE, it, unit = "points") }),
            PLAN_KEYS.firstNotNullOfOrNull { body.string(it) } ?: body.obj("current_combo_card")?.string("title")
        )
    }

    private fun interval(model: JsonObject, now: Instant): UsageWindow? {
        val used = usedFraction(model, "current_interval") ?: return null
        val end = model.instant("end_time")
        val hours = model.instant("start_time")?.let { start -> end?.let { Duration.between(start, it).toHours() } }
        val (id, label) = when (hours) {
            null, 4L, 5L, 6L -> "session" to "Session"
            23L, 24L, 25L -> "daily" to "Daily"
            else -> "window-${hours}h" to "$hours-hour"
        }
        val length = if (id == "session") UsageWindow.FIVE_HOURS else hours!! * 3600
        return UsageWindow(id, label, used, resetsAt(end, model.number("remains_time"), now), length)
    }

    private fun weekly(model: JsonObject, name: String, now: Instant): UsageWindow? {
        val isText = name == "general" || name.contains("minimax-m", ignoreCase = true)
        if (!isText) return null
        val used = usedFraction(model, "current_weekly") ?: return null
        val end = resetsAt(model.instant("weekly_end_time"), model.number("weekly_remains_time"), now)
        return UsageWindow("weekly", "Weekly", used, end, UsageWindow.WEEK)
    }

    private fun usedFraction(model: JsonObject, prefix: String): Double? {
        if (model.number("${prefix}_status") == STATUS_NO_LIMIT) return null
        percent(model, "${prefix}_used_percent")?.let { used ->
            val total = percent(model, "${prefix}_total_percent")?.takeIf { it > 0 } ?: 100.0
            return (used / total).coerceIn(0.0, 1.0)
        }
        percent(model, "${prefix}_remaining_percent")?.let { return ((100 - it) / 100).coerceIn(0.0, 1.0) }
        val total = model.number("${prefix}_total_count")?.takeIf { it > 0 } ?: return null
        // Despite its name this field holds what is left.
        val left = model.number("${prefix}_usage_count") ?: return null
        return ((total - left) / total).coerceIn(0.0, 1.0)
    }

    /** Either a number or text such as "8%". */
    private fun percent(model: JsonObject, key: String): Double? =
        model.number(key) ?: model.string(key)?.removeSuffix("%")?.trim()?.toDoubleOrNull()

    private fun resetsAt(end: Instant?, remains: Double?, now: Instant): Instant? {
        if (end != null && end.isAfter(now)) return end
        val left = remains?.takeIf { it > 0 } ?: return null
        return now.plusMillis((if (left > 1_000_000) left else left * 1000).toLong())
    }

    private companion object {
        const val STATUS_NO_LIMIT = 3.0

        /** The documented address first, then the ones used before it. */
        val GLOBAL_URLS = listOf(
            "https://api.minimax.io/backend/account/token_plan/remains_percent",
            "https://api.minimax.io/v1/token_plan/remains",
            "https://api.minimax.io/v1/api/openplatform/coding_plan/remains"
        )
        val CHINA_URLS = listOf(
            "https://api.minimax.cn/backend/account/token_plan/remains_percent",
            "https://api.minimaxi.com/v1/token_plan/remains",
            "https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains"
        )
        val POINT_KEYS = listOf("points_balance", "point_balance", "credits_balance", "credit_balance")
        val PLAN_KEYS = listOf("current_subscribe_title", "plan_name", "combo_title", "current_plan_title")
    }
}
