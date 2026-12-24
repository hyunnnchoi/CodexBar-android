package com.codexbar.android.core.data

import com.codexbar.android.core.data.desktop.DesktopClient
import com.codexbar.android.core.data.phone.CredentialSession
import com.codexbar.android.core.data.phone.UsageFetcher
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.security.CredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** What one attempt found out about a service the phone queries itself. */
sealed interface Reading {
    val service: AiService

    data class Fresh(override val service: AiService, val usage: ProviderUsage) : Reading
    data class Failed(override val service: AiService, val error: UsageError, val at: Instant) : Reading
}

/** Reads services directly, with the credentials stored on this phone. */
@Singleton
/** What a service answered to a login the user entered, and whether that login is now the stored one. */
class CheckedLogin(val reading: Reading, val isStored: Boolean)

class PhoneReader @Inject constructor(
    private val credentials: CredentialStore,
    private val clock: Clock,
    fetchers: Set<@JvmSuppressWildcards UsageFetcher>
) {
    private val fetchers = fetchers.associateBy { it.service }

    /** One request per service at a time: two renewals with the same single-use token would lock the user out. */
    private val locks = AiService.entries.associateWith { Mutex() }

    /** Asks all services at once and hands over each answer as it arrives, so a slow one holds up nobody. */
    suspend fun readAll(skip: Set<AiService>, onReading: suspend (Reading) -> Unit) = coroutineScope {
        (credentials.configured() - skip).forEach { service ->
            launch { read(service)?.let { onReading(it) } }
        }
    }

    private suspend fun read(service: AiService): Reading? = locks.getValue(service).withLock {
        // Loaded inside the lock, so a token renewed a moment ago is used instead of the spent one.
        val credential = credentials.load(service) ?: return null
        attempt(service, CredentialSession(credential) { credentials.replace(service, it) })
    }

    /**
     * Tries a credential the user entered and stores it unless the service refuses it. When the check
     * itself could not be made (no network, say), the credential is stored and the reason returned.
     */
    suspend fun checkAndSave(service: AiService, credential: Credential): CheckedLogin =
        locks.getValue(service).withLock {
            var isStored = false
            val session = CredentialSession(credential) {
                // A renewed token is stored even if the service then refuses to tell the usage: the one
                // that was entered no longer works.
                credentials.save(service, it)
                isStored = true
            }
            val reading = attempt(service, session)
            val refused = reading is Reading.Failed && !reading.error.isTransient
            if (!refused) {
                credentials.save(service, session.credential)
                isStored = true
            }
            CheckedLogin(reading, isStored)
        }

    suspend fun remove(service: AiService) = credentials.delete(service)

    private suspend fun attempt(service: AiService, session: CredentialSession): Reading = try {
        Reading.Fresh(service, fetchers.getValue(service).fetch(session))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Reading.Failed(service, e.toUsageError(), clock.instant())
    }
}

/** Reads the snapshot of the paired computer. */
@Singleton
class DesktopReader @Inject constructor(
    private val credentials: CredentialStore,
    private val client: DesktopClient
) {
    /**
     * @return null when another computer took its place meanwhile, so the answer is of no use any more.
     * @throws UsageException when the computer as a whole could not be read.
     */
    suspend fun readAll(forceRefresh: Boolean): List<ProviderUsage>? {
        val connection = credentials.loadDesktop() ?: throw UsageException(Kind.DESKTOP_NOT_CONFIGURED)
        val snapshot = try {
            client.snapshot(connection, forceRefresh)
        } catch (e: IOException) {
            if (credentials.loadDesktop() != connection) return null
            throw e
        }
        return snapshot.providers.takeIf { credentials.loadDesktop() == connection }
    }
}

internal fun Exception.toUsageError(): UsageError = when (this) {
    is UsageException -> error
    is IOException -> UsageError(Kind.NETWORK, javaClass.simpleName)
    else -> UsageError(Kind.UNEXPECTED_RESPONSE, javaClass.simpleName)
}
