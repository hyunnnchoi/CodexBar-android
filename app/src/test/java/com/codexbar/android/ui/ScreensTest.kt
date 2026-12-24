package com.codexbar.android.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.refresh.RefreshTrigger
import com.codexbar.android.core.security.LoginInfo
import com.codexbar.android.core.widget.WidgetConfiguration
import com.codexbar.android.feature.dashboard.DashboardContent
import com.codexbar.android.feature.dashboard.DashboardUiState
import com.codexbar.android.feature.dashboard.DashboardUiState.Content
import com.codexbar.android.feature.settings.CredentialDraft
import com.codexbar.android.feature.settings.DesktopCheck
import com.codexbar.android.feature.settings.DesktopForm
import com.codexbar.android.feature.settings.InputField
import com.codexbar.android.feature.settings.ServiceCheck
import com.codexbar.android.feature.settings.ServiceItem
import com.codexbar.android.feature.settings.SettingsActions
import com.codexbar.android.feature.settings.SettingsContent
import com.codexbar.android.feature.settings.SettingsUiState
import com.codexbar.android.testing.SampleData
import com.codexbar.android.ui.theme.CodexBarTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Renders the screens with sample data. `./gradlew recordRoborazziDebug` also writes the pictures to
 * app/build/outputs/roborazzi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h1000dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class ScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(name: String, content: @Composable () -> Unit) {
        compose.setContent { CodexBarTheme(dynamicColor = false) { content() } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun dashboard(name: String, state: DashboardUiState) =
        show(name) { DashboardContent(state, SampleData.now, onRefresh = {}, onOpenSettings = {}) }

    private val phone = DashboardUiState(UsageSource.PHONE, Content.Usage(SampleData.phone))
    private val desktop = DashboardUiState(UsageSource.DESKTOP, Content.Usage(SampleData.desktop))

    @Test
    fun `dashboard light`() = dashboard("dashboard-light", phone)

    @Test
    @Config(qualifiers = "+night")
    fun `dashboard dark`() = dashboard("dashboard-dark", phone)

    @Test
    @Config(qualifiers = "+ko")
    fun `dashboard Korean`() = dashboard("dashboard-ko", phone)

    @Test
    @Config(qualifiers = "+w900dp-h700dp")
    fun `dashboard tablet`() = dashboard("dashboard-tablet", phone)

    @Test
    fun `dashboard with an unreachable computer`() {
        dashboard("dashboard-desktop", desktop.copy(activity = RefreshTrigger.MANUAL))
        compose.onNodeWithText("Accounts 2", substring = true).performClick()
        compose.onNodeWithText("Token expired").assertExists()
    }

    @Test
    @Config(qualifiers = "+night")
    fun `dashboard with an unreachable computer dark`() = dashboard("dashboard-desktop-dark", desktop)

    @Test
    fun `dashboard before setup`() = dashboard("dashboard-welcome", DashboardUiState(content = Content.NotSetUp))

    @Test
    fun `dashboard with a computer that reports nothing`() = dashboard(
        "dashboard-empty",
        DashboardUiState(UsageSource.DESKTOP, Content.Usage(UsageSnapshot(UsageSource.DESKTOP, attemptedAt = SampleData.now)))
    )

    private val services = AiService.entries.map { ServiceItem(it) }

    private fun settings(vararg changed: ServiceItem) = SettingsUiState(
        services = services.map { item -> changed.firstOrNull { it.service == item.service } ?: item }
    )

    @Test
    fun `settings on the phone`() {
        val connected = ServiceItem(AiService.CODEX, LoginInfo(), error = UsageError(Kind.SHARED_LOGIN_EXPIRED))
        show("settings-phone") {
            SettingsContent(
                settings(ServiceItem(AiService.CLAUDE, LoginInfo(ownedByPhone = true), check = ServiceCheck.Works), connected),
                SettingsActions(), expandedService = AiService.CLAUDE
            )
        }
    }

    @Test
    @Config(qualifiers = "+ko-night")
    fun `settings on the phone Korean`() = show("settings-phone-ko-dark") {
        val draft = CredentialDraft(mapOf(InputField.SECRET to "secret-key"))
        SettingsContent(
            settings(ServiceItem(AiService.ZAI, draft = draft, check = ServiceCheck.Refused(UsageError(Kind.SIGN_IN)))),
            SettingsActions(), expandedService = AiService.ZAI
        )
    }

    @Test
    fun `settings with a computer`() {
        show("settings-desktop") {
            SettingsContent(
                settings().copy(
                    settings = AppSettings(source = UsageSource.DESKTOP), shownSource = UsageSource.DESKTOP,
                    desktop = DesktopForm(
                        connectedUrl = "http://100.101.102.103:8080", keepsToken = true,
                        check = DesktopCheck.Connected("0.88.3", 7)
                    )
                ),
                SettingsActions()
            )
        }
        compose.onNodeWithText("How to set up the computer").performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings-desktop-help.png")
    }

    @Test
    fun `widget configuration`() {
        val confirmed = mutableListOf<Set<String>?>()
        show("widget-config") { WidgetConfiguration(SampleData.phone.providers, null, confirmed::add) }
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Codex").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf(null, setOf("claude", "copilot", "zai", "openrouter")), confirmed)
    }

    @Test
    @Config(qualifiers = "+w360dp-h1400dp", fontScale = 1.3f)
    fun `small phone with large letters`() {
        val poe = ServiceItem(AiService.ZAI, LoginInfo(Region.CHINA), check = ServiceCheck.Works)
        show("settings-small-large-font") {
            SettingsContent(settings(poe), SettingsActions(), expandedService = AiService.ZAI)
        }
        // Whole words, not "Re/mo/ve".
        val remove = compose.onNodeWithText("Remove").fetchSemanticsNode().layoutInfo
        assertTrue("${remove.width} x ${remove.height}", remove.width > remove.height)
    }

    @Test
    @Config(qualifiers = "+w360dp-h800dp", fontScale = 1.5f)
    fun `dashboard on a small phone with large letters`() = dashboard("dashboard-small-large-font", desktop)

    @Test
    fun `pulling again right after a refresh does not leave the indicator behind`() {
        var refreshes = 0
        compose.setContent {
            CodexBarTheme(dynamicColor = false) {
                // Returns at once, as the refresher does when the readings are only seconds old.
                DashboardContent(phone, SampleData.now, onRefresh = { refreshes++ }, onOpenSettings = {})
            }
        }
        compose.onNode(hasScrollToNodeAction()).performTouchInput { swipeDown(startY = 100f, endY = 1500f) }
        compose.waitUntil(5_000) { refreshes == 1 }
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        // The indicator is always there; its progress says how far it has been pulled into view.
        val isVisible = SemanticsMatcher("a visible indicator") { node ->
            val range = node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            range == ProgressBarRangeInfo.Indeterminate || range != null && range.range == 0f..1f && range.current > 0f
        }
        compose.onAllNodes(isVisible).assertCountEquals(0)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/dashboard-after-pull.png")
    }

    @Test
    fun `screen readers hear whether a service is open`() {
        show("settings-closed") { SettingsContent(settings(), SettingsActions()) }
        fun row() = compose.onNode(hasClickAction() and hasText("Claude"))
        row().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)).performClick()
        row().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
    }
}
