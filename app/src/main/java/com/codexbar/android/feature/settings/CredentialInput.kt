package com.codexbar.android.feature.settings

import com.codexbar.android.core.data.phone.ClaudeFetcher
import com.codexbar.android.core.data.phone.CodexFetcher
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.LoginKind
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.parseJsonOrNull
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray

enum class InputField { SECRET, REFRESH_TOKEN, CLIENT_ID, CLIENT_SECRET }

/** What the user has typed for one service. Kept in memory only. */
data class CredentialDraft(
    val fields: Map<InputField, String> = emptyMap(),
    val region: Region? = null,
    /** Null while the user has not touched the switch. */
    val ownedByPhone: Boolean? = null
) {
    val isJson: Boolean get() = fields[InputField.SECRET].orEmpty().trimStart().startsWith("{")

    fun has(field: InputField): Boolean = !fields[field].isNullOrBlank()
}

sealed interface ParsedInput {
    data class Ready(val credential: Credential) : ParsedInput
    data object Missing : ParsedInput
    data object UnusableJson : ParsedInput
}

/** Accepts single tokens as well as the credential files the command line tools write. */
fun parseDraft(service: AiService, draft: CredentialDraft): ParsedInput {
    val secret = draft.fields[InputField.SECRET].orEmpty().trim()
    if (secret.isEmpty()) return ParsedInput.Missing
    val json = if (draft.isJson) {
        parseJsonOrNull(secret) as? JsonObject ?: return ParsedInput.UnusableJson
    } else {
        null
    }
    return when (service.login) {
        LoginKind.API_KEY -> {
            if (json != null) return ParsedInput.UnusableJson
            val region = service.regions.takeIf { it.isNotEmpty() }?.let { draft.region ?: it.first() }
            ParsedInput.Ready(Credential.ApiKey(token(secret), region))
        }
        LoginKind.CLAUDE_OAUTH -> claude(json, secret, draft)
        LoginKind.CODEX_OAUTH -> codex(json, secret, draft)
        LoginKind.GEMINI_OAUTH -> gemini(json, draft)
    }
}

private fun claude(json: JsonObject?, secret: String, draft: CredentialDraft): ParsedInput {
    if (json == null) {
        return ParsedInput.Ready(
            Credential.Claude(token(secret), draft.token(InputField.REFRESH_TOKEN), ownedByPhone = draft.ownedByPhone == true)
        )
    }
    val login = json.obj("claudeAiOauth") ?: json
    return ParsedInput.Ready(
        Credential.Claude(
            accessToken = login.string("accessToken") ?: return ParsedInput.UnusableJson,
            refreshToken = login.string("refreshToken"),
            expiresAt = login.instant("expiresAt"),
            scopes = (login["scopes"] as? JsonArray)
                ?.filterIsInstance<JsonPrimitive>()?.joinToString(" ") { it.content },
            plan = ClaudeFetcher.planName(login.string("subscriptionType"), login.string("rateLimitTier")),
            ownedByPhone = draft.ownedByPhone == true
        )
    )
}

private fun codex(json: JsonObject?, secret: String, draft: CredentialDraft): ParsedInput {
    if (json == null) {
        return ParsedInput.Ready(
            Credential.Codex(
                accessToken = token(secret),
                refreshToken = draft.token(InputField.REFRESH_TOKEN),
                ownedByPhone = draft.ownedByPhone == true
            )
        )
    }
    val tokens = json.obj("tokens") ?: json
    return ParsedInput.Ready(
        Credential.Codex(
            accessToken = tokens.string("access_token") ?: return ParsedInput.UnusableJson,
            refreshToken = tokens.string("refresh_token"),
            accountId = tokens.string("account_id") ?: tokens.string("id_token")?.let(CodexFetcher::accountId),
            refreshedAt = json.instant("last_refresh"),
            ownedByPhone = draft.ownedByPhone == true
        )
    )
}

private fun gemini(json: JsonObject?, draft: CredentialDraft): ParsedInput {
    if (json == null) return ParsedInput.UnusableJson
    return ParsedInput.Ready(
        Credential.Gemini(
            accessToken = json.string("access_token") ?: return ParsedInput.UnusableJson,
            refreshToken = json.string("refresh_token") ?: return ParsedInput.UnusableJson,
            expiresAt = json.instant("expiry_date"),
            clientId = draft.token(InputField.CLIENT_ID) ?: return ParsedInput.Missing,
            clientSecret = draft.token(InputField.CLIENT_SECRET) ?: return ParsedInput.Missing,
            idToken = json.string("id_token")
        )
    )
}

internal fun CredentialDraft.token(field: InputField): String? =
    fields[field]?.let(::token)?.takeIf { it.isNotEmpty() }

/** Copying from a terminal brings along quotes, line breaks or the word "Bearer". */
private fun token(text: String): String =
    text.trim().removePrefix("Bearer ").replace(Regex("\\s+"), "").trim('"', '\'')
