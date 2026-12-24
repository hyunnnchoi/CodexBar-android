package com.codexbar.android.feature.settings

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.Region
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class CredentialInputTest {

    private fun parse(service: AiService, secret: String, owned: Boolean = false, vararg more: Pair<InputField, String>) =
        parseDraft(service, CredentialDraft(mapOf(InputField.SECRET to secret) + more, ownedByPhone = owned))

    private fun ready(credential: Credential) = ParsedInput.Ready(credential)

    @Test
    fun `accepts Claude Code's credential file and a single token`() {
        val file = """{"claudeAiOauth":{"accessToken":"a","refreshToken":"r","expiresAt":1783038600000,
            "scopes":["user:inference","user:profile"],"subscriptionType":"max","rateLimitTier":"default_claude_max_5x"}}"""
        assertEquals(
            ready(
                Credential.Claude("a", "r", Instant.ofEpochMilli(1783038600000), "user:inference user:profile", "Max 5x", true)
            ),
            parse(AiService.CLAUDE, file, owned = true)
        )
        assertEquals(ready(Credential.Claude("sk-ant-oat01-x")), parse(AiService.CLAUDE, " \"sk-ant-\noat01-x\" "))
    }

    @Test
    fun `accepts Codex's auth file and a single token`() {
        assertEquals(
            ready(Credential.Codex("a", "r", "x", Instant.parse("2026-12-20T10:00:00Z"))),
            parse(
                AiService.CODEX,
                """{"OPENAI_API_KEY":null,"tokens":{"id_token":"i","access_token":"a","refresh_token":"r","account_id":"x"},"last_refresh":"2026-12-20T10:00:00Z"}"""
            )
        )
        assertEquals(
            ready(Credential.Codex("a", "r", ownedByPhone = true)),
            parse(AiService.CODEX, "Bearer a", true, InputField.REFRESH_TOKEN to " r ")
        )
    }

    @Test
    fun `Gemini needs the file and both client values`() {
        val file = """{"access_token":"a","refresh_token":"r","expiry_date":1783038600000}"""
        assertEquals(ParsedInput.Missing, parse(AiService.GEMINI, file))
        assertEquals(
            ready(Credential.Gemini("a", "r", Instant.ofEpochMilli(1783038600000), "c", "s")),
            parse(AiService.GEMINI, file, false, InputField.CLIENT_ID to "c", InputField.CLIENT_SECRET to "s")
        )
        assertEquals(ParsedInput.UnusableJson, parse(AiService.GEMINI, "token"))
    }

    @Test
    fun `cleans keys and picks the first region unless told otherwise`() {
        assertEquals(ready(Credential.ApiKey("sk-1")), parse(AiService.DEEPSEEK, "sk-1\n"))
        assertEquals(ready(Credential.ApiKey("k", Region.GLOBAL)), parse(AiService.ZAI, "k"))
        assertEquals(
            ready(Credential.ApiKey("k", Region.CHINA)),
            parseDraft(AiService.ZAI, CredentialDraft(mapOf(InputField.SECRET to "k"), Region.CHINA))
        )
    }

    @Test
    fun `refuses empty and unusable input`() {
        assertEquals(ParsedInput.Missing, parse(AiService.POE, "  "))
        for (service in listOf(AiService.CLAUDE, AiService.CODEX, AiService.POE)) {
            assertEquals(ParsedInput.UnusableJson, parse(service, "{\"half\":"))
            assertEquals(ParsedInput.UnusableJson, parse(service, "{\"other\":1}"))
        }
    }
}
