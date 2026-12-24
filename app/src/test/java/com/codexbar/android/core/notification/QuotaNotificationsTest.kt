package com.codexbar.android.core.notification

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.codexbar.android.MainActivity
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.domain.QuotaAlert
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.testing.SampleData
import com.codexbar.android.testing.TestClock
import com.codexbar.android.ui.format.updatedAtText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class QuotaNotificationsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val notifications = QuotaNotifications(context, TestClock())

    private fun Notification.text(key: String) = extras.getCharSequence(key)?.toString()

    @Test
    fun `the overview names every service and when it was measured`() {
        notifications.updateStatus(SampleData.phone, AppSettings())

        val shown = manager.getNotification(QuotaNotifications.STATUS_ID)
        val lines = shown.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)!!.map { it.toString() }
        val codexAge = context.resources.updatedAtText(SampleData.now.minusSeconds(3 * 3600), SampleData.now)
        assertEquals(listOf("Claude  7% left", "Codex  25% left · $codexAge", "z.ai  Reset", "OpenRouter  $60.00"), lines)
        assertEquals(SampleData.now.minusSeconds(150).toEpochMilli(), shown.`when`)
        assertEquals(MainActivity::class.java.name, shadowOf(shown.contentIntent).savedIntent.component!!.className)
        assertEquals(RefreshReceiver::class.java.name, shadowOf(shown.actions.single().actionIntent).savedIntent.component!!.className)
    }

    @Test
    fun `the overview goes away when it is turned off or has nothing to say`() {
        notifications.updateStatus(SampleData.phone, AppSettings())
        notifications.updateStatus(SampleData.phone, AppSettings(statusNotification = false))
        assertNull(manager.getNotification(QuotaNotifications.STATUS_ID))

        notifications.updateStatus(SampleData.phone, AppSettings())
        notifications.updateStatus(UsageSnapshot(), AppSettings())
        assertNull(manager.getNotification(QuotaNotifications.STATUS_ID))
    }

    @Test
    fun `alerts follow their own switches and replace each other per limit`() {
        val window = SampleData.claude.windows.last()
        fun alert(type: QuotaAlert.Type) = QuotaAlert(type, SampleData.claude, window)
        val low = alert(QuotaAlert.Type.LOW)

        notifications.showAlerts(listOf(low), AppSettings(lowQuotaAlerts = false))
        assertEquals(0, manager.size())

        notifications.showAlerts(listOf(low), AppSettings(resetAlerts = false))
        assertTrue(manager.getNotification(low.key, QuotaNotifications.ALERT_ID).text(Notification.EXTRA_TITLE)!!.contains("7% left"))
        notifications.showAlerts(listOf(alert(QuotaAlert.Type.USED_UP)), AppSettings())
        assertEquals(1, manager.size())
    }

    @Test
    fun `nothing is posted while Android blocks notifications`() {
        manager.setNotificationsEnabled(false)
        notifications.updateStatus(SampleData.phone, AppSettings())
        notifications.showAlerts(listOf(QuotaAlert(QuotaAlert.Type.LOW, SampleData.claude, SampleData.claude.windows[0])), AppSettings())
        assertEquals(0, manager.size())
    }
}
