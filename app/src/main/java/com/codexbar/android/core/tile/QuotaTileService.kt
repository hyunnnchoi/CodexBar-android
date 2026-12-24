package com.codexbar.android.core.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.codexbar.android.MainActivity
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.ui.format.headline
import com.codexbar.android.ui.format.updatedAtText
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Clock
import javax.inject.Inject

@AndroidEntryPoint
class QuotaTileService : TileService() {

    @Inject
    lateinit var snapshots: SnapshotStore

    @Inject
    lateinit var clock: Clock

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listening: Job? = null

    override fun onStartListening() {
        listening?.cancel()
        listening = scope.launch { snapshots.data.collect(::show) }
    }

    override fun onStopListening() {
        listening?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = MainActivity.intent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // The overload taking an Intent throws from Android 14 on.
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    /** Shows the service closest to its limit. */
    private fun show(snapshot: UsageSnapshot) {
        val tile = qsTile ?: return
        val now = clock.instant()
        // Services that only report a balance have no limit to be close to.
        val provider = snapshot.tightest(now)?.first ?: snapshot.providers.firstOrNull { it.hasReading }
        val headline = provider?.let { resources.headline(it, now) }
        val text = when {
            headline != null -> listOfNotNull(
                "${provider.name} $headline",
                provider.fetchedAt.takeIf { snapshot.isBehind(provider) }?.let { resources.updatedAtText(it, now) }
            ).joinToString(" · ")
            snapshot.providers.isEmpty() && snapshot.sourceError == null -> getString(R.string.tile_setup)
            else -> getString(R.string.tile_no_data)
        }
        // Before Android 10 a tile has no second line.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.tile_label)
            tile.subtitle = text
        } else {
            tile.label = text
        }
        // Never STATE_UNAVAILABLE: the system ignores taps on such a tile.
        tile.state = if (headline != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.contentDescription = "${getString(R.string.tile_label)}, $text"
        tile.updateTile()
    }
}
