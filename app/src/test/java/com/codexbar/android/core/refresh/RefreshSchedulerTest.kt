package com.codexbar.android.core.refresh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import com.codexbar.android.core.data.phone.usage
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.window
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RefreshSchedulerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = TestClock()
    private lateinit var scheduler: RefreshScheduler

    @Before
    fun start() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        scheduler = RefreshScheduler(context, clock)
    }

    /** The replacement is static and would stay for the tests that run the real one. */
    @After
    fun stop() = WorkManagerImpl.setDelegate(null)

    private fun plan(vararg resets: Pair<Double, Long>) = runBlocking {
        val windows = resets.mapIndexed { index, (used, minutes) ->
            window(used, "w$index", clock.now.plusSeconds(minutes * 60))
        }
        scheduler.scheduleNextReset(UsageSnapshot(providers = listOf(AiService.CLAUDE.usage(clock.now, windows))))
    }

    private fun waiting() = WorkManager.getInstance(context).getWorkInfosByTag(RefreshScheduler.RESET_TAG).get()
        .filter { it.state == WorkInfo.State.ENQUEUED }

    @Test
    fun `only one refresh waits for a reset, however the times move`() {
        plan(0.5 to 60, 0.5 to 300)
        val first = waiting().single().id
        plan(0.5 to 60, 0.6 to 300)
        assertEquals("planned already", first, waiting().single().id)
        plan(0.5 to 75)
        assertEquals(1, waiting().size)
        plan(0.5 to -1)
        assertEquals(0, waiting().size)
    }

    @Test
    fun `an unused limit needs no refresh when it resets`() {
        plan(0.0 to 60)
        assertEquals(0, waiting().size)
    }

    @Test
    fun `turning background refreshes off cancels them all`() {
        scheduler.setInterval(30)
        plan(0.5 to 60)
        scheduler.setInterval(0)
        val periodic = WorkManager.getInstance(context).getWorkInfosForUniqueWork(RefreshScheduler.PERIODIC).get()
        assertEquals(listOf(WorkInfo.State.CANCELLED), periodic.map { it.state })
        assertEquals(0, waiting().size)
    }

    @Test
    fun `a refresh that is due and waits for a connection stays`() {
        plan(0.9 to 60, 0.5 to 5_760)
        val due = waiting().single().id
        clock.advance(Duration.ofMinutes(65))
        // Offline, the same windows are published again.
        plan(0.9 to -5, 0.5 to 5_695)
        assertEquals(2, waiting().size)
        assertTrue(waiting().any { it.id == due })
    }
}
