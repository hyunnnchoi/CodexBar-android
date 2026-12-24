package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.ratio
import com.codexbar.android.core.network.string
import java.time.Clock
import javax.inject.Inject

class ElevenLabsFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.ELEVENLABS

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val response = http.get(
            "https://api.elevenlabs.io/v1/user/subscription",
            mapOf("xi-api-key" to session.apiKey().key)
        )
        if (response.code == 401 || response.code == 403) {
            val detail = response.jsonOrNull?.obj("detail")
            val reason = detail?.string("code") ?: detail?.string("status")
            if (reason == "missing_permissions" || reason == "insufficient_permissions") {
                throw UsageException(Kind.MISSING_PERMISSION, "user_read")
            }
        }
        val body = response.requireObject()
        val used = body.number("character_count") ?: throw unexpected("No character_count")
        val limit = body.number("character_limit") ?: throw unexpected("No character_limit")
        // Voice slots are left out: they are storage, not something that runs out and comes back.
        val windows = listOf(
            UsageWindow("credits", "Credits", ratio(used, limit), body.instant("next_character_count_reset_unix"))
        )
        val plan = body.string("tier")?.split('_')
            ?.joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
        return service.usage(clock.instant(), windows, plan = plan)
    }
}
