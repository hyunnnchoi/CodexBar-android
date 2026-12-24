package com.codexbar.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.codexbar.android.feature.dashboard.DashboardScreen
import com.codexbar.android.feature.settings.SettingsScreen
import com.codexbar.android.ui.theme.CodexBarTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            CodexBarTheme {
                val navController = rememberNavController()
                NavHost(navController, startDestination = DASHBOARD) {
                    composable(DASHBOARD) {
                        DashboardScreen(onOpenSettings = { navController.navigate(SETTINGS) { launchSingleTop = true } })
                    }
                    composable(SETTINGS) {
                        // Popping "up to" the dashboard is safe against a double tap, which would
                        // otherwise remove the dashboard as well and leave an empty screen.
                        SettingsScreen(onBack = { navController.popBackStack(DASHBOARD, inclusive = false) })
                    }
                }
            }
        }
    }

    companion object {
        private const val DASHBOARD = "dashboard"
        private const val SETTINGS = "settings"

        /** Opens the app, or brings it back as it was left. */
        fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
