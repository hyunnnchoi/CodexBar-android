@file:UseSerializers(InstantSerializer::class)

package com.codexbar.android.core.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import java.io.IOException
import java.time.Instant

/**
 * Why a reading could not be taken. Stored with the snapshot; the UI turns [kind] into text.
 * [detail] is a message from the service, or a status such as "HTTP 500". It never holds a credential.
 */
@Serializable
data class UsageError(
    val kind: Kind,
    val detail: String? = null,
    /** Do not ask again before this time. */
    val retryAt: Instant? = null
) {
    @Serializable
    enum class Kind {
        /** No connection, DNS failure or timeout. */
        NETWORK,

        /** The service refused the credential; only the user can fix it. */
        SIGN_IN,

        /** The access token expired, and the login is shared with a computer, so it must not be renewed here. */
        SHARED_LOGIN_EXPIRED,

        /** The credential works but lacks permission to read usage. */
        MISSING_PERMISSION,
        RATE_LIMITED,

        /** The service has a problem of its own (HTTP 5xx). */
        SERVER,

        /** The service answered with something this app does not understand. */
        UNEXPECTED_RESPONSE,

        /** The account has no plan that reports usage. */
        NO_PLAN,

        /** Google ended Gemini CLI quota for this kind of account. */
        GEMINI_ENDED,

        /** The desktop reported this error for one service. */
        REPORTED,

        /** The encrypted store of this phone cannot be opened or written. */
        STORAGE,

        /** The phone has no room left to write a file. */
        STORAGE_FULL,

        DESKTOP_NOT_CONFIGURED,
        DESKTOP_UNREACHABLE,
        TAILSCALE_OFF,
        DESKTOP_UNAUTHORIZED,
        DESKTOP_HOST_REJECTED,

        /** Wrong path, or a CodexBar too old to serve snapshots. */
        DESKTOP_NOT_FOUND,

        /** The name is unknown, or the address does not lead into the tailnet. */
        DESKTOP_WRONG_ADDRESS,

        /** No usable HTTPS at an https:// address. */
        DESKTOP_NO_HTTPS
    }

    /** Trying again later can help without the user doing anything. */
    val isTransient: Boolean
        get() = when (kind) {
            Kind.NETWORK, Kind.SERVER, Kind.RATE_LIMITED, Kind.DESKTOP_UNREACHABLE, Kind.TAILSCALE_OFF -> true
            else -> false
        }
}

class UsageException(val error: UsageError, cause: Throwable? = null) :
    IOException("${error.kind}${error.detail?.let { ": $it" } ?: ""}", cause) {
    constructor(kind: UsageError.Kind, detail: String? = null, cause: Throwable? = null) :
        this(UsageError(kind, detail), cause)
}
