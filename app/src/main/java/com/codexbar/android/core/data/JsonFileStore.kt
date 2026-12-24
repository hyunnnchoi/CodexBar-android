package com.codexbar.android.core.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

/** Stores one document as JSON in a DataStore. */
class JsonFileSerializer<T>(
    private val serializer: KSerializer<T>,
    override val defaultValue: T
) : Serializer<T> {

    override suspend fun readFrom(input: InputStream): T = try {
        json.decodeFromString(serializer, input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Unreadable JSON", e)
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("Unreadable JSON", e)
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(json.encodeToString(serializer, t).encodeToByteArray())
    }

    private companion object {
        // Tolerates files written by newer and older versions of the app.
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
