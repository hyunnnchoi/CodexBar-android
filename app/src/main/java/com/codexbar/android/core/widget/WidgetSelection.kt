package com.codexbar.android.core.widget

import android.content.Context
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.ProviderUsage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** Which services each home screen widget shows. */
@Singleton
class WidgetSelection @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("codexbar_widget_prefs", Context.MODE_PRIVATE)
    private val _revision = MutableStateFlow(0)

    /** Changes with every selection, so that a widget already on screen can follow. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** Provider ids, or null for "all services". */
    fun get(appWidgetId: Int): Set<String>? =
        prefs.getStringSet(key(appWidgetId), null)
            // Earlier releases stored enum names such as "CLAUDE".
            ?.map { stored -> AiService.entries.firstOrNull { it.name == stored }?.id ?: stored }
            ?.toSet()

    fun set(appWidgetId: Int, providerIds: Set<String>?) {
        prefs.edit().apply {
            if (providerIds == null) remove(key(appWidgetId)) else putStringSet(key(appWidgetId), providerIds)
        }.apply()
        _revision.update { it + 1 }
    }

    fun remove(appWidgetIds: IntArray) {
        prefs.edit().apply { appWidgetIds.forEach { remove(key(it)) } }.apply()
    }

    private fun key(appWidgetId: Int) = "widget_${appWidgetId}_services"
}

internal fun List<ProviderUsage>.selected(ids: Set<String>?): List<ProviderUsage> =
    if (ids == null) this else filter { it.id in ids }
