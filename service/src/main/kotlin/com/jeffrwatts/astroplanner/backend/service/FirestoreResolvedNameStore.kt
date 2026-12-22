package com.jeffrwatts.astroplanner.backend.service

import com.google.cloud.firestore.Firestore
import com.jeffrwatts.astroplanner.backend.resolver.ResolvedObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import kotlin.time.Instant

/**
 * [ResolvedNameStore] in Firestore, collection `resolvedNames`. Document IDs are a hash of the
 * key, since keys may contain `/`, which Firestore IDs can't; the key itself is stored too. The
 * object is stored as its JSON, so the document follows the API's shape without a second mapping.
 * The service reaches Firestore as its own service account; no client can.
 */
class FirestoreResolvedNameStore(private val db: Firestore) : ResolvedNameStore {
    private val collection get() = db.collection(COLLECTION)

    override suspend fun get(key: String): StoredAnswer? = withContext(Dispatchers.IO) {
        val doc = collection.document(documentId(key)).get().get()
        if (!doc.exists()) return@withContext null
        val storedAt = Instant.fromEpochMilliseconds(doc.getLong("storedAtMillis") ?: 0)
        when (doc.getString("status")) {
            "found" -> doc.getString("object")?.let { StoredAnswer.Found(json.decodeFromString<ResolvedObject>(it), storedAt) }
            "notFound" -> StoredAnswer.NotFound(storedAt)
            else -> null
        }
    }

    override suspend fun put(key: String, answer: StoredAnswer) {
        val fields = buildMap<String, Any> {
            put("key", key)
            put("storedAtMillis", answer.storedAt.toEpochMilliseconds())
            when (answer) {
                is StoredAnswer.Found -> {
                    put("status", "found")
                    put("object", json.encodeToString(ResolvedObject.serializer(), answer.obj))
                }
                is StoredAnswer.NotFound -> put("status", "notFound")
            }
        }
        withContext(Dispatchers.IO) { collection.document(documentId(key)).set(fields).get() }
    }

    companion object {
        const val COLLECTION = "resolvedNames"
        private val json = Json { ignoreUnknownKeys = true }

        fun documentId(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}
