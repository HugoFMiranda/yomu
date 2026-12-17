package eu.kanade.tachiyomi.data.database.models

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import timber.log.Timber

/** Encoding of the metadata columns, where null stands for metadata with nothing set. */
internal object MetadataJson {

    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun <T> encode(serializer: KSerializer<T>, value: T, default: T): String? {
        return if (value == default) null else json.encodeToString(serializer, value)
    }

    fun <T> decode(serializer: KSerializer<T>, value: String?, default: T): T {
        if (value.isNullOrEmpty()) return default
        return try {
            json.decodeFromString(serializer, value)
        } catch (e: SerializationException) {
            // The next update from the source writes it again
            Timber.e(e, "Failed to read stored metadata")
            default
        }
    }
}
