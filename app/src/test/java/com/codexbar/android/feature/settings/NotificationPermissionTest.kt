package com.codexbar.android.feature.settings

import android.app.Application
import android.app.NotificationManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import com.codexbar.android.R
import com.codexbar.android.core.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Android says "not granted" both when the user closes its question and when it no longer asks one. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NotificationPermissionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun block() = shadowOf(compose.activity.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

    private fun tapWhenAnsweredAfter(delay: Duration) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    ShadowSystemClock.advanceBy(delay)
                    dispatchResult(requestCode, false)
                }
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                Column { NotificationSection(AppSettings(), SettingsActions()) }
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.notify_permission)).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `opens the system settings when Android no longer asks`() {
        tapWhenAnsweredAfter(Duration.ofMillis(100))
        assertEquals(
            Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(compose.activity).nextStartedActivity?.action
        )
    }

    @Test
    fun `leaves a user alone who has just closed the question`() {
        tapWhenAnsweredAfter(Duration.ofSeconds(2))
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }
}
