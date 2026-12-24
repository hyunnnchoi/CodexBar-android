package com.codexbar.android.core.refresh

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.workmanager.QuotaRefreshWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RefreshScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) {
    private val workManager get() = WorkManager.getInstance(context)

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** @param minutes 0 stops background refreshes. */
    fun setInterval(minutes: Int) {
        // Work under these names failed in every earlier release, and WorkManager never revives failed
        // periodic work, not even when it is enqueued again. Hence the new name as well.
        LEGACY_NAMES.forEach(workManager::cancelUniqueWork)
        if (minutes <= 0) {
            workManager.cancelUniqueWork(PERIODIC)
            workManager.cancelAllWorkByTag(RESET_TAG)
            return
        }
        val request = PeriodicWorkRequestBuilder<QuotaRefreshWorker>(
            minutes.toLong().coerceAtLeast(MIN_INTERVAL_MINUTES), TimeUnit.MINUTES
        )
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** For taps outside the app. Several quick taps start one refresh. */
    fun refreshNow() {
        val request = OneTimeWorkRequestBuilder<QuotaRefreshWorker>()
            .setInputData(workDataOf(QuotaRefreshWorker.KEY_TRIGGER to RefreshTrigger.MANUAL.name))
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .apply {
                // Before Android 12 expedited work needs a foreground notification; not worth it here.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                }
            }
            .build()
        workManager.enqueueUniqueWork(MANUAL, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Refreshes shortly after the next limit resets instead of showing the old period until the next
     * round. At most one such job waits: some reset times move on with every reading, and without a limit
     * each reading would start a chain of refreshes of its own.
     */
    suspend fun scheduleNextReset(snapshot: UsageSnapshot) {
        val now = clock.instant()
        val at = snapshot.providers.flatMap { it.windows }
            // The reset of an unused limit is no news.
            .filter { it.usedFraction != 0.0 }
            .mapNotNull { it.resetsAt }
            .filter { it.isAfter(now) }
            .minOrNull()?.plus(RESET_MARGIN)
        val name = at?.let { "$RESET_TAG-${it.epochSecond / 60}" }
        workManager.getWorkInfosByTagFlow(RESET_TAG).first()
            // One that is due already only waits for a connection, and a running one is probably the job
            // this call comes from.
            .filter { it.state == WorkInfo.State.ENQUEUED && name !in it.tags && it.isPlannedAfter(now) }
            .forEach { workManager.cancelWorkById(it.id) }
        if (at == null || name == null) return
        val request = OneTimeWorkRequestBuilder<QuotaRefreshWorker>()
            .setInitialDelay(Duration.between(now, at).toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(online)
            .addTag(RESET_TAG)
            .addTag(name)
            .build()
        // Named after the minute, so that planning the same reset again changes nothing.
        workManager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
    }

    private fun WorkInfo.isPlannedAfter(now: Instant): Boolean =
        tags.firstNotNullOfOrNull { it.substringAfter("$RESET_TAG-", "").toLongOrNull() }
            ?.let { minute -> minute > now.epochSecond / 60 } == true

    companion object {
        const val PERIODIC = "usage_refresh"
        const val MANUAL = "usage_refresh_now"
        const val RESET_TAG = "usage_refresh_reset"
        val LEGACY_NAMES = listOf("quota_periodic_refresh", "token_periodic_refresh")
        private const val MIN_INTERVAL_MINUTES = 15L
        private val RESET_MARGIN: Duration = Duration.ofMinutes(1)
    }
}
