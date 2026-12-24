package com.codexbar.android.di

import android.content.Context
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.data.JsonFileSerializer
import com.codexbar.android.core.data.LegacySettingsMigration
import com.codexbar.android.core.data.LocalStore
import com.codexbar.android.core.data.SettingsStore
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.refresh.SnapshotPublisher
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.core.security.CredentialStore
import com.codexbar.android.core.security.EncryptedCredentialStore
import com.codexbar.android.core.surface.SurfacePublisher
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.Clock
import javax.inject.Qualifier
import javax.inject.Singleton

/** A scope that lives as long as the process. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {

    @Binds
    abstract fun credentialStore(store: EncryptedCredentialStore): CredentialStore

    @Binds
    abstract fun snapshotPublisher(publisher: SurfacePublisher): SnapshotPublisher

    companion object {
        @Provides
        fun clock(): Clock = Clock.systemUTC()

        @Provides
        @Singleton
        @ApplicationScope
        fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Provides
        @Singleton
        fun encryptedCredentialStore(@ApplicationContext context: Context) =
            EncryptedCredentialStore(
                io = Dispatchers.IO,
                discardFile = { EncryptedCredentialStore.discard(context) },
                openPrefs = { EncryptedCredentialStore.openEncrypted(context) }
            )

        @Provides
        @Singleton
        fun settingsStore(
            @ApplicationContext context: Context,
            credentials: EncryptedCredentialStore
        ): SettingsStore = LocalStore(
            DataStoreFactory.create(
                serializer = JsonFileSerializer(AppSettings.serializer(), AppSettings()),
                corruptionHandler = ReplaceFileCorruptionHandler { AppSettings() },
                migrations = listOf(LegacySettingsMigration(credentials)),
                produceFile = { context.dataStoreFile("settings.json") }
            )
        )

        @Provides
        @Singleton
        fun snapshotStore(@ApplicationContext context: Context): SnapshotStore = LocalStore(
            DataStoreFactory.create(
                serializer = JsonFileSerializer(UsageSnapshot.serializer(), UsageSnapshot()),
                corruptionHandler = ReplaceFileCorruptionHandler { UsageSnapshot() },
                produceFile = { context.dataStoreFile("usage_snapshot.json") }
            )
        )
    }
}
