package com.codexbar.android.feature.settings

import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.data.DesktopReader
import com.codexbar.android.core.data.PhoneReader
import com.codexbar.android.core.data.desktop.DesktopClient
import com.codexbar.android.core.data.phone.usage
import com.codexbar.android.core.domain.QuotaAlert
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.refresh.QuotaRefresher
import com.codexbar.android.core.refresh.SnapshotPublisher
import com.codexbar.android.testing.FakeFetcher
import com.codexbar.android.testing.MemoryCredentialStore
import com.codexbar.android.testing.MemoryDataStore
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.json
import com.codexbar.android.testing.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val clock = TestClock()
    private val computer = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val credentials = MemoryCredentialStore()
    private val settings = MemoryDataStore(AppSettings())
    private val snapshots = MemoryDataStore(UsageSnapshot())
    private val poe = FakeFetcher(AiService.POE, clock)
    private val document = javaClass.getResource("/dashboard-v1.json")!!.readText()

    /** Every name leads to the test server. */
    private val desktop = DesktopClient(
        OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
        }).build(),
        tailnet = { setOf(InetAddress.getByName("127.0.0.1")) }, retryDelayMillis = 1
    )
    private lateinit var model: SettingsViewModel

    @Before
    fun start() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        computer.start(InetAddress.getByName("127.0.0.1"), 0)
        val refresher = QuotaRefresher(
            PhoneReader(credentials, clock, setOf(poe, FakeFetcher(AiService.CLAUDE, clock), FakeFetcher(AiService.KIMI, clock))), DesktopReader(credentials, desktop),
            credentials, settings, snapshots,
            object : SnapshotPublisher {
                override suspend fun publish(snapshot: UsageSnapshot, alerts: List<QuotaAlert>) = Unit
            },
            clock, scope
        )
        model = SettingsViewModel(settings, credentials, desktop, refresher, snapshots)
    }

    @After
    fun stop() {
        scope.cancel()
        computer.shutdown()
        Dispatchers.resetMain()
    }

    private fun await(condition: (SettingsUiState) -> Boolean): SettingsUiState = runBlocking {
        withTimeout(5_000) { model.uiState.first(condition) }
    }

    private fun poeItem(condition: (ServiceItem) -> Boolean): ServiceItem =
        await { state -> state.services.any { it.service == AiService.POE && condition(it) } }
            .services.first { it.service == AiService.POE }

    private fun connect(address: String, token: String) {
        model.editDesktop(address, token)
        model.connectDesktop()
    }

    private fun typeKey(key: String) = model.editDraft(AiService.POE) { it.copy(fields = mapOf(InputField.SECRET to key)) }

    @Test
    fun `connecting a computer stores it and makes it the source`() {
        repeat(3) { computer.enqueue(json(document)) }
        model.showSource(UsageSource.DESKTOP)
        assertEquals(UsageSource.PHONE, await { it.shownSource == UsageSource.DESKTOP }.settings.source)

        connect(" my-mac:${computer.port} ", " tok\nen ")

        val state = await { it.desktop.check is DesktopCheck.Connected && it.settings.source == UsageSource.DESKTOP }
        assertEquals("0.88.2", (state.desktop.check as DesktopCheck.Connected).version)
        assertEquals(DesktopConnection("my-mac:${computer.port}", "token"), credentials.desktop.value)
    }

    @Test
    fun `a computer that refuses the token is neither stored nor used`() {
        computer.enqueue(MockResponse().setResponseCode(401))

        connect("my-mac:${computer.port}", "wrong")

        val check = await { it.desktop.check is DesktopCheck.Failed }.desktop.check as DesktopCheck.Failed
        assertEquals(Kind.DESKTOP_UNAUTHORIZED, check.error.kind)
        assertNull(credentials.desktop.value)
        assertEquals(UsageSource.PHONE, settings.value.source)
    }

    @Test
    fun `a saved token goes only to the computer it was entered for`() {
        credentials.desktop.value = DesktopConnection("my-mac:${computer.port}", "saved")

        connect("other-mac:${computer.port}", "")
        await { it.desktop.check == DesktopCheck.TokenMissing }
        assertEquals(0, computer.requestCount)

        repeat(3) { computer.enqueue(json(document)) }
        connect("http://MY-MAC:${computer.port}/", "")
        await { it.desktop.check is DesktopCheck.Connected }
        assertEquals("Bearer saved", computer.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `unusable addresses are explained without a request`() {
        for ((address, check) in listOf(
            "" to DesktopCheck.BadAddress.MALFORMED,
            "localhost:8080" to DesktopCheck.BadAddress.POINTS_TO_PHONE,
            "http://192.168.0.10:8080" to DesktopCheck.BadAddress.NOT_ENCRYPTED
        )) {
            connect(address, "token")
            assertEquals(address, check, await { it.desktop.check != DesktopCheck.Idle }.desktop.check)
        }
        assertEquals(0, computer.requestCount)
    }

    @Test
    fun `disconnecting forgets the token and returns to the phone`() {
        credentials.desktop.value = DesktopConnection("my-mac", "token")
        runBlocking { settings.updateData { it.copy(source = UsageSource.DESKTOP) } }

        model.disconnectDesktop()

        await { it.settings.source == UsageSource.PHONE && it.desktop.connectedUrl == null }
        assertNull(credentials.desktop.value)
    }

    @Test
    fun `a working key is stored and leaves the form`() {
        typeKey(" key ")
        model.saveService(AiService.POE)

        val item = poeItem { it.check == ServiceCheck.Works }
        assertTrue(item.isConnected)
        assertEquals(CredentialDraft(), item.draft)
        assertEquals(Credential.ApiKey("key"), credentials.saved.value[AiService.POE])
    }

    @Test
    fun `a refused key stays in the form and does not replace the working one`() {
        credentials.saved.value = mapOf(AiService.POE to Credential.ApiKey("works"))
        poe.fails(Kind.SIGN_IN)
        typeKey("typo")
        model.saveService(AiService.POE)

        val item = poeItem { it.check is ServiceCheck.Refused }
        assertEquals("typo", item.draft.fields[InputField.SECRET])
        assertEquals(Credential.ApiKey("works"), credentials.saved.value[AiService.POE])
        // Typing again clears the message about the old input.
        typeKey("typo2")
        poeItem { it.check == ServiceCheck.Idle }
    }

    @Test
    fun `a key is kept when the service cannot be reached`() {
        poe.fails(Kind.NETWORK)
        typeKey("key")
        model.saveService(AiService.POE)

        poeItem { it.check is ServiceCheck.Unchecked && it.isConnected }
        assertEquals(Credential.ApiKey("key"), credentials.saved.value[AiService.POE])
    }

    @Test
    fun `deleting all logins leaves nothing behind`() {
        credentials.saved.value = mapOf(AiService.POE to Credential.ApiKey("key"))
        credentials.desktop.value = DesktopConnection("my-mac", "token")
        runBlocking { settings.updateData { it.copy(source = UsageSource.DESKTOP, refreshIntervalMinutes = 60) } }

        model.deleteAllLogins()

        await { state -> state.settings.source == UsageSource.PHONE && state.services.none { it.isConnected } }
        assertNull(credentials.desktop.value)
        assertEquals(emptyList<Any>(), snapshots.value.providers)
        assertEquals("other settings stay", 60, settings.value.refreshIntervalMinutes)
    }

    @Test
    fun `the token may stay empty only for the connected computer`() {
        credentials.desktop.value = DesktopConnection("my-mac:8080", "saved")
        assertEquals("my-mac:8080", await { it.desktop.keepsToken }.desktop.address)
        model.editDesktop(address = "my-mac:9090")
        await { !it.desktop.keepsToken && it.desktop.address == "my-mac:9090" }
        // Typed secrets are dropped once they are stored, and shown in no screenshot until then.
        model.editDesktop(token = "x")
        await { it.holdsSecrets }
    }

    @Test
    fun `another computer starts without the readings of the last one, the same one keeps them`() {
        credentials.desktop.value = DesktopConnection("my-mac:${computer.port}", "saved")
        val old = UsageSnapshot(UsageSource.DESKTOP, listOf(ProviderUsage("grok", "Grok", windows = listOf(window(0.9)))))
        runBlocking {
            settings.updateData { it.copy(source = UsageSource.DESKTOP) }
            snapshots.updateData { old }
        }
        computer.enqueue(json(document))
        repeat(9) { computer.enqueue(MockResponse().setResponseCode(500)) }
        connect("my-mac:${computer.port}", "")
        await { it.desktop.check is DesktopCheck.Connected }
        waitForError()
        assertEquals(old.providers, snapshots.value.providers)

        val other = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        other.enqueue(json(document))
        repeat(9) { other.enqueue(MockResponse().setResponseCode(500)) }
        connect("other-mac:${other.port}", "token")
        await { it.desktop.connectedUrl == "other-mac:${other.port}" && it.desktop.check is DesktopCheck.Connected }
        runBlocking { withTimeout(5_000) { snapshots.data.first { it.providers.isEmpty() && it.sourceError != null } } }
        other.shutdown()
    }

    private fun waitForError() = runBlocking { withTimeout(5_000) { snapshots.data.first { it.sourceError != null } } }

    @Test
    fun `choosing the phone calls off a slow check of the computer`() {
        computer.enqueue(json(document).setHeadersDelay(1, TimeUnit.SECONDS))
        connect("my-mac:${computer.port}", "token")
        await { it.desktop.check == DesktopCheck.Running }

        model.showSource(UsageSource.PHONE)
        await { it.desktop.check == DesktopCheck.Idle && it.shownSource == UsageSource.PHONE }
        Thread.sleep(1_300)

        assertNull(credentials.desktop.value)
        assertEquals(UsageSource.PHONE, settings.value.source)
    }

    @Test
    fun `a new key goes to the region of the stored one`() {
        credentials.saved.value = mapOf(AiService.KIMI to Credential.ApiKey("old", Region.CHINA))
        fun awaitKimi(condition: (ServiceItem) -> Boolean) =
            await { state -> condition(state.services.first { it.service == AiService.KIMI }) }
        awaitKimi { it.region == Region.CHINA && !it.canSave }

        model.editDraft(AiService.KIMI) { it.copy(fields = mapOf(InputField.SECRET to "new")) }
        model.saveService(AiService.KIMI)
        awaitKimi { it.check == ServiceCheck.Works }
        assertEquals(Credential.ApiKey("new", Region.CHINA), credentials.saved.value[AiService.KIMI])

        // Moving the stored key to another region does not need the key again.
        model.editDraft(AiService.KIMI) { it.copy(region = Region.GLOBAL) }
        model.saveService(AiService.KIMI)
        awaitKimi { it.check == ServiceCheck.Works && it.region == Region.GLOBAL }
        assertEquals(Credential.ApiKey("new", Region.GLOBAL), credentials.saved.value[AiService.KIMI])
    }

    @Test
    fun `a stored login changes its options without being entered again`() {
        val login = Credential.Claude("a", "r", plan = "Max")
        credentials.saved.value = mapOf(AiService.CLAUDE to login)
        fun claudeItem(condition: (ServiceItem) -> Boolean) =
            await { state -> condition(state.services.first { it.service == AiService.CLAUDE }) }
        claudeItem { it.isConnected && !it.ownedByPhone && !it.canSave }

        model.editDraft(AiService.CLAUDE) { it.copy(ownedByPhone = true) }
        claudeItem { it.ownedByPhone && it.canSave }
        model.saveService(AiService.CLAUDE)

        claudeItem { it.check == ServiceCheck.Works && !it.canSave }
        assertEquals(login.copy(ownedByPhone = true), credentials.saved.value[AiService.CLAUDE])
    }

    @Test
    fun `storage problems are shown instead of crashing`() {
        credentials.saved.value = mapOf(AiService.POE to Credential.ApiKey("key"))
        credentials.desktop.value = DesktopConnection("my-mac", "token")
        await { it.desktop.connectedUrl != null }
        credentials.isBroken = true

        model.removeService(AiService.POE)
        assertEquals(Kind.STORAGE, (poeItem { it.check is ServiceCheck.Refused }.check as ServiceCheck.Refused).error.kind)
        typeKey("new")
        model.saveService(AiService.POE)
        poeItem { it.check is ServiceCheck.Refused }
        model.disconnectDesktop()
        await { it.desktop.check is DesktopCheck.Failed }
        model.deleteAllLogins()
        assertEquals(Kind.STORAGE, await { it.deleteError != null }.deleteError!!.kind)
        assertEquals(1, credentials.saved.value.size)
    }

    @Test
    fun `deleting everything calls off a check that is still running`() {
        val answer = CompletableDeferred<Unit>()
        poe.answer = { answer.await(); AiService.POE.usage(clock.instant()) }
        typeKey("key")
        model.saveService(AiService.POE)
        poeItem { it.check == ServiceCheck.Running }

        model.deleteAllLogins()
        poeItem { it.check == ServiceCheck.Idle && it.draft == CredentialDraft() }
        answer.complete(Unit)
        Thread.sleep(200)
        assertEquals(emptyMap<AiService, Credential>(), credentials.saved.value)
    }

    @Test
    fun `a login can be handed to the phone only with its refresh token`() {
        credentials.saved.value = mapOf(AiService.CLAUDE to Credential.Claude("a"))
        fun claudeItem(condition: (ServiceItem) -> Boolean) =
            await { state -> condition(state.services.first { it.service == AiService.CLAUDE }) }

        model.editDraft(AiService.CLAUDE) { it.copy(ownedByPhone = true) }
        claudeItem { it.isConnected && it.needsRefreshToken && !it.canSave }
        model.saveService(AiService.CLAUDE)
        claudeItem { it.check == ServiceCheck.InputMissing }
        assertEquals(Credential.Claude("a"), credentials.saved.value[AiService.CLAUDE])

        model.editDraft(AiService.CLAUDE) { it.copy(fields = mapOf(InputField.REFRESH_TOKEN to "r")) }
        claudeItem { it.canSave }
        model.saveService(AiService.CLAUDE)
        claudeItem { it.check == ServiceCheck.Works }
        assertEquals(Credential.Claude("a", "r", ownedByPhone = true), credentials.saved.value[AiService.CLAUDE])
    }

    @Test
    fun `a full phone is not reported as a network problem`() {
        settings.isFull = true
        credentials.desktop.value = DesktopConnection("my-mac", "token")
        model.showSource(UsageSource.DESKTOP)
        val check = await { it.desktop.check is DesktopCheck.Failed }.desktop.check as DesktopCheck.Failed
        assertEquals(Kind.STORAGE_FULL, check.error.kind)
        // A switch that jumps back is all that can be done here.
        model.update { it.copy(resetAlerts = false) }
        assertTrue(settings.value.resetAlerts)
    }
}
