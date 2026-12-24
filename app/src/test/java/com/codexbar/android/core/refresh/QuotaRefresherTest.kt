package com.codexbar.android.core.refresh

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
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.workmanager.QuotaRefreshWorker
import com.codexbar.android.testing.FakeFetcher
import com.codexbar.android.testing.MemoryCredentialStore
import com.codexbar.android.testing.MemoryDataStore
import com.codexbar.android.testing.TestClock
import com.codexbar.android.testing.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
class QuotaRefresherTest {

    private val clock = TestClock()
    private val claude = FakeFetcher(AiService.CLAUDE, clock)
    private val codex = FakeFetcher(AiService.CODEX, clock)
    private val credentials = MemoryCredentialStore(
        AiService.CLAUDE to Credential.Claude("a", "r", ownedByPhone = true), AiService.CODEX to Credential.Codex("a")
    )
    private val settings = MemoryDataStore(AppSettings())
    private val snapshots = MemoryDataStore(UsageSnapshot())
    private val published = mutableListOf<Pair<UsageSnapshot, List<QuotaAlert>>>()

    private val publisher = object : SnapshotPublisher {
        override suspend fun publish(snapshot: UsageSnapshot, alerts: List<QuotaAlert>) {
            published += snapshot to alerts
        }
    }

    private fun TestScope.refresher(publisher: SnapshotPublisher = this@QuotaRefresherTest.publisher) = QuotaRefresher(
        PhoneReader(credentials, clock, setOf(claude, codex)),
        // Tailscale is off, so every request to the computer fails without a network.
        DesktopReader(credentials, DesktopClient(OkHttpClient(), { emptySet() })),
        credentials, settings, snapshots, publisher, clock, backgroundScope
    )

    @Test
    fun `stores and publishes what all services answered`() = runTest {
        codex.fails(Kind.SERVER)

        val result = refresher().refresh(RefreshTrigger.MANUAL)

        assertEquals(listOf("claude", "codex"), result.providers.map { it.id })
        assertNull(result.provider("claude")!!.error)
        assertEquals(Kind.SERVER, result.provider("codex")!!.error!!.kind)
        assertEquals(clock.now, result.attemptedAt)
        assertEquals(result, snapshots.value)
        assertEquals(result, published.single().first)
    }

    @Test
    fun `a slow service does not hold up the others`() = runTest {
        val answer = CompletableDeferred<Unit>()
        codex.answer = { answer.await(); AiService.CODEX.usage(clock.instant(), listOf(window(0.1))) }
        val refresher = refresher()

        val refresh = launch { refresher.refresh(RefreshTrigger.MANUAL) }
        runCurrent()

        assertTrue(snapshots.value.provider("claude")!!.hasReading)
        assertNull(snapshots.value.provider("codex"))
        assertEquals(RefreshTrigger.MANUAL, refresher.activity.value)
        answer.complete(Unit)
        refresh.join()
        assertTrue(snapshots.value.provider("codex")!!.hasReading)
        assertNull(refresher.activity.value)
    }

    @Test
    fun `requests at the same time share one refresh`() = runTest {
        val refresher = refresher()
        val triggers = listOf(RefreshTrigger.MANUAL, RefreshTrigger.BACKGROUND, RefreshTrigger.FOREGROUND, RefreshTrigger.MANUAL)
        triggers.map { async { refresher.refresh(it) } }.awaitAll()
        assertEquals(1, claude.fetches)
    }

    @Test
    fun `a refresh that rotates a token uses each token once`() = runTest {
        val seen = mutableListOf<String?>()
        claude.answer = { session ->
            val login = session.credential as Credential.Claude
            seen += login.refreshToken
            kotlinx.coroutines.delay(100)
            session.update(login.copy(refreshToken = login.refreshToken + "+"))
            AiService.CLAUDE.usage(clock.instant(), listOf(window(0.1)))
        }
        val refresher = refresher()

        List(4) { async { refresher.refresh(RefreshTrigger.CHANGED) } }.awaitAll()

        assertEquals(listOf("r", "r+", "r++", "r+++"), seen)
        assertEquals("r++++", (credentials.load(AiService.CLAUDE) as Credential.Claude).refreshToken)
    }

    @Test
    fun `a login deleted during its renewal stays deleted`() = runTest {
        val answer = CompletableDeferred<Unit>()
        claude.answer = { session ->
            answer.await()
            session.update((session.credential as Credential.Claude).copy(accessToken = "new"))
            AiService.CLAUDE.usage(clock.instant(), listOf(window(0.1)))
        }
        val refresher = refresher()
        val refresh = launch { refresher.refresh(RefreshTrigger.MANUAL) }
        runCurrent()

        refresher.remove(AiService.CLAUDE)
        answer.complete(Unit)
        refresh.join()

        assertNull(credentials.load(AiService.CLAUDE))
        assertEquals(listOf("codex"), snapshots.value.providers.map { it.id })
    }

    @Test
    fun `leaves a rate limited service alone until the time it named`() = runTest {
        claude.fails(Kind.RATE_LIMITED, retryAt = clock.now.plusSeconds(600))
        val refresher = refresher()
        refresher.refresh(RefreshTrigger.MANUAL)
        clock.advance(Duration.ofMinutes(9))
        refresher.refresh(RefreshTrigger.MANUAL)
        assertEquals(1 to 2, claude.fetches to codex.fetches)
        clock.advance(Duration.ofMinutes(1))
        refresher.refresh(RefreshTrigger.MANUAL)
        assertEquals(2 to 3, claude.fetches to codex.fetches)
    }

    @Test
    fun `alerts once when a limit runs low`() = runTest {
        val refresher = refresher()
        for (used in listOf(0.5, 0.85, 0.9)) {
            claude.answers(window(used))
            clock.advance(Duration.ofMinutes(10))
            refresher.refresh(RefreshTrigger.BACKGROUND)
        }
        assertEquals(listOf(0, 1, 0), published.map { it.second.size })
    }

    @Test
    fun `stores a login that works, and one that could not be checked, but not a refused one`() = runTest {
        val refresher = refresher()
        val new = Credential.Claude("new")

        claude.fails(Kind.SIGN_IN)
        assertEquals(Kind.SIGN_IN, refresher.checkAndSave(AiService.CLAUDE, new)!!.kind)
        assertEquals("a", (credentials.load(AiService.CLAUDE) as Credential.Claude).accessToken)
        assertTrue(published.isEmpty())

        claude.fails(Kind.NETWORK)
        assertEquals(Kind.NETWORK, refresher.checkAndSave(AiService.CLAUDE, new)!!.kind)
        assertEquals(new, credentials.load(AiService.CLAUDE))

        claude.answers(window(0.2))
        assertNull(refresher.checkAndSave(AiService.CLAUDE, new))
        assertEquals(0.2, snapshots.value.provider("claude")!!.windows.single().usedFraction)
    }

    @Test
    fun `changing the source starts over and never falls back to the other one`() = runTest {
        val refresher = refresher()
        refresher.refresh(RefreshTrigger.MANUAL)
        credentials.saveDesktop(DesktopConnection("100.101.102.103", "token"))
        settings.updateData { it.copy(source = UsageSource.DESKTOP) }

        val result = refresher.refresh(RefreshTrigger.CHANGED)

        assertEquals(UsageSource.DESKTOP, result.source)
        assertEquals(Kind.TAILSCALE_OFF, result.sourceError!!.kind)
        assertTrue(result.providers.isEmpty())
        assertEquals(1, claude.fetches)
    }

    @Test
    fun `knows when a refresh would be pointless`() {
        fun recent(trigger: RefreshTrigger, age: Duration, snapshot: UsageSnapshot = UsageSnapshot()) =
            QuotaRefresher.isRecentEnough(
                snapshot.copy(attemptedAt = clock.now.minus(age)), snapshot.source, trigger, clock.now
            )
        assertTrue(recent(RefreshTrigger.FOREGROUND, Duration.ofMinutes(4)))
        assertFalse(recent(RefreshTrigger.FOREGROUND, Duration.ofMinutes(5)))
        // A computer has its own cache, so it can be asked more often.
        assertFalse(recent(RefreshTrigger.FOREGROUND, Duration.ofMinutes(4), UsageSnapshot(UsageSource.DESKTOP)))
        assertTrue(recent(RefreshTrigger.MANUAL, Duration.ofSeconds(4)))
        assertFalse(recent(RefreshTrigger.MANUAL, Duration.ofSeconds(4), UsageSnapshot(sourceError = UsageError(Kind.NETWORK))))
        assertFalse(recent(RefreshTrigger.CHANGED, Duration.ZERO))

        val justReset = UsageSnapshot(
            providers = listOf(AiService.CLAUDE.usage(clock.now, listOf(window(0.9, resetsAt = clock.now.minusSeconds(1)))))
        )
        assertFalse(recent(RefreshTrigger.FOREGROUND, Duration.ofMinutes(2), justReset))
        assertFalse(
            QuotaRefresher.isRecentEnough(
                UsageSnapshot(attemptedAt = clock.now), UsageSource.DESKTOP, RefreshTrigger.BACKGROUND, clock.now
            )
        )
    }

    @Test
    fun `background work retries only when nothing got through`() {
        fun snapshot(vararg kinds: Kind?) = UsageSnapshot(
            providers = AiService.entries.zip(kinds.toList()).map { (service, kind) ->
                service.usage(clock.now).copy(error = kind?.let { UsageError(it) })
            }
        )
        assertTrue(QuotaRefreshWorker.isWorthRetrying(snapshot(Kind.NETWORK, Kind.SERVER)))
        assertFalse(QuotaRefreshWorker.isWorthRetrying(snapshot(Kind.NETWORK, null)))
        assertFalse(QuotaRefreshWorker.isWorthRetrying(snapshot(Kind.SIGN_IN)))
        assertFalse(QuotaRefreshWorker.isWorthRetrying(snapshot()))
        assertFalse(
            QuotaRefreshWorker.isWorthRetrying(UsageSnapshot(sourceError = UsageError(Kind.TAILSCALE_OFF)))
        )
    }

    @Test
    fun `an unreadable store keeps the readings and says so, and recovers`() = runTest {
        val refresher = refresher()
        val good = refresher.refresh(RefreshTrigger.MANUAL)
        credentials.isBroken = true
        clock.advance(Duration.ofMinutes(10))

        val broken = refresher.refresh(RefreshTrigger.MANUAL)
        assertEquals(good.providers, broken.providers)
        assertEquals(Kind.STORAGE, broken.sourceError!!.kind)
        assertTrue(QuotaRefreshWorker.isWorthRetrying(broken))

        credentials.isBroken = false
        assertNull(refresher.refresh(RefreshTrigger.MANUAL).sourceError)
    }

    @Test
    fun `another account's login brings neither old readings nor alerts about the difference`() = runTest {
        val refresher = refresher()
        claude.answers(window(0.5))
        refresher.refresh(RefreshTrigger.MANUAL)

        claude.fails(Kind.NETWORK)
        refresher.checkAndSave(AiService.CLAUDE, Credential.Claude("someone else"))
        assertFalse(snapshots.value.provider("claude")!!.hasReading)

        claude.answers(window(0.95))
        refresher.refresh(RefreshTrigger.CHANGED)
        assertTrue(published.all { it.second.isEmpty() })
    }

    @Test
    fun `the same login with other options keeps its readings`() = runTest {
        val refresher = refresher()
        refresher.refresh(RefreshTrigger.MANUAL)
        claude.fails(Kind.NETWORK)
        refresher.checkAndSave(AiService.CLAUDE, Credential.Claude("a", "r", ownedByPhone = false))
        assertTrue(snapshots.value.provider("claude")!!.hasReading)
    }

    @Test
    fun `deleting everything stops a check that would bring a login back`() = runTest {
        val answer = CompletableDeferred<Unit>()
        claude.answer = { answer.await(); AiService.CLAUDE.usage(clock.instant(), listOf(window(0.1))) }
        val refresher = refresher()
        val check = launch { refresher.checkAndSave(AiService.CLAUDE, Credential.Claude("new")) }
        val refresh = async { refresher.refresh(RefreshTrigger.MANUAL) }
        runCurrent()

        refresher.deleteAll()
        answer.complete(Unit)
        check.join()

        refresh.await()
        assertEquals(emptyMap<AiService, Credential>(), credentials.saved.value)
        assertEquals(emptyList<ProviderUsage>(), snapshots.value.providers)
        assertNull(refresher.activity.value)

        // And the next login works as ever.
        claude.answers(window(0.3))
        assertNull(refresher.checkAndSave(AiService.CLAUDE, Credential.Claude("new")))
        assertEquals(listOf("claude"), snapshots.value.providers.map { it.id })
    }

    @Test
    fun `a login that was renewed and then refused does not show the old account's usage`() = runTest {
        val refresher = refresher()
        refresher.refresh(RefreshTrigger.MANUAL)
        claude.answer = { session ->
            session.update((session.credential as Credential.Claude).copy(accessToken = "renewed"))
            throw UsageException(Kind.MISSING_PERMISSION)
        }

        val error = refresher.checkAndSave(AiService.CLAUDE, Credential.Claude("b", "rb", ownedByPhone = true))

        assertEquals(Kind.MISSING_PERMISSION, error!!.kind)
        assertEquals("renewed", (credentials.load(AiService.CLAUDE) as Credential.Claude).accessToken)
        assertFalse(snapshots.value.provider("claude")!!.hasReading)
        assertEquals(Kind.MISSING_PERMISSION, snapshots.value.provider("claude")!!.error!!.kind)
    }

    @Test
    fun `a full phone keeps the readings, and a stored login counts as stored`() = runTest {
        val refresher = refresher()
        val good = refresher.refresh(RefreshTrigger.MANUAL)
        snapshots.isFull = true
        clock.advance(Duration.ofMinutes(10))
        assertEquals(good, refresher.refresh(RefreshTrigger.MANUAL))
        assertNull(refresher.checkAndSave(AiService.CLAUDE, Credential.Claude("new")))
        assertEquals(Credential.Claude("new"), credentials.load(AiService.CLAUDE))
    }

    @Test
    fun `showing the stored readings again waits for a refresh that is being published`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val shown = mutableListOf<Int>()
        var calls = 0
        val refresher = refresher(object : SnapshotPublisher {
            override suspend fun publish(snapshot: UsageSnapshot, alerts: List<QuotaAlert>) {
                if (calls++ == 0) gate.await()
                shown += snapshot.providers.size
            }
        })
        val republish = launch { refresher.republish() }
        runCurrent()
        val refresh = launch { refresher.refresh(RefreshTrigger.MANUAL) }
        runCurrent()
        gate.complete(Unit)
        listOf(republish, refresh).joinAll()
        assertEquals("the newest comes last", listOf(0, 2), shown)
    }
}
