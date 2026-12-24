package com.codexbar.android.core.widget

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.test.core.app.ApplicationProvider
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.testing.SampleData
import com.codexbar.android.ui.format.errorText
import com.codexbar.android.ui.format.resetAtText
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class QuotaWidgetTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun render(name: String, snapshot: UsageSnapshot, size: DpSize): List<String> {
        val views = runBlocking {
            GlanceRemoteViews().compose(context, size) {
                GlanceTheme { WidgetContent(snapshot, snapshot.providers, SampleData.now) }
            }
        }.remoteViews
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val density = context.resources.displayMetrics.density
        // Lists stay empty in any other kind of parent.
        val frame = AppWidgetHostView(activity)
        activity.setContentView(
            frame, ViewGroup.LayoutParams((size.width.value * density).toInt(), (size.height.value * density).toInt())
        )
        frame.addView(views.apply(activity, frame))
        shadowOf(Looper.getMainLooper()).idle()
        frame.captureRoboImage("build/outputs/roborazzi/$name.png")
        return texts(frame)
    }

    private fun texts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> view.children.flatMap { texts(it) }.toList()
        else -> emptyList()
    }

    @Test
    fun `large widget shows every window and reset`() {
        val texts = render("widget-large", SampleData.phone, DpSize(320.dp, 420.dp))
        assertTrue(texts.toString(), texts.containsAll(listOf("Claude", "72% left", "39% left", "7% left", "Session · ${context.resources.resetAtText(SampleData.claude.windows[0], SampleData.now)}")))
    }

    @Test
    @Config(qualifiers = "+night")
    fun `large widget dark`() {
        render("widget-large-dark", SampleData.desktop, DpSize(320.dp, 420.dp))
    }

    @Test
    fun `small widget shows one line per service`() {
        val texts = render("widget-small", SampleData.phone, DpSize(250.dp, 110.dp))
        assertTrue(texts.toString(), texts.containsAll(listOf("Claude", "7% left")))
        assertFalse(texts.toString(), "72% left" in texts)
    }

    @Test
    fun `widget without services says what to do`() {
        val texts = render("widget-empty", UsageSnapshot(), DpSize(250.dp, 110.dp))
        assertTrue(texts.toString(), texts.any { it == context.getString(R.string.widget_empty) })
    }

    @Test
    fun `a widget without readings names the problem instead of asking for a login`() {
        val failed = UsageSnapshot(UsageSource.DESKTOP, attemptedAt = SampleData.now, sourceError = UsageError(Kind.TAILSCALE_OFF))
        val texts = render("widget-error", failed, DpSize(250.dp, 110.dp))
        assertEquals(1, texts.count { it == context.resources.errorText(failed.sourceError!!) })
        assertFalse(texts.toString(), context.getString(R.string.widget_empty) in texts)

        val answered = render("widget-nothing", failed.copy(sourceError = null), DpSize(250.dp, 110.dp))
        assertTrue(answered.toString(), context.getString(R.string.empty_desktop_text) in answered)
    }

    @Test
    fun `an answer without a limit is not called missing`() {
        val copilot = ProviderUsage("copilot", "Copilot", fetchedAt = SampleData.now)
        val texts = render("widget-no-limit", UsageSnapshot(providers = listOf(copilot)), DpSize(320.dp, 420.dp))
        assertTrue(texts.toString(), context.getString(R.string.no_limit_reported) in texts)
    }

    @Test
    fun `selections of earlier releases still apply`() {
        context.getSharedPreferences("codexbar_widget_prefs", Context.MODE_PRIVATE).edit()
            .putStringSet("widget_7_services", setOf("CLAUDE", "CODEX")).commit()
        val selection = WidgetSelection(context)

        assertEquals(setOf("claude", "codex"), selection.get(7))
        assertEquals(listOf("claude", "codex"), SampleData.phone.providers.selected(selection.get(7)).map { it.id })
        assertEquals(null, selection.get(8))
        assertEquals(5, SampleData.phone.providers.selected(null).size)
        selection.set(7, null)
        assertEquals(null, selection.get(7))
        assertEquals(1, selection.revision.value)
    }
}
