package com.codexbar.android.core.data

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.security.EncryptedCredentialStore
import kotlinx.serialization.Serializable

@Serializable
data class AppSettings(
    val source: UsageSource = UsageSource.PHONE,
    /** Minutes between background refreshes; 0 refreshes only on request. */
    val refreshIntervalMinutes: Int = 30,
    val statusNotification: Boolean = true,
    /** Tell when a limit that was nearly used up becomes available again. */
    val resetAlerts: Boolean = true,
    /** Tell when a limit reaches 80 % and 100 %. */
    val lowQuotaAlerts: Boolean = true,
    /** The app has asked for permission to show notifications by itself, which it does only once. */
    val askedForNotifications: Boolean = false
) {
    companion object {
        val REFRESH_INTERVALS = listOf(15, 30, 60, 120, 0)
    }
}

typealias SettingsStore = DataStore<AppSettings>

/** Moves the two settings earlier releases kept in the encrypted file. */
class LegacySettingsMigration(private val credentials: EncryptedCredentialStore) : DataMigration<AppSettings> {

    override suspend fun shouldMigrate(currentData: AppSettings): Boolean =
        credentials.legacySettings() != null

    override suspend fun migrate(currentData: AppSettings): AppSettings {
        val legacy = credentials.legacySettings() ?: return currentData
        // The old file cannot always be read at the first start. What was changed since is more recent.
        val interval = legacy.refreshIntervalMinutes?.toInt()?.coerceIn(0, 24 * 60)
            ?.takeIf { currentData.refreshIntervalMinutes == AppSettings().refreshIntervalMinutes }
        // One switch used to stand for all of them, and all of them are on by default.
        val mayNotify = legacy.notificationsEnabled ?: true
        return currentData.copy(
            refreshIntervalMinutes = interval ?: currentData.refreshIntervalMinutes,
            statusNotification = currentData.statusNotification && mayNotify,
            resetAlerts = currentData.resetAlerts && mayNotify,
            lowQuotaAlerts = currentData.lowQuotaAlerts && mayNotify
        )
    }

    override suspend fun cleanUp() = credentials.removeLegacySettings()
}
