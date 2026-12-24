package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import java.time.Instant

/** Reads the usage of one service directly from its API. */
interface UsageFetcher {
    val service: AiService

    /** @throws java.io.IOException on failure; [UsageException] when the reason is known. */
    suspend fun fetch(session: CredentialSession): ProviderUsage
}

/** The credential used by one fetch. A renewed token goes through [update], so it is stored before use. */
class CredentialSession(
    credential: Credential,
    private val persist: suspend (Credential) -> Unit
) {
    var credential: Credential = credential
        private set

    suspend fun update(renewed: Credential) {
        credential = renewed
        persist(renewed)
    }

    fun apiKey(): Credential.ApiKey = credential as Credential.ApiKey
}

internal fun AiService.usage(
    fetchedAt: Instant,
    windows: List<UsageWindow> = emptyList(),
    amounts: List<UsageAmount> = emptyList(),
    plan: String? = null
) = ProviderUsage(
    id = id,
    name = displayName,
    accentColor = accentColor,
    plan = plan,
    windows = windows,
    amounts = amounts,
    fetchedAt = fetchedAt
)

internal fun unexpected(detail: String) = UsageException(UsageError.Kind.UNEXPECTED_RESPONSE, detail)
