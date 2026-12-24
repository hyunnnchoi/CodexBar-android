package com.codexbar.android.ui.format

import android.content.res.Resources
import android.text.format.DateFormat
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageWindow
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Currency
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Turns readings into text. Shared by the app, widget, tile and notifications, so that the same
 * reading never shows as 19 % in one place and 20 % in another.
 */

private fun Resources.locale(): Locale = configuration.locales[0]

/** Share left as a whole number. "Nearly nothing" and "nearly everything" are not rounded away. */
fun percentLeft(usedFraction: Double): String {
    val left = (1 - usedFraction.coerceIn(0.0, 1.0)) * 100
    return when {
        left > 0 && left < 1 -> "<1%"
        left > 99 && left < 100 -> "99%"
        else -> "${left.roundToInt()}%"
    }
}

fun Resources.percentLeftText(window: UsageWindow, now: Instant): String {
    val used = window.usedFraction
    return when {
        window.hasRolledOver(now) -> getString(R.string.window_was_reset)
        used == null -> getString(R.string.value_unknown)
        else -> getString(R.string.percent_left, percentLeft(used))
    }
}

/** Services name their common windows in English; those names are translated, all others kept. */
fun Resources.windowLabel(label: String): String = when (label) {
    "Session" -> getString(R.string.window_session)
    "Daily" -> getString(R.string.window_daily)
    "Weekly" -> getString(R.string.window_weekly)
    "Monthly" -> getString(R.string.window_monthly)
    "Credits" -> getString(R.string.window_credits)
    "Key limit" -> getString(R.string.window_key_limit)
    "Premium requests" -> getString(R.string.window_premium_requests)
    "Daily Routines" -> getString(R.string.window_routines)
    else -> label
}

fun Resources.durationText(duration: Duration): String {
    // Rounded up: "0m" would suggest it is already over.
    val minutes = ((duration.seconds.coerceAtLeast(1) + 59) / 60)
    val days = minutes / (24 * 60)
    val hours = minutes / 60 % 24
    return when {
        days > 0 && hours > 0 -> getString(R.string.duration_days_hours, days, hours)
        days > 0 -> getString(R.string.duration_days, days)
        hours > 0 && minutes % 60 > 0 -> getString(R.string.duration_hours_minutes, hours, minutes % 60)
        hours > 0 -> getString(R.string.duration_hours, hours)
        else -> getString(R.string.duration_minutes, minutes)
    }
}

/** "Resets in 2h 14m", or null when no future reset is known. */
fun Resources.resetText(window: UsageWindow, now: Instant): String? {
    val resetsAt = window.resetsAt?.takeIf { it.isAfter(now) } ?: return null
    return getString(R.string.resets_in, durationText(Duration.between(now, resetsAt)))
}

fun Resources.ageText(time: Instant, now: Instant): String {
    val age = Duration.between(time, now)
    return when {
        age.toMinutes() < 1 -> getString(R.string.updated_just_now)
        age.toHours() < 1 -> getString(R.string.updated_minutes_ago, age.toMinutes())
        age.toDays() < 1 -> getString(R.string.updated_hours_ago, age.toHours())
        else -> getString(R.string.updated_days_ago, age.toDays())
    }
}

/** What matters most about a service in a few characters, or null when nothing is known. */
fun Resources.headline(provider: ProviderUsage, now: Instant): String? {
    val window = provider.tightestWindow(now) ?: provider.windows.firstOrNull()
    return window?.let { percentLeftText(it, now) } ?: provider.amounts.firstOrNull()?.let(::amountText)
}

/*
 * Widget, tile and notifications are drawn once and then stay as they are, so they name the time itself.
 * "In 14 min" would be wrong a minute later.
 */

/** "Updated 14:05". */
fun Resources.updatedAtText(time: Instant, now: Instant): String = getString(R.string.updated_at, momentText(time, now))

/** "Resets 16:30" or "Resets Mon 16:30", or null when no future reset is known. */
fun Resources.resetAtText(window: UsageWindow, now: Instant): String? {
    val resetsAt = window.resetsAt?.takeIf { it.isAfter(now) } ?: return null
    return getString(R.string.resets_at, momentText(resetsAt, now))
}

/** The time, with the weekday when it is not today, or the date when it is not this week. */
private fun Resources.momentText(time: Instant, now: Instant): String {
    val zone = ZoneId.systemDefault()
    val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), time.atZone(zone).toLocalDate())
    fun format(pattern: String) = DateTimeFormatter.ofPattern(pattern, locale()).withZone(zone).format(time)
    return when {
        days == 0L -> clockTime(time)
        abs(days) < 7 -> "${format("EEE")} ${clockTime(time)}"
        else -> format(DateFormat.getBestDateTimePattern(locale(), "MMMd"))
    }
}

fun Resources.clockTime(time: Instant): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(locale())
        .withZone(ZoneId.systemDefault())
        .format(time)

fun Resources.amountLabel(kind: AmountKind): String = getString(
    when (kind) {
        AmountKind.BALANCE -> R.string.amount_balance
        AmountKind.EXTRA_USAGE -> R.string.amount_extra_usage
        AmountKind.SPEND_MONTH -> R.string.amount_spend_month
        AmountKind.KEY_TODAY -> R.string.amount_key_today
        AmountKind.KEY_MONTH -> R.string.amount_key_month
        AmountKind.ESTIMATE_TODAY -> R.string.amount_estimate_today
        AmountKind.ESTIMATE_30_DAYS -> R.string.amount_estimate_30_days
    }
)

/** "$12.50", "1,500 points" or, with a limit, "$3.10 / $50.00". */
fun Resources.amountText(amount: UsageAmount): String {
    val value = quantity(amount.value, amount.unit)
    return amount.limit?.let { "$value / ${quantity(it, amount.unit)}" } ?: value
}

private fun Resources.quantity(value: Double, unit: String): String {
    val currency = if (unit.length == 3 && unit.all { it.isUpperCase() }) {
        runCatching { Currency.getInstance(unit) }.getOrNull()
    } else {
        null
    }
    if (currency != null) {
        return NumberFormat.getCurrencyInstance(locale()).apply {
            this.currency = currency
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(value)
    }
    val number = NumberFormat.getNumberInstance(locale()).apply {
        maximumFractionDigits = if (abs(value) >= 100) 0 else 2
    }.format(value)
    return when (unit) {
        "credits" -> getString(R.string.unit_credits, number)
        "points" -> getString(R.string.unit_points, number)
        else -> "$number $unit"
    }
}

/** What went wrong and, where the user can do something about it, what to do. */
fun Resources.errorText(error: UsageError, providerId: String? = null): String {
    val text = getString(
        when (error.kind) {
            Kind.NETWORK -> R.string.error_network
            Kind.SIGN_IN ->
                if (providerId == AiService.CLAUDE.id || providerId == AiService.CODEX.id || providerId == AiService.GEMINI.id) {
                    R.string.error_sign_in
                } else {
                    R.string.error_key_refused
                }
            Kind.SHARED_LOGIN_EXPIRED -> R.string.error_shared_login_expired
            Kind.MISSING_PERMISSION -> R.string.error_missing_permission
            Kind.RATE_LIMITED -> return error.retryAt
                ?.let { getString(R.string.error_rate_limited_until, clockTime(it)) }
                ?: getString(R.string.error_rate_limited)
            Kind.SERVER -> R.string.error_server
            Kind.UNEXPECTED_RESPONSE -> R.string.error_unexpected_response
            Kind.NO_PLAN -> R.string.error_no_plan
            Kind.GEMINI_ENDED -> R.string.error_gemini_ended
            Kind.REPORTED -> return error.detail ?: getString(R.string.error_reported)
            Kind.STORAGE -> R.string.error_storage
            Kind.STORAGE_FULL -> R.string.error_storage_full
            Kind.DESKTOP_NOT_CONFIGURED -> R.string.error_desktop_not_configured
            Kind.DESKTOP_UNREACHABLE -> R.string.error_desktop_unreachable
            Kind.TAILSCALE_OFF -> R.string.error_tailscale_off
            Kind.DESKTOP_UNAUTHORIZED -> R.string.error_desktop_unauthorized
            Kind.DESKTOP_HOST_REJECTED -> R.string.error_desktop_host_rejected
            Kind.DESKTOP_NOT_FOUND -> R.string.error_desktop_not_found
            Kind.DESKTOP_WRONG_ADDRESS -> R.string.error_desktop_wrong_address
            Kind.DESKTOP_NO_HTTPS -> R.string.error_desktop_no_https
        }
    )
    val showsDetail = error.kind in setOf(Kind.SERVER, Kind.UNEXPECTED_RESPONSE, Kind.MISSING_PERMISSION)
    return if (showsDetail && error.detail != null) "$text (${error.detail})" else text
}
