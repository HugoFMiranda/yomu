package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import timber.log.Timber

internal val EMPTY_JSON_BYTES = "{}".encodeToByteArray()

internal fun JsonObject.toByteArray(): ByteArray = if (isEmpty()) EMPTY_JSON_BYTES else toString().encodeToByteArray()

internal fun ByteArray.toJsonObject(): JsonObject {
    return try {
        Json.decodeFromString(JsonObject.serializer(), decodeToString())
    } catch (e: SerializationException) {
        // Sources fill it in again, so it isn't worth failing the restore
        Timber.w(e, "Ignoring unreadable memo in backup")
        JsonObject(emptyMap())
    }
}
