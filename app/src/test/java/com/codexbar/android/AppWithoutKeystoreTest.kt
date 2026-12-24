package com.codexbar.android

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The assembled app on a phone whose secure storage cannot be opened. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1000dp-420dpi")
class AppWithoutKeystoreTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `says what is wrong instead of asking for a new setup`() {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("secure storage is not working", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("No services yet").assertDoesNotExist()
    }
}
