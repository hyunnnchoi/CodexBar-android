package com.codexbar.android.core.network

import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Small JSON-over-HTTP helper. Every service has its own loosely specified payload, so bodies stay untyped. */
class HttpJson(
    private val client: OkHttpClient,
    private val clock: Clock
) {
    /** Giving up on a token renewal too early loses the login: the old token is spent, the new one never arrives. */
    private val patientClient = client.newBuilder()
        .readTimeout(Duration.ofSeconds(60))
        .callTimeout(Duration.ofSeconds(90))
        .build()

    suspend fun get(url: String, headers: Map<String, String>): JsonResponse =
        send(Request.Builder().url(url).get(), headers)

    suspend fun postJson(url: String, headers: Map<String, String>, body: JsonElement): JsonResponse =
        send(Request.Builder().url(url).post(body.toString().toRequestBody(JSON)), headers)

    suspend fun renewToken(url: String, fields: Map<String, String>): JsonResponse {
        val form = FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) } }.build()
        return send(Request.Builder().url(url).post(form), emptyMap(), patientClient)
    }

    suspend fun renewToken(url: String, body: JsonElement): JsonResponse =
        send(Request.Builder().url(url).post(body.toString().toRequestBody(JSON)), emptyMap(), patientClient)

    private suspend fun send(
        builder: Request.Builder,
        headers: Map<String, String>,
        client: OkHttpClient = this.client
    ): JsonResponse {
        val request = try {
            builder.header("Accept", "application/json")
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()
        } catch (e: IllegalArgumentException) {
            // OkHttp rejects header values with characters such as line breaks or "…", which can
            // only come from a mangled key. Its message quotes the value, so it is not passed on.
            throw UsageException(Kind.SIGN_IN, "The key contains characters that are not allowed")
        }
        return client.newCall(request).await { response ->
            JsonResponse(
                code = response.code,
                headers = response.headers,
                text = response.peekBody(MAX_BODY_BYTES).string(),
                receivedAt = clock.instant()
            )
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        const val MAX_BODY_BYTES = 4L * 1024 * 1024
    }
}

class JsonResponse(
    val code: Int,
    val headers: Headers,
    val text: String,
    private val receivedAt: Instant
) {
    val isSuccessful: Boolean get() = code in 200..299

    /** The body as an object, or null when it is not one. */
    val jsonOrNull: JsonObject? by lazy { parseJsonOrNull(text) as? JsonObject }

    /** The body of a successful response, or the matching [UsageException]. */
    fun requireObject(): JsonObject {
        requireSuccess()
        return jsonOrNull ?: throw UsageException(Kind.UNEXPECTED_RESPONSE, "Response is not a JSON object")
    }

    fun requireSuccess() {
        if (!isSuccessful) throw failure()
    }

    /** The usual meaning of HTTP errors. Services that deviate check [code] themselves first. */
    fun failure(): UsageException = when (code) {
        401, 403 -> UsageException(Kind.SIGN_IN, "HTTP $code")
        429 -> UsageException(UsageError(Kind.RATE_LIMITED, "HTTP 429", retryAt()))
        in 500..599 -> UsageException(Kind.SERVER, "HTTP $code")
        else -> UsageException(Kind.UNEXPECTED_RESPONSE, "HTTP $code")
    }

    /** Honours Retry-After (seconds or a date) and falls back to a few minutes. */
    fun retryAt(): Instant {
        val value = headers["Retry-After"]?.trim()
        val asked = value?.toLongOrNull()?.let { receivedAt.plusSeconds(it.coerceIn(0, MAX_WAIT.seconds)) }
            ?: value?.let {
                runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            }
        return asked?.takeIf { it.isAfter(receivedAt) }
            ?.coerceAtMost(receivedAt.plus(MAX_WAIT))
            ?: receivedAt.plus(DEFAULT_WAIT)
    }

    private companion object {
        val DEFAULT_WAIT: Duration = Duration.ofMinutes(5)
        val MAX_WAIT: Duration = Duration.ofHours(6)
    }
}

/** Runs the call without blocking a thread; cancelling the coroutine cancels the request. */
suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching { response.use(read) }
            if (!continuation.isActive) return
            result.fold(continuation::resume, continuation::resumeWithException)
        }
    })
}
