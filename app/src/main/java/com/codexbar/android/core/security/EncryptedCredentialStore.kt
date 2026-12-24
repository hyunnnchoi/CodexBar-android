package com.codexbar.android.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.LoginKind
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the file and key names of earlier releases, so credentials entered there stay available.
 */
class EncryptedCredentialStore(
    private val io: CoroutineDispatcher,
    private val discardFile: () -> Unit = {},
    private val openPrefs: () -> SharedPreferences
) : CredentialStore {

    /** @param isRead false while the file could not be opened; the rest is empty then. */
    private class Contents(
        val isRead: Boolean,
        val logins: Map<AiService, LoginInfo> = emptyMap(),
        val desktopUrl: String? = null
    )

    private val mutex = Mutex()
    private var opened: SharedPreferences? = null
    private val contents = MutableStateFlow<Contents?>(null)

    override val logins: Flow<Map<AiService, LoginInfo>?> =
        contents.onStart { ensureLoaded() }.filterNotNull().map { stored -> stored.logins.takeIf { stored.isRead } }.distinctUntilChanged()

    override val desktopUrl: Flow<String?> =
        contents.onStart { ensureLoaded() }.filterNotNull().map { it.desktopUrl }.distinctUntilChanged()

    override suspend fun configured(): Set<AiService> = access { readLogins(it).keys }

    override suspend fun load(service: AiService): Credential? = access { read(it, service) }

    override suspend fun save(service: AiService, credential: Credential) = edit { _, editor ->
        overwrite(editor, service, credential)
    }

    override suspend fun replace(service: AiService, credential: Credential) = edit { prefs, editor ->
        if (read(prefs, service) != null) overwrite(editor, service, credential)
    }

    override suspend fun delete(service: AiService) = edit { _, editor -> editor.removeCredential(service) }

    override suspend fun loadDesktop(): DesktopConnection? = access { prefs ->
        val url = prefs.text(DESKTOP_URL) ?: return@access null
        val token = prefs.text(DESKTOP_TOKEN) ?: return@access null
        DesktopConnection(url, token)
    }

    override suspend fun saveDesktop(connection: DesktopConnection) = edit { _, editor ->
        editor.putString(DESKTOP_URL, connection.url).putString(DESKTOP_TOKEN, connection.token)
    }

    override suspend fun deleteDesktop() = edit { _, editor ->
        editor.remove(DESKTOP_URL).remove(DESKTOP_TOKEN)
    }

    /** Also the way out when the file or its key is broken for good: then both are replaced. */
    override suspend fun deleteAll() = try {
        edit { _, editor -> editor.clear() }
    } catch (_: UsageException) {
        withContext(io) {
            mutex.withLock {
                try {
                    opened = null
                    discardFile()
                    publish(prefs())
                } catch (e: Exception) {
                    throw UsageException(UsageError.Kind.STORAGE, e.javaClass.simpleName, e)
                }
            }
        }
    }

    /** Settings that earlier releases kept next to the credentials. Moved out by [com.codexbar.android.core.data.LegacySettingsMigration]. */
    suspend fun legacySettings(): LegacySettings? = try {
        access { prefs ->
            val hasInterval = prefs.contains(LEGACY_INTERVAL)
            val hasNotifications = prefs.contains(LEGACY_NOTIFICATIONS)
            if (!hasInterval && !hasNotifications) return@access null
            LegacySettings(
                refreshIntervalMinutes = if (hasInterval) prefs.getLong(LEGACY_INTERVAL, 30) else null,
                notificationsEnabled = if (hasNotifications) prefs.getBoolean(LEGACY_NOTIFICATIONS, true) else null
            )
        }
    } catch (_: UsageException) {
        null // They stay in the file and are moved the next time the app starts.
    }

    suspend fun removeLegacySettings() = edit { prefs, editor ->
        editor.remove(LEGACY_INTERVAL).remove(LEGACY_NOTIFICATIONS)
        runCatching { prefs.all.keys }.getOrDefault(emptySet())
            .filter { it.endsWith("_resets_at") }
            .forEach(editor::remove)
    }

    private suspend fun ensureLoaded() {
        if (contents.value?.isRead == true) return
        try {
            access { }
        } catch (_: UsageException) {
            // The flows show nothing until a later access succeeds.
        }
    }

    private suspend fun <T> access(block: (SharedPreferences) -> T): T = withContext(io) {
        mutex.withLock {
            val prefs = try {
                prefs()
            } catch (e: Exception) {
                Log.e(TAG, "Secure storage is not available (${e.javaClass.simpleName})")
                if (contents.value == null) contents.value = Contents(isRead = false)
                throw UsageException(UsageError.Kind.STORAGE, e.javaClass.simpleName, e)
            }
            if (contents.value?.isRead != true) publish(prefs)
            block(prefs)
        }
    }

    private suspend fun edit(block: (SharedPreferences, SharedPreferences.Editor) -> Unit) = withContext(io) {
        mutex.withLock {
            val written = try {
                val prefs = prefs()
                val editor = prefs.edit()
                block(prefs, editor)
                editor.commit().also { publish(prefs) }
            } catch (e: Exception) {
                throw UsageException(UsageError.Kind.STORAGE, e.javaClass.simpleName, e)
            }
            if (!written) throw UsageException(UsageError.Kind.STORAGE_FULL)
        }
    }

    private fun prefs(): SharedPreferences = opened ?: openPrefs().also { opened = it }

    private fun publish(prefs: SharedPreferences) {
        contents.value = Contents(isRead = true, readLogins(prefs), prefs.text(DESKTOP_URL))
    }

    private fun readLogins(prefs: SharedPreferences): Map<AiService, LoginInfo> = buildMap {
        for (service in AiService.entries) {
            val info = when (val credential = read(prefs, service)) {
                null -> continue
                is Credential.Claude ->
                    LoginInfo(ownedByPhone = credential.ownedByPhone, hasRefreshToken = credential.refreshToken != null)
                is Credential.Codex ->
                    LoginInfo(ownedByPhone = credential.ownedByPhone, hasRefreshToken = credential.refreshToken != null)
                is Credential.Gemini -> LoginInfo(hasRefreshToken = true)
                is Credential.ApiKey -> LoginInfo(region = credential.region)
            }
            put(service, info)
        }
    }

    private fun SharedPreferences.Editor.removeCredential(service: AiService) =
        KEY_SUFFIXES.forEach { remove("${service.name}_$it") }

    /** A value that cannot be decrypted counts as missing. */
    private fun SharedPreferences.text(key: String): String? =
        runCatching { getString(key, null) }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun SharedPreferences.time(key: String, toInstant: (Long) -> Instant): Instant? =
        runCatching { getLong(key, -1) }.getOrNull()?.takeIf { it > 0 }?.let(toInstant)

    private fun SharedPreferences.flag(key: String): Boolean =
        runCatching { getBoolean(key, false) }.getOrDefault(false)

    /** Starts clean, so nothing of a previous login (an old expiry, say) is mixed into this one. */
    private fun overwrite(editor: SharedPreferences.Editor, service: AiService, credential: Credential) {
        editor.removeCredential(service)
        write(editor, service.name, credential)
    }

    private fun write(editor: SharedPreferences.Editor, name: String, credential: Credential) {
        when (credential) {
            is Credential.Claude -> with(credential) {
                editor.putString("${name}_access_token", accessToken)
                refreshToken?.let { editor.putString("${name}_refresh_token", it) }
                expiresAt?.let { editor.putLong("${name}_expires_at", it.epochSecond) }
                scopes?.let { editor.putString("${name}_scopes", it) }
                plan?.let { editor.putString("${name}_plan", it) }
                editor.putBoolean("${name}_owned_by_phone", ownedByPhone)
            }
            is Credential.Codex -> with(credential) {
                editor.putString("${name}_access_token", accessToken)
                refreshToken?.let { editor.putString("${name}_refresh_token", it) }
                accountId?.let { editor.putString("${name}_account_id", it) }
                refreshedAt?.let { editor.putLong("${name}_refreshed_at", it.epochSecond) }
                editor.putBoolean("${name}_owned_by_phone", ownedByPhone)
            }
            is Credential.Gemini -> with(credential) {
                editor.putString("${name}_access_token", accessToken)
                editor.putString("${name}_refresh_token", refreshToken)
                expiresAt?.let { editor.putLong("${name}_expires_at_ms", it.toEpochMilli()) }
                editor.putString("${name}_oauth_client_id", clientId)
                editor.putString("${name}_oauth_client_secret", clientSecret)
                idToken?.let { editor.putString("${name}_id_token", it) }
            }
            is Credential.ApiKey -> with(credential) {
                editor.putString("${name}_access_token", key)
                region?.let { editor.putString("${name}_region", it.name) }
            }
        }
    }

    private fun read(prefs: SharedPreferences, service: AiService): Credential? {
        val name = service.name
        val accessToken = prefs.text("${name}_access_token") ?: return null
        val refreshToken = prefs.text("${name}_refresh_token")
        return when (service.login) {
            LoginKind.CLAUDE_OAUTH -> Credential.Claude(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAt = prefs.time("${name}_expires_at", Instant::ofEpochSecond),
                scopes = prefs.text("${name}_scopes"),
                plan = prefs.text("${name}_plan"),
                ownedByPhone = prefs.flag("${name}_owned_by_phone")
            )
            LoginKind.CODEX_OAUTH -> Credential.Codex(
                accessToken = accessToken,
                refreshToken = refreshToken,
                accountId = prefs.text("${name}_account_id"),
                refreshedAt = prefs.time("${name}_refreshed_at", Instant::ofEpochSecond),
                ownedByPhone = prefs.flag("${name}_owned_by_phone")
            )
            LoginKind.GEMINI_OAUTH -> Credential.Gemini(
                accessToken = accessToken,
                refreshToken = refreshToken ?: return null,
                expiresAt = prefs.time("${name}_expires_at_ms", Instant::ofEpochMilli),
                clientId = prefs.text("${name}_oauth_client_id") ?: return null,
                clientSecret = prefs.text("${name}_oauth_client_secret") ?: return null,
                idToken = prefs.text("${name}_id_token")
            )
            LoginKind.API_KEY -> Credential.ApiKey(
                key = accessToken,
                region = prefs.text("${name}_region")?.let { stored -> Region.entries.firstOrNull { it.name == stored } }
            )
        }
    }

    class LegacySettings(val refreshIntervalMinutes: Long?, val notificationsEnabled: Boolean?)

    companion object {
        private const val FILE = "codexbar_secure_prefs"
        private const val DESKTOP_URL = "desktop_url"
        private const val DESKTOP_TOKEN = "desktop_token"
        private const val LEGACY_INTERVAL = "refresh_interval_minutes"
        private const val LEGACY_NOTIFICATIONS = "notifications_enabled"
        private const val TAG = "CredentialStore"
        private const val CIPHER = "AES/GCM/NoPadding"
        private val KEY_SUFFIXES = listOf(
            "access_token", "refresh_token", "expires_at", "expires_at_ms", "refreshed_at", "scopes", "plan",
            "rate_limit_tier", "account_id", "owned_by_phone", "oauth_client_id", "oauth_client_secret",
            "id_token", "region"
        )

        fun openEncrypted(context: Context): SharedPreferences = openOrReset(
            open = { create(context) },
            isKeystoreWorking = ::isKeystoreWorking,
            reset = { discard(context) }
        )

        fun discard(context: Context) {
            context.deleteSharedPreferences(FILE)
            runCatching { keystore().deleteEntry(MasterKeys.AES256_GCM_SPEC.keystoreAlias) }
        }

        /**
         * A backup restored on another phone, or a lost key, leaves a file nobody can read any more. It is
         * replaced by an empty one, so that the app still starts. But the keystore also fails now and
         * then, for example right after a restart, and then the logins are still good. The libraries
         * report both in the same way, so the file is given up only while the keystore proves to work.
         */
        internal fun openOrReset(
            open: () -> SharedPreferences,
            isKeystoreWorking: () -> Boolean,
            reset: () -> Unit
        ): SharedPreferences {
            val problem = runCatching { return open() }.exceptionOrNull()!!
            if (!isKeystoreWorking()) throw problem
            // It may have recovered only just now.
            runCatching { return open() }
            Log.w(TAG, "Credentials cannot be decrypted and were reset (${problem.javaClass.simpleName})")
            reset()
            return open()
        }

        /** Encrypts and decrypts something with the key that protects the file. */
        private fun isKeystoreWorking(): Boolean = try {
            val key = keystore().getKey(MasterKeys.AES256_GCM_SPEC.keystoreAlias, null)
            val probe = byteArrayOf(1, 2, 3)
            val encryption = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
            val encrypted = encryption.doFinal(probe)
            val decryption = Cipher.getInstance(CIPHER)
                .apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encryption.iv)) }
            decryption.doFinal(encrypted).contentEquals(probe)
        } catch (_: KeyPermanentlyInvalidatedException) {
            true // An answer, too: this key will never open anything again.
        } catch (_: Exception) {
            false
        }

        private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        private fun create(context: Context): SharedPreferences = EncryptedSharedPreferences.create(
            FILE,
            MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
            context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }
}
