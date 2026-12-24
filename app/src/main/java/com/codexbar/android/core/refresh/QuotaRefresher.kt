package com.codexbar.android.core.refresh

import androidx.datastore.core.DataStore
import com.codexbar.android.core.data.DesktopReader
import com.codexbar.android.core.data.PhoneReader
import com.codexbar.android.core.data.Reading
import com.codexbar.android.core.data.SettingsStore
import com.codexbar.android.core.data.toUsageError
import com.codexbar.android.core.domain.QuotaAlert
import com.codexbar.android.core.domain.evaluateAlerts
import com.codexbar.android.core.domain.finishedOnPhone
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.domain.withDesktopReadings
import com.codexbar.android.core.domain.withPhoneReading
import com.codexbar.android.core.domain.withSourceError
import com.codexbar.android.core.security.CredentialStore
import com.codexbar.android.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

typealias SnapshotStore = DataStore<UsageSnapshot>

/** Why a refresh is wanted, from least to most urgent. */
enum class RefreshTrigger {
    /** The periodic job, or the one scheduled for a reset. */
    BACKGROUND,

    /** A screen that shows usage is visible. */
    FOREGROUND,

    /** The user asked for it. */
    MANUAL,

    /** The source or a login changed, so the stored readings may be about something else. */
    CHANGED
}

/** Shows a new snapshot outside the app: widget, tile, notifications. */
interface SnapshotPublisher {
    suspend fun publish(snapshot: UsageSnapshot, alerts: List<QuotaAlert>)
}

/**
 * The one way usage gets updated. Screens, widget, tile and the background job all call [refresh] and
 * all read the stored snapshot, so they can neither disagree nor query a service twice at once.
 */
@Singleton
class QuotaRefresher @Inject constructor(
    private val phone: PhoneReader,
    private val desktop: DesktopReader,
    private val credentials: CredentialStore,
    private val settings: SettingsStore,
    private val snapshots: SnapshotStore,
    private val publisher: SnapshotPublisher,
    private val clock: Clock,
    /** Outlives screens and workers: a token renewal must be stored even when its caller is gone. */
    @ApplicationScope scope: CoroutineScope
) {
    private val running = SupervisorJob(scope.coroutineContext[Job])
    private val scope = scope + running

    private class Run(val trigger: RefreshTrigger, val result: Deferred<UsageSnapshot>)

    private val runLock = Any()
    private var latestRun: Run? = null
    private val publishLock = Mutex()

    private val _activity = MutableStateFlow<RefreshTrigger?>(null)

    /** The refresh in progress, if any. */
    val activity: StateFlow<RefreshTrigger?> = _activity.asStateFlow()

    /** Refreshes unless the stored snapshot is recent enough for [trigger]. Joins a running refresh. */
    suspend fun refresh(trigger: RefreshTrigger): UsageSnapshot {
        val run = synchronized(runLock) {
            val current = latestRun?.takeIf { it.result.isActive }
            if (current != null && trigger != RefreshTrigger.CHANGED && current.trigger >= trigger) {
                current
            } else {
                Run(trigger, scope.async {
                    current?.result?.join()
                    execute(trigger)
                }).also { latestRun = it }
            }
        }
        return try {
            run.result.await()
        } catch (e: CancellationException) {
            // Either the caller was cancelled, or the refresh was called off because its logins were deleted.
            currentCoroutineContext().ensureActive()
            snapshots.data.first()
        } catch (_: IOException) {
            // The phone's storage is full. What was stored before is still right to show.
            snapshots.data.first()
        }
    }

    /**
     * Tries a login and stores it unless the service refuses it.
     * @return what went wrong, or null. Transient problems do not keep the login from being stored.
     */
    suspend fun checkAndSave(service: AiService, credential: Credential): UsageError? = scope.async {
        val previous = credentials.load(service)
        val checked = phone.checkAndSave(service, credential)
        if (checked.isStored && settings.data.first().source == UsageSource.PHONE) {
            try {
                val before = snapshots.updateData {
                    if (previous?.isSameLogin(credential) == false) it.without(service.id) else it
                }
                val configured = credentials.configured()
                snapshots.updateData { it.withPhoneReading(checked.reading, configured, clock.instant()) }
                publish(before)
            } catch (_: IOException) {
                // The login is stored, and that is what was asked for. The next refresh brings the rest.
            }
        }
        (checked.reading as? Reading.Failed)?.error
    }.await()

    suspend fun remove(service: AiService) = scope.async {
        phone.remove(service)
        if (snapshots.data.first().source == UsageSource.PHONE) {
            publish(snapshots.updateData { it.without(service.id) })
        }
    }.await()

    /** Drops the readings of a computer that another one replaces. */
    suspend fun forgetComputer() = scope.async {
        if (snapshots.data.first().source == UsageSource.DESKTOP) {
            publish(snapshots.updateData { UsageSnapshot(UsageSource.DESKTOP) })
        }
    }.await()

    /** Brings widget, tile and notification up to date without asking anybody. */
    suspend fun republish() = publishLock.withLock { publisher.publish(snapshots.data.first(), emptyList()) }

    /** Deletes all logins and readings. Checks and refreshes in progress would bring some back, so they stop first. */
    suspend fun deleteAll() = withContext(NonCancellable) {
        running.children.toList().onEach { it.cancel() }.joinAll()
        credentials.deleteAll()
        settings.updateData { it.copy(source = UsageSource.PHONE) }
        publish(snapshots.updateData { UsageSnapshot() })
    }

    private suspend fun execute(trigger: RefreshTrigger): UsageSnapshot {
        val source = settings.data.first().source
        val before = snapshots.data.first()
        if (isRecentEnough(before, source, trigger, clock.instant())) return before
        _activity.value = trigger
        try {
            when (source) {
                UsageSource.PHONE -> refreshOnPhone(before, trigger)
                UsageSource.DESKTOP -> refreshFromDesktop(trigger)
            }
            return publish(before)
        } finally {
            _activity.value = null
        }
    }

    private suspend fun refreshOnPhone(before: UsageSnapshot, trigger: RefreshTrigger) {
        val now = clock.instant()
        val paused = if (trigger == RefreshTrigger.CHANGED) emptySet() else AiService.entries.filter { service ->
            before.source == UsageSource.PHONE &&
                before.provider(service.id)?.error?.retryAt?.isAfter(now) == true
        }.toSet()
        try {
            phone.readAll(skip = paused) { reading ->
                val configured = credentials.configured()
                snapshots.updateData { it.withPhoneReading(reading, configured, clock.instant()) }
            }
            val configured = credentials.configured()
            snapshots.updateData { it.finishedOnPhone(configured, clock.instant()) }
        } catch (e: UsageException) {
            // The logins could not be read. That is no reason to forget what they showed.
            snapshots.updateData { it.withSourceError(UsageSource.PHONE, e.error, clock.instant()) }
        }
    }

    private suspend fun refreshFromDesktop(trigger: RefreshTrigger) {
        val result = try {
            Result.success(desktop.readAll(forceRefresh = trigger == RefreshTrigger.MANUAL) ?: return)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        snapshots.updateData { stored ->
            result.fold(
                onSuccess = { stored.withDesktopReadings(it, clock.instant()) },
                onFailure = {
                    stored.withSourceError(UsageSource.DESKTOP, (it as Exception).toUsageError(), clock.instant())
                }
            )
        }
    }

    private suspend fun publish(before: UsageSnapshot): UsageSnapshot = publishLock.withLock {
        var alerts = emptyList<QuotaAlert>()
        val current = snapshots.updateData { stored ->
            val result = evaluateAlerts(before, stored, clock.instant())
            alerts = result.alerts
            stored.copy(alerted = result.alerted)
        }
        publisher.publish(current, alerts)
        current
    }

    companion object {
        private val FOREGROUND_AGE_PHONE: Duration = Duration.ofMinutes(5)
        private val MINUTE: Duration = Duration.ofMinutes(1)
        private val DOUBLE_TAP: Duration = Duration.ofSeconds(5)

        internal fun isRecentEnough(
            snapshot: UsageSnapshot,
            source: UsageSource,
            trigger: RefreshTrigger,
            now: Instant
        ): Boolean {
            val attemptedAt = snapshot.attemptedAt ?: return false
            if (snapshot.source != source || attemptedAt.isAfter(now)) return false
            val failed = snapshot.sourceError != null || snapshot.providers.any { it.error != null }
            val resetSince = snapshot.providers.any { provider ->
                provider.windows.any { it.hasRolledOver(now) && it.resetsAt!!.isAfter(attemptedAt) }
            }
            val maxAge = when (trigger) {
                RefreshTrigger.CHANGED -> return false
                RefreshTrigger.MANUAL -> if (failed) return false else DOUBLE_TAP
                RefreshTrigger.BACKGROUND -> MINUTE
                RefreshTrigger.FOREGROUND ->
                    if (source == UsageSource.DESKTOP || failed || resetSince) MINUTE else FOREGROUND_AGE_PHONE
            }
            return Duration.between(attemptedAt, now) < maxAge
        }
    }
}
