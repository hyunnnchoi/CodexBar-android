package com.codexbar.android.core.data.desktop

import com.codexbar.android.core.domain.model.DesktopConnection
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.network.await
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.parseJsonOrNull
import com.codexbar.android.core.network.string
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Talks to `codexbar serve`, or the HTTP server built into the Mac app. */
class DesktopClient(
    private val client: OkHttpClient,
    private val tailnet: TailnetStatus,
    private val retryDelayMillis: Long = 4_000
) {
    /** @param forceRefresh make CodexBar measure again instead of answering from its cache. */
    suspend fun snapshot(connection: DesktopConnection, forceRefresh: Boolean): DesktopSnapshot =
        parseSnapshot(request(connection, if (forceRefresh) "refresh" to "1" else null))

    /** Checks address and token without making the computer measure anything. */
    suspend fun check(connection: DesktopConnection): DesktopSnapshot =
        parseSnapshot(request(connection, "detail" to "shell"))

    private suspend fun request(connection: DesktopConnection, query: Pair<String, String>?): JsonObject {
        val base = when (val address = DesktopAddress.parse(connection.url)) {
            is DesktopAddress.Valid -> address.snapshotUrl
            else -> throw UsageException(Kind.DESKTOP_NOT_CONFIGURED)
        }
        val url = base.newBuilder().apply { query?.let { addQueryParameter(it.first, it.second) } }.build()
        // Fail at once instead of waiting for a timeout that has only one likely cause.
        if (!url.isHttps && !tailnet.isConnected) throw UsageException(Kind.TAILSCALE_OFF)

        var hostHeader: String? = null
        var timeouts = 0
        while (true) {
            val answer = send(url, connection.token, hostHeader)
            when {
                answer.code == 200 -> return (parseJsonOrNull(answer.body) as? JsonObject)
                    ?.takeIf { it.number("schemaVersion") != null }
                    ?: throw UsageException(Kind.UNEXPECTED_RESPONSE, "Not a CodexBar snapshot")

                answer.code == 401 -> throw UsageException(Kind.DESKTOP_UNAUTHORIZED)

                // CodexBar accepts only the host names it knows. Behind `tailscale serve` it sees the
                // public name and refuses, although the request did arrive at the right server.
                answer.code == 403 && "forbidden host" in answer.body -> {
                    if (hostHeader != null) throw UsageException(Kind.DESKTOP_HOST_REJECTED)
                    hostHeader = "127.0.0.1"
                }

                answer.code == 404 -> throw UsageException(Kind.DESKTOP_NOT_FOUND)

                // The computer was still measuring. The next request is answered from its cache.
                answer.code == 504 && timeouts < MAX_TIMEOUT_RETRIES -> {
                    timeouts++
                    delay(retryDelayMillis)
                }

                answer.code >= 500 -> throw UsageException(Kind.SERVER, "HTTP ${answer.code}")
                else -> throw UsageException(Kind.UNEXPECTED_RESPONSE, "HTTP ${answer.code}")
            }
        }
    }

    private class Answer(val code: Int, val body: String)

    private suspend fun send(url: HttpUrl, token: String, host: String?): Answer {
        val request = try {
            Request.Builder().url(url)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $token")
                .apply { host?.let { header("Host", it) } }
                .build()
        } catch (_: IllegalArgumentException) {
            throw UsageException(Kind.DESKTOP_UNAUTHORIZED, "The token contains characters that are not allowed")
        }
        return try {
            client.newCall(request).await { Answer(it.code, it.peekBody(MAX_BODY_BYTES).string()) }
        } catch (e: UsageException) {
            throw e
        } catch (e: IOException) {
            val kind = when {
                // Checked only now, because a ts.net name can be open to the internet as well.
                DesktopAddress.isInTailnet(url.host) && !tailnet.isConnected -> Kind.TAILSCALE_OFF
                // Plain HTTP gets here only with Tailscale connected, so the phone is not simply offline.
                e is UnknownHostException && !url.isHttps -> Kind.DESKTOP_WRONG_ADDRESS
                e is SSLException -> Kind.DESKTOP_NO_HTTPS
                else -> Kind.DESKTOP_UNREACHABLE
            }
            throw UsageException(kind, e.javaClass.simpleName, e)
        }
    }

    private companion object {
        const val MAX_TIMEOUT_RETRIES = 2
        const val MAX_BODY_BYTES = 8L * 1024 * 1024
    }
}
