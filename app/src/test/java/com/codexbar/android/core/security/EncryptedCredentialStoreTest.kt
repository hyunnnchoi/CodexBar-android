package com.codexbar.android.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.data.LegacySettingsMigration
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.LoginKind
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.testing.FakeKeystore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.KeyStoreException
import java.time.Instant

/** Mostly uses unencrypted preferences, which show what is written. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class EncryptedCredentialStoreTest {

    private val prefs: SharedPreferences =
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("test", Context.MODE_PRIVATE)

    private fun store() = EncryptedCredentialStore(Dispatchers.Unconfined) { prefs }

    private val time = Instant.parse("2026-12-24T12:00:00Z")

    private fun example(service: AiService): Credential = when (service.login) {
        LoginKind.CLAUDE_OAUTH -> Credential.Claude("a", "r", time, "user:profile", "Max", ownedByPhone = true)
        LoginKind.CODEX_OAUTH -> Credential.Codex("a", "r", "account", time, ownedByPhone = true)
        LoginKind.GEMINI_OAUTH -> Credential.Gemini("a", "r", time, "client", "secret", "id")
        LoginKind.API_KEY -> Credential.ApiKey("key", service.regions.lastOrNull())
    }

    @Test
    fun `returns every kind of login as it was stored`() = runBlocking {
        AiService.entries.forEach { store().save(it, example(it)) }

        val reopened = store()
        AiService.entries.forEach { assertEquals(example(it), reopened.load(it)) }
        val logins = reopened.logins.first()!!
        assertEquals(AiService.entries.toSet(), logins.keys)
        assertEquals(LoginInfo(ownedByPhone = true, hasRefreshToken = true), logins[AiService.CLAUDE])
        assertEquals(LoginInfo(region = Region.CHINA), logins[AiService.ZAI])
        assertEquals(logins.keys, reopened.configured())
    }

    @Test
    fun `a new login leaves nothing of the old one behind`() = runBlocking {
        val store = store()
        store.save(AiService.CLAUDE, example(AiService.CLAUDE))
        store.save(AiService.CLAUDE, Credential.Claude("b"))
        assertEquals(Credential.Claude("b"), store.load(AiService.CLAUDE))

        store.delete(AiService.CLAUDE)
        assertNull(store.load(AiService.CLAUDE))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `replacing a deleted login does not bring it back`() = runBlocking {
        val store = store()
        store.replace(AiService.CLAUDE, Credential.Claude("b"))
        assertNull(store.load(AiService.CLAUDE))
    }

    @Test
    fun `reads logins of earlier releases, as shared with a computer`() = runBlocking {
        prefs.edit()
            .putString("CLAUDE_access_token", "a").putString("CLAUDE_refresh_token", "r")
            .putLong("CLAUDE_expires_at", time.epochSecond).putString("CLAUDE_scopes", "user:profile")
            .putString("CODEX_access_token", "a").putString("CODEX_refresh_token", "r").putString("CODEX_account_id", "x")
            .putString("GEMINI_access_token", "a").putString("GEMINI_refresh_token", "r")
            .putLong("GEMINI_expires_at_ms", time.toEpochMilli())
            .putString("GEMINI_oauth_client_id", "c").putString("GEMINI_oauth_client_secret", "s")
            .commit()

        assertEquals(Credential.Claude("a", "r", time, "user:profile"), store().load(AiService.CLAUDE))
        assertEquals(Credential.Codex("a", "r", "x"), store().load(AiService.CODEX))
        assertEquals(Credential.Gemini("a", "r", time, "c", "s"), store().load(AiService.GEMINI))
    }

    @Test
    fun `moves the settings of earlier releases once`() = runBlocking {
        prefs.edit().putLong("refresh_interval_minutes", 60).putBoolean("notifications_enabled", false)
            .putLong("CLAUDE_five_hour_resets_at", 1).putString("CLAUDE_access_token", "a").commit()
        val migration = LegacySettingsMigration(store())

        assertTrue(migration.shouldMigrate(AppSettings()))
        assertEquals(
            AppSettings(
                refreshIntervalMinutes = 60, statusNotification = false, lowQuotaAlerts = false, resetAlerts = false
            ),
            migration.migrate(AppSettings())
        )
        migration.cleanUp()

        assertFalse(migration.shouldMigrate(AppSettings()))
        assertEquals(setOf("CLAUDE_access_token"), prefs.all.keys)
    }

    @Test
    fun `late settings of earlier releases do not undo newer choices`() = runBlocking {
        prefs.edit().putLong("refresh_interval_minutes", 15).putBoolean("notifications_enabled", true).commit()
        val migration = LegacySettingsMigration(store())
        val chosen = AppSettings(refreshIntervalMinutes = 0, statusNotification = false)
        assertEquals(chosen, migration.migrate(chosen))
        assertEquals(15, migration.migrate(AppSettings()).refreshIntervalMinutes)
    }

    @Test
    fun `keeps the computer's address apart from its token`() = runBlocking {
        val store = store()
        assertNull(store.desktopUrl.first())
        store.saveDesktop(DesktopConnection("my-mac", "token"))
        assertEquals("my-mac", store.desktopUrl.first())
        assertEquals(DesktopConnection("my-mac", "token"), store().loadDesktop())
        store.deleteAll()
        assertNull(store.loadDesktop())
    }

    @Test
    fun `a keystore that does not answer is an error, not an empty store`() = runBlocking {
        store().save(AiService.CLAUDE, example(AiService.CLAUDE))
        var isBroken = true
        val store = EncryptedCredentialStore(Dispatchers.Unconfined) { if (isBroken) throw KeyStoreException("busy") else prefs }

        assertNull(store.logins.first())
        assertFalse(LegacySettingsMigration(store).shouldMigrate(AppSettings()))
        val attempts = listOf<suspend () -> Any?>(
            { store.configured() }, { store.load(AiService.CLAUDE) }, { store.loadDesktop() },
            { store.save(AiService.POE, Credential.ApiKey("key", Region.GLOBAL)) }
        )
        for (attempt in attempts) {
            try {
                attempt()
                fail("Expected an error")
            } catch (e: UsageException) {
                assertEquals(Kind.STORAGE, e.error.kind)
            }
        }

        isBroken = false
        assertEquals(setOf(AiService.CLAUDE), store.configured())
        assertEquals(setOf(AiService.CLAUDE), store.logins.first()!!.keys)
    }

    @Test
    fun `deleting all logins replaces a file that is broken for good`() = runBlocking {
        var isBroken = true
        val store = EncryptedCredentialStore(
            Dispatchers.Unconfined, discardFile = { isBroken = false }
        ) { if (isBroken) throw KeyStoreException("gone") else prefs }
        assertNull(store.logins.first())

        store.deleteAll()
        store.save(AiService.POE, Credential.ApiKey("key"))
        assertEquals(setOf(AiService.POE), store.logins.first()!!.keys)
    }

    @Test
    fun `the encrypted file survives a keystore that is busy, but not a lost key`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun encrypted() = EncryptedCredentialStore(
            Dispatchers.Unconfined, { EncryptedCredentialStore.discard(context) }
        ) { EncryptedCredentialStore.openEncrypted(context) }
        val login = example(AiService.CLAUDE)
        FakeKeystore.install()
        try {
            encrypted().save(AiService.CLAUDE, login)
            assertEquals(login, encrypted().load(AiService.CLAUDE))
            val file = File(context.dataDir, "shared_prefs/codexbar_secure_prefs.xml").readText()
            assertFalse("names are encrypted as well", "CLAUDE" in file)

            FakeKeystore.isBroken = true
            assertTrue(runCatching { encrypted().load(AiService.CLAUDE) }.isFailure)
            FakeKeystore.isBroken = false
            assertEquals(login, encrypted().load(AiService.CLAUDE))

            // What restoring a backup on a new phone amounts to.
            FakeKeystore.keys.clear()
            assertNull(encrypted().load(AiService.CLAUDE))
            encrypted().save(AiService.CLAUDE, login)
            assertEquals(login, encrypted().load(AiService.CLAUDE))
        } finally {
            FakeKeystore.uninstall()
        }
    }

    @Test
    fun `the file is given up only when the keystore works and still cannot open it`() {
        var resets = 0
        fun open(isWorking: Boolean, opens: (attempt: Int) -> Boolean): Boolean {
            var attempt = 0
            resets = 0
            return runCatching {
                EncryptedCredentialStore.openOrReset(
                    open = { if (opens(attempt++)) prefs else throw KeyStoreException("no") },
                    isKeystoreWorking = { isWorking },
                    reset = { resets++ }
                )
            }.isSuccess
        }
        assertTrue(open(isWorking = false) { it == 0 })
        assertFalse(open(isWorking = false) { false })
        assertEquals("the logins may still be good", 0, resets)
        assertTrue(open(isWorking = true) { it == 1 })
        assertEquals("it had recovered meanwhile", 0, resets)
        assertTrue(open(isWorking = true) { it == 2 })
        assertEquals("nobody can read it any more", 1, resets)
    }
}
