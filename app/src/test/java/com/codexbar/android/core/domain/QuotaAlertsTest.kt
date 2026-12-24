package com.codexbar.android.core.domain

import com.codexbar.android.core.domain.QuotaAlert.Type
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.window
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant

class QuotaAlertsTest {

    private var now = TestClock.NOON
    private val reset = TestClock.NOON.plus(Duration.ofHours(1))
    private var stored = UsageSnapshot()

    private fun snapshot(used: Double?, resetsAt: Instant? = reset, source: UsageSource = UsageSource.PHONE) =
        UsageSnapshot(source, listOf(ProviderUsage("claude", "Claude", windows = listOf(window(used, resetsAt = resetsAt)))))

    /** Stores a snapshot the way the refresher does and returns the alerts it caused. */
    private fun next(snapshot: UsageSnapshot): List<Type> {
        val current = snapshot.copy(alerted = if (snapshot.source == stored.source) stored.alerted else emptyMap())
        val result = evaluateAlerts(stored, current, now)
        stored = current.copy(alerted = result.alerted)
        return result.alerts.map { it.type }
    }

    @Test
    fun `announces each level once`() {
        val alerts = listOf(0.5, 0.79, 0.80, 0.90, 0.78, 0.81, 0.996, 1.0).map { next(snapshot(it)) }
        assertEquals(
            listOf(emptyList(), emptyList(), listOf(Type.LOW), emptyList(), emptyList(), emptyList(), listOf(Type.USED_UP), emptyList()),
            alerts
        )
    }

    @Test
    fun `says when a used up limit is available again, and is ready for the next period`() {
        next(snapshot(0.5))
        next(snapshot(1.0))
        assertEquals(listOf(Type.AVAILABLE_AGAIN), next(snapshot(0.0, reset.plus(Duration.ofHours(5)))))
        assertEquals(listOf(Type.LOW), next(snapshot(0.85, reset.plus(Duration.ofHours(5)))))
    }

    @Test
    fun `a sliding window is not a reset`() {
        next(snapshot(0.5))
        next(snapshot(0.85))
        assertEquals(emptyList<Type>(), next(snapshot(0.70)))
    }

    @Test
    fun `the first reading and a change of source are no news`() {
        assertEquals(emptyList<Type>(), next(snapshot(0.95)))
        assertEquals(emptyList<Type>(), next(snapshot(0.96)))
        assertEquals(emptyList<Type>(), next(snapshot(1.0, source = UsageSource.DESKTOP)))
    }

    @Test
    fun `gaps do not repeat alerts`() {
        next(snapshot(0.5))
        next(snapshot(0.85))
        next(UsageSnapshot())
        assertEquals(emptyList<Type>(), next(snapshot(0.86)))
        next(snapshot(null))
        assertEquals(emptyList<Type>(), next(snapshot(0.87)))
        // Read before the reset, looked at after it.
        now = reset.plusSeconds(60)
        assertEquals(emptyList<Type>(), next(snapshot(0.99)))
    }

    @Test
    fun `a new period that is already high is announced although the old one ended high`() {
        next(snapshot(0.5))
        assertEquals(listOf(Type.LOW), next(snapshot(0.85)))
        now = reset.plusSeconds(60)
        val nextReset = reset.plus(Duration.ofHours(5))
        assertEquals(listOf(Type.LOW), next(snapshot(0.85, nextReset)))
        assertEquals(emptyList<Type>(), next(snapshot(0.86, nextReset)))
    }

    @Test
    fun `a limit that first shows up used up is news, unless the service is new`() {
        val weekly = window(0.4, id = "weekly", resetsAt = reset)
        next(UsageSnapshot(providers = listOf(ProviderUsage("claude", "Claude", windows = listOf(weekly)))))
        assertEquals(listOf(Type.USED_UP), next(snapshot(1.0)))
    }

    @Test
    fun `a limit that is no longer reported after its reset is available again`() {
        val withoutLimit = UsageSnapshot(providers = listOf(ProviderUsage("claude", "Claude")))
        next(snapshot(0.5))
        next(snapshot(1.0))
        now = reset.plusSeconds(60)
        // A failed reading proves nothing.
        val failed = withoutLimit.copy(providers = withoutLimit.providers.map { it.copy(error = UsageError(Kind.SERVER)) })
        assertEquals(emptyList<Type>(), evaluateAlerts(stored, failed.copy(alerted = stored.alerted), now).alerts.map { it.type })
        assertEquals(listOf(Type.AVAILABLE_AGAIN), next(withoutLimit))
        assertEquals(emptyList<Type>(), next(withoutLimit))
    }

    @Test
    fun `a limit that vanishes before its reset keeps its level`() {
        next(snapshot(0.5))
        next(snapshot(0.85))
        assertEquals(emptyList<Type>(), next(UsageSnapshot(providers = listOf(ProviderUsage("claude", "Claude")))))
        assertEquals(emptyList<Type>(), next(snapshot(0.86)))
    }

    @Test
    fun `an old reading after the reset does not swallow the good news`() {
        next(snapshot(0.5))
        next(snapshot(1.0))
        now = reset.plusSeconds(60)
        // The computer still answers with the period that has ended, its time a second off.
        assertEquals(emptyList<Type>(), next(snapshot(1.0, reset.plusSeconds(1))))
        assertEquals(listOf(Type.AVAILABLE_AGAIN), next(snapshot(0.02, reset.plus(Duration.ofHours(5)))))
    }
}
