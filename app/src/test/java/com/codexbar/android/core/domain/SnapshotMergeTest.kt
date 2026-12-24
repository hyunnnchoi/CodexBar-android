package com.codexbar.android.core.domain

import com.codexbar.android.core.data.Reading
import com.codexbar.android.core.data.phone.usage
import com.codexbar.android.core.domain.model.AccountUsage
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnapshotMergeTest {

    private val now = TestClock.NOON
    private val both = setOf(AiService.CLAUDE, AiService.CODEX)
    private val error = UsageError(Kind.NETWORK)

    private fun fresh(service: AiService, used: Double, at: java.time.Instant = now) =
        Reading.Fresh(service, service.usage(at, listOf(window(used))))

    private fun UsageSnapshot.used(service: AiService) = provider(service.id)?.windows?.firstOrNull()?.usedFraction

    @Test
    fun `a failure keeps the last reading and its time, and success clears the error`() {
        val first = UsageSnapshot().withPhoneReading(fresh(AiService.CLAUDE, 0.4), both, now)
        val failed = first.withPhoneReading(Reading.Failed(AiService.CLAUDE, error, now.plusSeconds(60)), both, now)

        assertEquals(0.4, failed.used(AiService.CLAUDE))
        assertEquals(now, failed.provider("claude")!!.fetchedAt)
        assertEquals(error, failed.provider("claude")!!.error)

        val recovered = failed.withPhoneReading(fresh(AiService.CLAUDE, 0.5, now.plusSeconds(120)), both, now)
        assertNull(recovered.provider("claude")!!.error)
    }

    @Test
    fun `an answer that arrives late does not replace a newer one`() {
        val checked = UsageSnapshot().withPhoneReading(fresh(AiService.CLAUDE, 0.4, now.plusSeconds(10)), both, now.plusSeconds(10))
        assertEquals(0.4, checked.withPhoneReading(fresh(AiService.CLAUDE, 0.1), both, now.plusSeconds(11)).used(AiService.CLAUDE))
        assertEquals(checked, checked.withPhoneReading(Reading.Failed(AiService.CLAUDE, error, now), both, now.plusSeconds(11)))
    }

    @Test
    fun `keeps a fixed order and drops services that were removed`() {
        val snapshot = UsageSnapshot()
            .withPhoneReading(fresh(AiService.CODEX, 0.1), both, now)
            .withPhoneReading(fresh(AiService.CLAUDE, 0.2), both, now)
        assertEquals(listOf("claude", "codex"), snapshot.providers.map { it.id })
        assertEquals(listOf("codex"), snapshot.finishedOnPhone(setOf(AiService.CODEX), now).providers.map { it.id })
    }

    @Test
    fun `readings of the two sources never mix`() {
        val phone = UsageSnapshot().withPhoneReading(fresh(AiService.CLAUDE, 0.4), both, now).copy(alerted = mapOf("a" to 1))
        val failed = phone.withSourceError(UsageSource.DESKTOP, error, now)
        assertEquals(UsageSnapshot(UsageSource.DESKTOP, attemptedAt = now, sourceError = error), failed)
    }

    @Test
    fun `an unreachable computer leaves its last readings in place`() {
        val good = UsageSnapshot().withDesktopReadings(listOf(ProviderUsage("grok", "Grok", windows = listOf(window(0.3)))), now)
        val failed = good.withSourceError(UsageSource.DESKTOP, error, now.plusSeconds(60))
        assertEquals(good.providers, failed.providers)
        assertEquals(error, failed.sourceError)
        assertNull(failed.withDesktopReadings(good.providers, now).sourceError)
    }

    @Test
    fun `a service the computer could not read keeps its last reading`() {
        val good = ProviderUsage("grok", "Grok", windows = listOf(window(0.3)), fetchedAt = now)
        val broken = ProviderUsage("grok", "Grok", error = error)
        val snapshot = UsageSnapshot().withDesktopReadings(listOf(good), now).withDesktopReadings(listOf(broken), now)
        assertEquals(good.copy(error = error), snapshot.providers.single())
    }

    @Test
    fun `an error next to costs does not erase the limits, nor the other way round`() {
        val today = UsageAmount(AmountKind.ESTIMATE_TODAY, 3.5, unit = "USD")
        val month = UsageAmount(AmountKind.ESTIMATE_30_DAYS, 200.0, unit = "USD")
        val good = ProviderUsage(
            "claude", "Claude", plan = "Max", windows = listOf(window(0.9)), amounts = listOf(today, month),
            accounts = listOf(AccountUsage("1", "a"), AccountUsage("2", "b")), fetchedAt = now
        )
        val stored = UsageSnapshot().withDesktopReadings(listOf(good), now)
        val later = now.plusSeconds(600)
        fun next(usage: ProviderUsage) = stored.withDesktopReadings(listOf(usage), later).providers.single()

        val newer = today.copy(value = 4.0)
        val withoutLimits = ProviderUsage("claude", "Claude", amounts = listOf(newer), fetchedAt = later, error = error)
        assertEquals(good.copy(amounts = listOf(newer, month), error = error), next(withoutLimits))

        val withoutCosts = good.copy(windows = listOf(window(0.95)), amounts = emptyList(), fetchedAt = later, error = error)
        // Costs of "today" next to a newer time could be yesterday's.
        assertEquals(withoutCosts.copy(amounts = listOf(month)), next(withoutCosts))

        val withoutAnything = ProviderUsage("claude", "Claude", fetchedAt = later, error = error)
        assertEquals(good.copy(error = error), next(withoutAnything))

        // Without an error, what is missing is really gone.
        val changed = good.copy(amounts = emptyList(), accounts = emptyList())
        assertEquals(changed, next(changed))
    }

    @Test
    fun `a clock that ran ahead does not block later readings`() {
        val ahead = UsageSnapshot()
            .withPhoneReading(fresh(AiService.CLAUDE, 0.4, now.plusSeconds(86_400)), both, now.plusSeconds(86_400))
        assertEquals(0.5, ahead.withPhoneReading(fresh(AiService.CLAUDE, 0.5), both, now).used(AiService.CLAUDE))
    }
}
