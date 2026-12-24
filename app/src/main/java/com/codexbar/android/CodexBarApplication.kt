package com.codexbar.android

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.codexbar.android.core.surface.AppStartup
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * WorkManager asks for its configuration on first use. That must not happen before `onCreate`, where
 * Hilt provides the factory, so the manifest removes WorkManager's own startup initializer. Without
 * the factory no worker of this app can be created.
 */
@HiltAndroidApp
class CodexBarApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var startup: AppStartup

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        startup.run()
    }
}
