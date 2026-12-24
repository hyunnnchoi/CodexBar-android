package com.codexbar.android

import android.service.quicksettings.Tile
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.tile.QuotaTileService
import com.codexbar.android.testing.FakeKeystore
import com.codexbar.android.testing.waitUntil
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Instant

/** The assembled app: real activity, dependency graph and stores, but no network or VPN. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1000dp-420dpi")
class AppTest {

    // Has to be there before the application starts reading.
    @get:Rule(order = 0)
    val keystore = object : ExternalResource() {
        override fun before() = FakeKeystore.install()
        override fun after() = FakeKeystore.uninstall()
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `a new user gets from the first screen to a computer that cannot be reached yet`() {
        waitFor("No services yet")
        compose.onNodeWithText("Set up").performClick()
        waitFor("Get usage from")
        compose.onNodeWithText("My computer").performClick()
        waitFor("Not connected yet")

        val (address, token) = "Address" to "Server token"
        compose.onNode(hasSetTextAction() and hasText(address)).performTextInput("192.168.0.10")
        compose.onNodeWithText("Check and connect").performClick()
        waitFor("Plain HTTP is allowed only for Tailscale addresses")

        compose.onNode(hasSetTextAction() and hasText(address)).performTextInput("")
        compose.onNode(hasSetTextAction() and hasText(token)).assertExists()
        // The source in use has not changed.
        compose.onNodeWithText("My computer").assertIsSelected()
    }

    private fun enterPoeKey(key: String) {
        waitFor("No services yet")
        compose.onNodeWithText("Set up").performClick()
        waitFor("Get usage from")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Poe"))
        compose.onNodeWithText("Poe").performClick()
        compose.onNode(hasSetTextAction() and hasText("API key")).performTextInput(key)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Check and save"))
        compose.onNodeWithText("Check and save").performClick()
    }

    @Test
    fun `a key that cannot be right is refused`() {
        enterPoeKey("bad…key")
        waitFor("The service refused this key")
    }

    @Test
    fun `the tile asks for setup and opens the app`() {
        val service = Robolectric.buildService(QuotaTileService::class.java).create().get()
        service.onStartListening()
        waitUntil("tile text") { service.qsTile.subtitle != null }
        assertEquals(service.getString(R.string.tile_setup), service.qsTile.subtitle)
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)

        val systemUi = Class.forName("android.service.quicksettings.IQSService")
        ReflectionHelpers.setField(service, "mService", ReflectionHelpers.createNullProxy(systemUi))
        // Throws on Android 14 when a tile starts an activity from a plain intent, as this one used to.
        service.onClick()
    }

    @Test
    fun `the tile shows a balance when no service has a limit`() {
        val service = Robolectric.buildService(QuotaTileService::class.java).create().get()
        val balance = UsageAmount(AmountKind.BALANCE, 12.5, unit = "USD")
        runBlocking {
            service.snapshots.updateData {
                UsageSnapshot(
                    providers = listOf(ProviderUsage("deepseek", "DeepSeek", amounts = listOf(balance), fetchedAt = Instant.now())),
                    attemptedAt = Instant.now()
                )
            }
        }
        service.onStartListening()
        waitUntil("tile text") { service.qsTile.subtitle == "DeepSeek $12.50" }
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
    }
}
