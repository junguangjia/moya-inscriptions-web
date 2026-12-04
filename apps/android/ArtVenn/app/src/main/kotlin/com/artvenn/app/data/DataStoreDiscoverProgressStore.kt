package com.artvenn.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.artvenn.reading.DiscoverProgressStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The Discover queue record (M13, M14) as one string in the app's DataStore Preferences file,
 * under the Web's key. It lives only on the device (no backup). Any failure propagates, which
 * the queue session reads as "storage unavailable" and answers by keeping the record in memory.
 * The record's text holds the resume token: it is never logged or put in an exception message.
 */
class DataStoreDiscoverProgressStore(
    private val dataStore: DataStore<Preferences>,
    private val io: CoroutineDispatcher,
) : DiscoverProgressStore {
    override suspend fun read(): String? = withContext(io) { dataStore.data.first()[KEY] }

    override suspend fun write(value: String?) {
        withContext(io) {
            dataStore.edit { stored -> if (value == null) stored.remove(KEY) else stored[KEY] = value }
        }
    }

    companion object {
        /** The Web's storage key (apps/web/features/authors/discover-queue-state.ts). */
        const val STORAGE_KEY: String = "artvenn.discover.queue.v1"

        private val KEY = stringPreferencesKey(STORAGE_KEY)
    }
}

/**
 * The one device queue slot tagged with its owner (A2b ruling 12, B20; the reuse rule and
 * `finalOwner` of apps/web/features/authors/discover-queue-state.ts), around the queue session of
 * core-reading, which keeps a reader's record without an owner. The stored record is offered to
 * the session when it belongs to the current reader ([owner], null for a guest), or when it is a
 * guest queue and an account is current: the guest queue then binds to that account (its owner is
 * written at once, so it is never offered to a guest again). A record of another account, or one
 * bound to an account while the reader is a guest, is not offered, so the session starts a new
 * queue in the single slot. Everything the session writes is tagged with the current reader.
 * Parsing and tagging run on [io]; the record's resume token is never logged.
 */
class OwnedDiscoverProgressStore(
    private val slot: DiscoverProgressStore,
    private val owner: () -> String?,
    private val io: CoroutineDispatcher,
) : DiscoverProgressStore {
    override suspend fun read(): String? {
        val text = slot.read() ?: return null
        val viewer = owner()
        val record = withContext(io) { parse(text) } ?: return text
        val stored = (record[OWNER] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when {
            stored == viewer -> withContext(io) { tagged(record, null) }
            stored == null && viewer != null -> {
                slot.write(withContext(io) { tagged(record, viewer) })
                withContext(io) { tagged(record, null) }
            }
            else -> null
        }
    }

    override suspend fun write(value: String?) {
        if (value == null) {
            slot.write(null)
            return
        }
        val viewer = owner()
        slot.write(withContext(io) { parse(value)?.let { tagged(it, viewer) } ?: value })
    }

    private fun parse(text: String): JsonObject? = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun tagged(record: JsonObject, owner: String?): String =
        JsonObject(
            record + (OWNER to (owner?.let(::JsonPrimitive) ?: JsonNull)),
        ).toString()

    private companion object {
        const val OWNER = "owner"
    }
}
