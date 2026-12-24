package com.codexbar.android.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/*
 * Lenient readers for payloads that are undocumented or change without notice. A missing field and a
 * field of the wrong type both read as null, so one odd entry never discards the rest of a response.
 */

fun parseJsonOrNull(text: String): JsonElement? =
    runCatching { Json.parseToJsonElement(text) }.getOrNull()

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.list(key: String): List<JsonElement>? = this[key] as? JsonArray

fun JsonObject.objects(key: String): List<JsonObject> = list(key).orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.primitive(key: String): JsonPrimitive? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }

/** A non-blank string. Numbers and booleans do not count. */
fun JsonObject.string(key: String): String? =
    primitive(key)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

/** A finite number, or a string holding one. Many services send amounts as strings. */
fun JsonObject.number(key: String): Double? =
    primitive(key)?.content?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }

fun JsonObject.boolean(key: String): Boolean? = when (primitive(key)?.content) {
    "true" -> true
    "false" -> false
    else -> null
}

/** A timestamp as ISO-8601 text, a plain date (midnight UTC), or epoch seconds or milliseconds. */
fun JsonObject.instant(key: String): Instant? {
    val value = primitive(key) ?: return null
    if (value.isString) parseInstant(value.content)?.let { return it }
    return epochToInstant(number(key))
}

fun epochToInstant(value: Double?): Instant? {
    if (value == null || value <= 0) return null
    val millis = if (value > 100_000_000_000) value else value * 1000
    return if (millis < 253_402_300_800_000) Instant.ofEpochMilli(millis.toLong()) else null
}

/**
 * Accepts `Z` and numeric offsets. `Instant.parse` cannot be used: before Android 14 it rejects the
 * `+00:00` form Claude sends, and the reset time silently disappears.
 */
fun parseInstant(text: String): Instant? {
    val trimmed = text.trim()
    return runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
        ?: runCatching { LocalDate.parse(trimmed).atStartOfDay(ZoneOffset.UTC).toInstant() }.getOrNull()
}

/** Percentage points (0–100) to the 0–1 fraction used throughout the app. */
fun percentToFraction(percent: Double?): Double? = percent?.let { (it / 100.0).coerceIn(0.0, 1.0) }

fun ratio(used: Double?, limit: Double?): Double? =
    if (used == null || limit == null || limit <= 0) null else (used / limit).coerceIn(0.0, 1.0)
