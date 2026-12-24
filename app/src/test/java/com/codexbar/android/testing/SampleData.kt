package com.codexbar.android.testing

import com.codexbar.android.core.domain.model.AccountUsage
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.domain.model.UsageWindow
import java.time.Duration
import java.time.Instant

/** A snapshot with one example of everything the screens can show. */
object SampleData {
    val now: Instant = TestClock.NOON

    private fun window(label: String, used: Double?, resetsIn: Duration?, length: Long? = null) =
        UsageWindow(label.lowercase(), label, used, resetsIn?.let(now::plus), length)

    private fun provider(service: AiService) = ProviderUsage(
        service.id, service.displayName, service.accentColor, fetchedAt = now.minusSeconds(150)
    )

    private val session = window("Session", 0.28, Duration.ofMinutes(134), UsageWindow.FIVE_HOURS)
    private val weekly = window("Weekly", 0.61, Duration.ofHours(79), UsageWindow.WEEK)

    val claude = provider(AiService.CLAUDE).copy(
        plan = "Max 20x",
        windows = listOf(session, weekly, window("Fable only", 0.93, Duration.ofHours(79), UsageWindow.WEEK)),
        amounts = listOf(UsageAmount(AmountKind.EXTRA_USAGE, 7.63, 20.0, "USD"))
    )

    val phone = UsageSnapshot(
        providers = listOf(
            claude,
            provider(AiService.CODEX).copy(
                plan = "Pro",
                windows = listOf(
                    window("Session", 0.12, Duration.ofMinutes(41), UsageWindow.FIVE_HOURS),
                    window("Weekly", 0.75, Duration.ofDays(2), UsageWindow.WEEK)
                ),
                fetchedAt = now.minus(Duration.ofHours(3)),
                error = UsageError(Kind.SHARED_LOGIN_EXPIRED)
            ),
            provider(AiService.COPILOT).copy(error = UsageError(Kind.SIGN_IN), fetchedAt = null),
            provider(AiService.ZAI).copy(windows = listOf(window("Session", 1.0, Duration.ofMinutes(-5)))),
            provider(AiService.OPENROUTER).copy(
                amounts = listOf(
                    UsageAmount(AmountKind.BALANCE, 60.0, unit = "USD"),
                    UsageAmount(AmountKind.KEY_TODAY, 3.4, unit = "USD")
                )
            )
        ),
        attemptedAt = now.minusSeconds(150)
    )

    val desktop = UsageSnapshot(
        source = UsageSource.DESKTOP,
        providers = listOf(
            claude.copy(
                accounts = listOf(
                    AccountUsage("1", "me@example.com", active = true, plan = "Max", windows = listOf(session)),
                    AccountUsage("2", "work@example.com", error = "Token expired")
                )
            ),
            ProviderUsage(
                "grok", "Grok", 0xFFFFFFFF, windows = listOf(window("Weekly", 0.42, null)), fetchedAt = now.minusSeconds(40)
            ),
            ProviderUsage("something-new", "Something new", 0xFF000000, fetchedAt = now.minusSeconds(40))
        ),
        attemptedAt = now.minusSeconds(40),
        sourceError = UsageError(Kind.DESKTOP_UNREACHABLE)
    )
}
