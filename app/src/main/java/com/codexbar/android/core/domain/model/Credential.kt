package com.codexbar.android.core.domain.model

import java.time.Instant

/**
 * Claude and Codex rotate refresh tokens: each one works exactly once. A login copied from a computer
 * is still in use there, so renewing it here would sign the computer out, or the other way round.
 * `ownedByPhone` is the user's statement that nothing else uses the login. Without it the access token
 * is used until it expires and never renewed.
 */
sealed interface Credential {

    /** Whether readings taken with [other] still describe the account behind this login. */
    fun isSameLogin(other: Credential): Boolean = when {
        this is Claude && other is Claude -> accessToken == other.accessToken
        this is Codex && other is Codex -> accessToken == other.accessToken
        else -> this == other
    }

    data class Claude(
        val accessToken: String,
        val refreshToken: String? = null,
        val expiresAt: Instant? = null,
        val scopes: String? = null,
        val plan: String? = null,
        val ownedByPhone: Boolean = false
    ) : Credential

    data class Codex(
        val accessToken: String,
        val refreshToken: String? = null,
        val accountId: String? = null,
        val refreshedAt: Instant? = null,
        val ownedByPhone: Boolean = false
    ) : Credential

    data class Gemini(
        val accessToken: String,
        val refreshToken: String,
        val expiresAt: Instant?,
        val clientId: String,
        val clientSecret: String,
        val idToken: String? = null
    ) : Credential

    data class ApiKey(
        val key: String,
        val region: Region? = null
    ) : Credential
}

/** Where CodexBar's desktop server is reachable, and the token that opens it. */
data class DesktopConnection(
    val url: String,
    val token: String
)
