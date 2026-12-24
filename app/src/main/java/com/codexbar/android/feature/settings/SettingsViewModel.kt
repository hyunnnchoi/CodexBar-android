package com.codexbar.android.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.data.SettingsStore
import com.codexbar.android.core.data.desktop.DesktopAddress
import com.codexbar.android.core.data.desktop.DesktopClient
import com.codexbar.android.core.data.toUsageError
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Credential
import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.refresh.QuotaRefresher
import com.codexbar.android.core.refresh.RefreshTrigger
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.core.security.CredentialStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val credentials: CredentialStore,
    private val desktop: DesktopClient,
    private val refresher: QuotaRefresher,
    snapshots: SnapshotStore
) : ViewModel() {

    /** What was typed stays in memory: saved instance state would write it to disk unencrypted. */
    private data class Local(
        /** Set while the user looks at a source that is not active. */
        val shownSource: UsageSource? = null,
        /** Null until the user edits the address of the connected computer. */
        val address: String? = null,
        val token: String = "",
        val desktopCheck: DesktopCheck = DesktopCheck.Idle,
        val drafts: Map<AiService, CredentialDraft> = emptyMap(),
        val checks: Map<AiService, ServiceCheck> = emptyMap(),
        val deleteError: UsageError? = null
    )

    private val local = MutableStateFlow(Local())

    /** At most one at a time: what the user asks for later replaces what is still being checked. */
    private var desktopAction: Job? = null

    val uiState: StateFlow<SettingsUiState> = combine(
        settings.data, credentials.logins, credentials.desktopUrl, snapshots.data, local
    ) { current, logins, desktopUrl, snapshot, local ->
        val address = local.address ?: desktopUrl.orEmpty()
        SettingsUiState(
            settings = current,
            shownSource = local.shownSource ?: current.source,
            desktop = DesktopForm(
                connectedUrl = desktopUrl,
                address = address,
                token = local.token,
                keepsToken = desktopUrl != null && DesktopAddress.isSameServer(desktopUrl, address),
                check = local.desktopCheck
            ),
            services = AiService.entries.map { service ->
                ServiceItem(
                    service = service,
                    login = logins?.get(service),
                    error = snapshot.takeIf { it.source == UsageSource.PHONE }?.provider(service.id)?.error,
                    draft = local.drafts[service] ?: CredentialDraft(),
                    check = local.checks[service] ?: ServiceCheck.Idle
                )
            },
            deleteError = local.deleteError
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    /** Switches at once when the source is ready to use, otherwise only shows how to set it up. */
    fun showSource(source: UsageSource) {
        local.update { it.copy(shownSource = source, desktopCheck = DesktopCheck.Idle) }
        launchDesktopAction {
            if (source == UsageSource.PHONE || credentials.loadDesktop() != null) activate(source)
        }
    }

    fun editDesktop(address: String? = null, token: String? = null) = local.update {
        it.copy(address = address ?: it.address, token = token ?: it.token)
    }

    fun connectDesktop() {
        launchDesktopAction {
            val saved = credentials.loadDesktop()
            val address = (local.value.address ?: saved?.url.orEmpty()).trim()
            when (DesktopAddress.parse(address)) {
                is DesktopAddress.Valid -> Unit
                DesktopAddress.Malformed -> return@launchDesktopAction showDesktopCheck(DesktopCheck.BadAddress.MALFORMED)
                DesktopAddress.PointsToPhone ->
                    return@launchDesktopAction showDesktopCheck(DesktopCheck.BadAddress.POINTS_TO_PHONE)
                DesktopAddress.NotEncrypted ->
                    return@launchDesktopAction showDesktopCheck(DesktopCheck.BadAddress.NOT_ENCRYPTED)
            }
            // The saved token goes only to the computer it was entered for.
            val isSameServer = saved != null && DesktopAddress.isSameServer(saved.url, address)
            val token = local.value.token.filterNot { it.isWhitespace() }.ifEmpty { saved?.token.takeIf { isSameServer } }
                ?: return@launchDesktopAction showDesktopCheck(DesktopCheck.TokenMissing)

            showDesktopCheck(DesktopCheck.Running)
            val connection = DesktopConnection(address, token)
            val snapshot = desktop.check(connection)
            credentials.saveDesktop(connection)
            if (!isSameServer) refresher.forgetComputer()
            local.update {
                it.copy(
                    address = null, token = "",
                    desktopCheck = DesktopCheck.Connected(snapshot.codexBarVersion, snapshot.providers.size)
                )
            }
            activate(UsageSource.DESKTOP, reconnected = true)
        }
    }

    fun disconnectDesktop() {
        launchDesktopAction {
            credentials.deleteDesktop()
            local.update { it.copy(address = null, token = "", desktopCheck = DesktopCheck.Idle) }
            activate(UsageSource.PHONE)
        }
    }

    private fun launchDesktopAction(action: suspend () -> Unit) {
        desktopAction?.cancel()
        desktopAction = viewModelScope.launch {
            try {
                action()
            } catch (e: IOException) {
                showDesktopCheck(DesktopCheck.Failed(e.toUsageError()))
            }
        }
    }

    fun editDraft(service: AiService, change: (CredentialDraft) -> CredentialDraft) = local.update {
        it.copy(
            drafts = it.drafts + (service to change(it.drafts[service] ?: CredentialDraft())),
            checks = it.checks - service
        )
    }

    fun discardDraft(service: AiService) = local.update {
        it.copy(drafts = it.drafts - service, checks = it.checks - service)
    }

    fun saveService(service: AiService) {
        viewModelScope.launch {
            showCheck(service, ServiceCheck.Running)
            val result = try {
                check(service, local.value.drafts[service] ?: CredentialDraft())
            } catch (e: IOException) {
                ServiceCheck.Refused(e.toUsageError())
            }
            local.update {
                it.copy(
                    checks = it.checks + (service to result),
                    // Once stored, the secret has no business staying in the form.
                    drafts = if (result == ServiceCheck.Works || result is ServiceCheck.Unchecked) it.drafts - service else it.drafts
                )
            }
        }
    }

    private suspend fun check(service: AiService, draft: CredentialDraft): ServiceCheck {
        val stored = credentials.load(service)
        val credential = when (val input = parseDraft(service, draft.withDefaultsOf(stored))) {
            is ParsedInput.Ready -> input.credential
            ParsedInput.UnusableJson -> return ServiceCheck.JsonUnusable
            ParsedInput.Missing -> stored?.takeIf { !draft.has(InputField.SECRET) }?.changedBy(draft)
                ?: return ServiceCheck.InputMissing
        }
        if (credential.lacksRefreshToken) return ServiceCheck.InputMissing
        val error = refresher.checkAndSave(service, credential)
        return when {
            error == null -> ServiceCheck.Works
            error.isTransient -> ServiceCheck.Unchecked(error)
            else -> ServiceCheck.Refused(error)
        }
    }

    fun removeService(service: AiService) {
        viewModelScope.launch {
            try {
                refresher.remove(service)
                discardDraft(service)
            } catch (e: IOException) {
                showCheck(service, ServiceCheck.Refused(e.toUsageError()))
            }
        }
    }

    fun update(change: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            try {
                settings.updateData { change(it) }
            } catch (_: IOException) {
                // The phone's storage is full. The switch stays where it was.
            }
        }
    }

    /** Nothing could be shown while Android blocked notifications. */
    fun onNotificationsAllowed() {
        viewModelScope.launch { refresher.republish() }
    }

    fun deleteAllLogins() {
        desktopAction?.cancel()
        viewModelScope.launch {
            try {
                refresher.deleteAll()
                local.value = Local()
            } catch (e: IOException) {
                local.value = Local(deleteError = e.toUsageError())
            }
        }
    }

    private suspend fun activate(source: UsageSource, reconnected: Boolean = false) {
        val changed = settings.data.first().source != source
        settings.updateData { it.copy(source = source) }
        local.update { it.copy(shownSource = null) }
        if (changed || reconnected) refresher.refresh(RefreshTrigger.CHANGED)
    }

    private fun showDesktopCheck(check: DesktopCheck) = local.update { it.copy(desktopCheck = check) }

    private fun showCheck(service: AiService, check: ServiceCheck) =
        local.update { it.copy(checks = it.checks + (service to check)) }
}

/** What the user did not touch stays as it is stored. */
private fun CredentialDraft.withDefaultsOf(stored: Credential?): CredentialDraft = copy(
    region = region ?: (stored as? Credential.ApiKey)?.region,
    ownedByPhone = ownedByPhone ?: when (stored) {
        is Credential.Claude -> stored.ownedByPhone
        is Credential.Codex -> stored.ownedByPhone
        else -> null
    }
)

/** Meant to be renewed by the phone, but without the means to do so. */
private val Credential.lacksRefreshToken: Boolean
    get() = when (this) {
        is Credential.Claude -> ownedByPhone && refreshToken.isNullOrBlank()
        is Credential.Codex -> ownedByPhone && refreshToken.isNullOrBlank()
        else -> false
    }

/** The stored login with only its options changed. */
private fun Credential.changedBy(draft: CredentialDraft): Credential = when (this) {
    is Credential.Claude -> copy(
        refreshToken = draft.token(InputField.REFRESH_TOKEN) ?: refreshToken,
        ownedByPhone = draft.ownedByPhone ?: ownedByPhone
    )
    is Credential.Codex -> copy(
        refreshToken = draft.token(InputField.REFRESH_TOKEN) ?: refreshToken,
        ownedByPhone = draft.ownedByPhone ?: ownedByPhone
    )
    is Credential.ApiKey -> copy(region = draft.region ?: region)
    is Credential.Gemini -> this
}
