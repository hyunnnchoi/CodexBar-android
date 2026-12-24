package com.codexbar.android.core.workmanager

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.refresh.QuotaRefresher
import com.codexbar.android.core.refresh.RefreshTrigger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

@HiltWorker
class QuotaRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val refresher: QuotaRefresher
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val trigger = inputData.getString(KEY_TRIGGER)?.let(RefreshTrigger::valueOf) ?: RefreshTrigger.BACKGROUND
        val snapshot = try {
            refresher.refresh(trigger)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An exception would end periodic work for good, so it counts as "nothing new this time".
            Log.w(TAG, "Refresh failed", e)
            return Result.success()
        }
        // While a retry is pending, WorkManager would ignore the next tap on "refresh".
        val mayRetry = trigger != RefreshTrigger.MANUAL && runAttemptCount < MAX_RETRIES
        return if (mayRetry && isWorthRetrying(snapshot)) Result.retry() else Result.success()
    }

    companion object {
        const val KEY_TRIGGER = "trigger"
        private const val MAX_RETRIES = 2
        private const val TAG = "QuotaRefreshWorker"
        private val CONNECTION_PROBLEMS = setOf(Kind.NETWORK, Kind.SERVER, Kind.DESKTOP_UNREACHABLE, Kind.STORAGE)

        /** Only when nothing got through. A refused login or a rate limit does not improve in a minute. */
        internal fun isWorthRetrying(snapshot: UsageSnapshot): Boolean {
            snapshot.sourceError?.let { return it.kind in CONNECTION_PROBLEMS }
            return snapshot.providers.isNotEmpty() &&
                snapshot.providers.all { it.error?.kind in CONNECTION_PROBLEMS }
        }
    }
}
