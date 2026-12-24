package com.codexbar.android.feature.settings

import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.security.LoginInfo

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    /** The source being looked at. Differs from the active one until a computer is connected. */
    val shownSource: UsageSource = UsageSource.PHONE,
    val desktop: DesktopForm = DesktopForm(),
    val services: List<ServiceItem> = emptyList(),
    val deleteError: UsageError? = null
) {
    /** Whether a key or token is in one of the text fields. */
    val holdsSecrets: Boolean
        get() = desktop.token.isNotEmpty() || services.any { item -> item.draft.fields.values.any { it.isNotEmpty() } }

    /** Whether the user has just connected something, so that there is usage to tell about. */
    val hasNewConnection: Boolean
        get() = desktop.check is DesktopCheck.Connected ||
            services.any { it.check == ServiceCheck.Works || it.check is ServiceCheck.Unchecked }
}

data class DesktopForm(
    /** Address of the connected computer. */
    val connectedUrl: String? = null,
    val address: String = connectedUrl.orEmpty(),
    val token: String = "",
    /** The typed address still means the connected computer, so the token may stay empty. */
    val keepsToken: Boolean = false,
    val check: DesktopCheck = DesktopCheck.Idle
)

data class ServiceItem(
    val service: AiService,
    /** Null when no login is stored. */
    val login: LoginInfo? = null,
    /** Set when the last refresh of a connected service failed. */
    val error: UsageError? = null,
    val draft: CredentialDraft = CredentialDraft(),
    val check: ServiceCheck = ServiceCheck.Idle
) {
    val isConnected: Boolean get() = login != null
    val region: Region? get() = draft.region ?: login?.region ?: service.regions.firstOrNull()
    val ownedByPhone: Boolean get() = draft.ownedByPhone ?: login?.ownedByPhone ?: false

    /** To renew a login the phone needs its refresh token. The JSON files contain it, a token pasted alone does not. */
    val needsRefreshToken: Boolean
        get() = ownedByPhone && when {
            draft.has(InputField.SECRET) -> !draft.isJson
            else -> login?.hasRefreshToken == false
        }

    /** A stored login can also be moved to another region or handed to the phone without entering it again. */
    val canSave: Boolean
        get() {
            val hasNewOptions = login != null &&
                (region != (login.region ?: service.regions.firstOrNull()) || ownedByPhone != login.ownedByPhone)
            return (draft.has(InputField.SECRET) || hasNewOptions) &&
                (!needsRefreshToken || draft.has(InputField.REFRESH_TOKEN))
        }
}

sealed interface ServiceCheck {
    data object Idle : ServiceCheck
    data object Running : ServiceCheck
    data object Works : ServiceCheck

    /** Stored, although the service could not be asked. */
    data class Unchecked(val error: UsageError) : ServiceCheck
    data class Refused(val error: UsageError) : ServiceCheck
    data object InputMissing : ServiceCheck
    data object JsonUnusable : ServiceCheck
}

sealed interface DesktopCheck {
    data object Idle : DesktopCheck
    data object Running : DesktopCheck
    data class Connected(val version: String?, val serviceCount: Int) : DesktopCheck
    data class Failed(val error: UsageError) : DesktopCheck
    enum class BadAddress : DesktopCheck { MALFORMED, POINTS_TO_PHONE, NOT_ENCRYPTED }
    data object TokenMissing : DesktopCheck
}
