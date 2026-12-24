package com.codexbar.android.core.workmanager

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.startup.InitializationProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.codexbar.android.core.refresh.RefreshScheduler
import com.codexbar.android.core.refresh.RefreshTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Runs the worker the way the installed app does: the real Application, the real manifest, and
 * whatever WorkManager configuration those two produce. In earlier releases every worker failed here.
 */
@RunWith(RobolectricTestRunner::class)
class WorkerFactoryTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the real application runs the refresh worker`() {
        val workManager = WorkManager.getInstance(context)
        // Without a keystore the refresh fails here, and only one asked for by the user is not repeated.
        val request = OneTimeWorkRequestBuilder<QuotaRefreshWorker>()
            .setInputData(workDataOf(QuotaRefreshWorker.KEY_TRIGGER to RefreshTrigger.MANUAL.name))
            .build()

        workManager.enqueue(request).result.get()

        assertEquals(WorkInfo.State.SUCCEEDED, await { workManager.getWorkInfoById(request.id).get()?.state })
    }

    @Test
    fun `the application schedules the background refresh when it starts`() {
        val workManager = WorkManager.getInstance(context)
        val state = await {
            workManager.getWorkInfosForUniqueWork(RefreshScheduler.PERIODIC).get().firstOrNull()?.state
        }
        assertEquals(WorkInfo.State.ENQUEUED, state)
    }

    @Test
    fun `WorkManager's own initializer is gone from the manifest`() {
        val provider = context.packageManager.getProviderInfo(
            android.content.ComponentName(context, InitializationProvider::class.java), PackageManager.GET_META_DATA
        )
        assertFalse(provider.metaData.containsKey("androidx.work.WorkManagerInitializer"))
    }

    private fun await(state: () -> WorkInfo.State?): WorkInfo.State? {
        val wanted = setOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.ENQUEUED)
        repeat(200) { round ->
            // WorkManager starts and finishes workers on the main thread, which is this one.
            shadowOf(Looper.getMainLooper()).idle()
            // New work is "enqueued" at first, so give it a moment to move on.
            state()?.let { if (it in wanted && (it.isFinished || round > 20)) return it }
            Thread.sleep(20)
        }
        return state()
    }
}
