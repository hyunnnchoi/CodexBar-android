package com.codexbar.android.core.security

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageException
import kotlinx.coroutines.flow.Flow

/** What the settings may show about a stored login: everything but the secrets. */
data class LoginInfo(
    val region: Region? = null,
    val ownedByPhone: Boolean = false,
    val hasRefreshToken: Boolean = false
)

/**
 * The only place secrets are kept. All functions throw a [UsageException] of kind STORAGE when Android's
 * keystore does not work; the flows say null then and catch up as soon as it does.
 */
interface CredentialStore {
    /** Stored logins, the current ones first. Null while they cannot be read, which is not the same as none. */
    val logins: Flow<Map<AiService, LoginInfo>?>

    /** Address of the paired computer, without its token. */
    val desktopUrl: Flow<String?>

    /** Services with a stored login. */
    suspend fun configured(): Set<AiService>

    suspend fun load(service: AiService): Credential?

    /** Returns only once the credential is on disk: losing a rotated token means signing in again. */
    suspend fun save(service: AiService, credential: Credential)

    /** Saves a renewed login, unless the old one was deleted while it was being renewed. */
    suspend fun replace(service: AiService, credential: Credential)

    suspend fun delete(service: AiService)

    suspend fun loadDesktop(): DesktopConnection?
    suspend fun saveDesktop(connection: DesktopConnection)
    suspend fun deleteDesktop()

    suspend fun deleteAll()
}
