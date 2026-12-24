package com.codexbar.android.testing

import androidx.datastore.core.DataStore
import com.codexbar.android.core.data.phone.CredentialSession
import com.codexbar.android.core.data.phone.UsageFetcher
import com.codexbar.android.core.data.phone.usage
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.security.CredentialStore
import com.codexbar.android.core.security.LoginInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import java.time.Clock
import java.time.Instant

class MemoryCredentialStore(vararg initial: Pair<AiService, Credential>) : CredentialStore {
    val saved = MutableStateFlow(initial.toMap())
    val desktop = MutableStateFlow<DesktopConnection?>(null)

    /** Behaves like a phone whose keystore does not answer. */
    var isBroken = false

    private fun <T> access(block: () -> T): T =
        if (isBroken) throw UsageException(UsageError.Kind.STORAGE) else block()

    override val logins: Flow<Map<AiService, LoginInfo>?> = saved.map { logins ->
        if (isBroken) null else logins.mapValues { (_, login) ->
            when (login) {
                is Credential.Claude -> LoginInfo(null, login.ownedByPhone, login.refreshToken != null)
                is Credential.Codex -> LoginInfo(null, login.ownedByPhone, login.refreshToken != null)
                is Credential.Gemini -> LoginInfo()
                is Credential.ApiKey -> LoginInfo(region = login.region)
            }
        }
    }
    override val desktopUrl: Flow<String?> = desktop.map { it?.url }
    override suspend fun configured() = access { saved.value.keys }
    override suspend fun load(service: AiService) = access { saved.value[service] }
    override suspend fun save(service: AiService, credential: Credential) =
        access { saved.update { it + (service to credential) } }
    override suspend fun replace(service: AiService, credential: Credential) =
        access { saved.update { if (service in it) it + (service to credential) else it } }
    override suspend fun delete(service: AiService) = access { saved.update { it - service } }
    override suspend fun loadDesktop() = access { desktop.value }
    override suspend fun saveDesktop(connection: DesktopConnection) = access { desktop.value = connection }
    override suspend fun deleteDesktop() = access { desktop.value = null }
    override suspend fun deleteAll() = access {
        saved.value = emptyMap()
        desktop.value = null
    }
}

class MemoryDataStore<T>(initial: T) : DataStore<T> {
    /** Behaves like a phone without room for another file. */
    var isFull = false
    private val state = MutableStateFlow(initial)
    private val lock = Mutex()
    val value: T get() = state.value
    override val data: Flow<T> = state
    override suspend fun updateData(transform: suspend (t: T) -> T): T =
        lock.withLock {
            if (isFull) throw UsageException(UsageError.Kind.STORAGE_FULL)
            transform(state.value).also { state.value = it }
        }
}

/** A service that answers whatever [answer] says. */
class FakeFetcher(
    override val service: AiService,
    private val clock: Clock,
    var answer: suspend (CredentialSession) -> ProviderUsage = { service.usage(clock.instant(), listOf(window(0.5))) }
) : UsageFetcher {
    var fetches = 0
        private set

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        fetches++
        return answer(session)
    }

    fun fails(kind: UsageError.Kind, retryAt: Instant? = null) {
        answer = { throw UsageException(UsageError(kind, retryAt = retryAt)) }
    }

    fun answers(vararg windows: UsageWindow) {
        answer = { service.usage(clock.instant(), windows.toList()) }
    }
}

fun window(used: Double?, id: String = "session", resetsAt: Instant? = null, label: String = "Session") =
    UsageWindow(id, label, used, resetsAt)

/** Runs one fetch outside the reader, keeping what it stores. */
class Fetch(credential: Credential) {
    val stored = mutableListOf<Credential>()
    private val session = CredentialSession(credential) { stored += it }

    fun run(fetcher: UsageFetcher): ProviderUsage = runBlocking { fetcher.fetch(session) }

    fun error(fetcher: UsageFetcher): UsageError {
        try {
            run(fetcher)
        } catch (e: UsageException) {
            return e.error
        }
        fail("Expected an error")
        error("unreachable")
    }
}

fun ProviderUsage.used(windowId: String): Double? =
    (windows.firstOrNull { it.id == windowId } ?: error("No window $windowId in ${windows.map { it.id }}")).usedFraction

fun assertUsed(expected: Double, usage: ProviderUsage, windowId: String) =
    assertEquals(windowId, expected, usage.used(windowId)!!, 1e-6)
