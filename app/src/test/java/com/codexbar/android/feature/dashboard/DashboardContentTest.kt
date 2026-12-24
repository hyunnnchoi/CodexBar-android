package com.codexbar.android.feature.dashboard

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.feature.dashboard.DashboardUiState.Content
import com.codexbar.android.testing.SampleData
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardContentTest {

    private val phone = UsageSource.PHONE
    private val computer = UsageSource.DESKTOP
    private val services = setOf(AiService.CLAUDE)

    @Test
    fun `asks for a setup only when nothing is stored for the source in use`() {
        assertEquals(Content.NotSetUp, DashboardViewModel.contentOf(phone, emptySet(), "my-mac", UsageSnapshot()))
        assertEquals(Content.NotSetUp, DashboardViewModel.contentOf(computer, services, null, UsageSnapshot()))
        // The snapshot still belongs to the other source until the first refresh is done.
        assertEquals(Content.Loading, DashboardViewModel.contentOf(computer, services, "my-mac", SampleData.phone))
        assertEquals(
            Content.Usage(SampleData.phone), DashboardViewModel.contentOf(phone, services, null, SampleData.phone)
        )
    }

    @Test
    fun `logins that cannot be read are not taken for missing ones`() {
        assertEquals(Content.Usage(SampleData.phone), DashboardViewModel.contentOf(phone, null, null, SampleData.phone))
        assertEquals(Content.Usage(SampleData.desktop), DashboardViewModel.contentOf(computer, null, null, SampleData.desktop))
        assertEquals(Content.Loading, DashboardViewModel.contentOf(phone, null, null, UsageSnapshot()))
    }
}
