package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One object of the app's catalog feed (AstroPlannerData `mobile/dso.json`); RA in hours. */
@Serializable
data class CatalogEntry(
    val objectId: String,
    val displayName: String,
    val ra: Double,
    val dec: Double,
    val type: ObjectType,
    val subType: String,
    val constellation: String? = null,
)

/**
 * Our own catalog, in memory, asked first: no network, and the answer is exactly what the app
 * shows. Matches a name against each object's ID (`m31`) and display name (`Whirlpool Galaxy`),
 * ignoring case and spaces.
 */
class CatalogResolver(entries: List<CatalogEntry>) : NameResolver {
    override val name = "catalog"

    private val byKey: Map<String, CatalogEntry> = buildMap {
        for (entry in entries) {
            putIfAbsent(entry.objectId.lowercase(), entry)
            ObjectName.parse(entry.displayName)?.let { putIfAbsent(it.key, entry) }
        }
    }

    override suspend fun resolve(name: ObjectName): ResolveOutcome {
        val entry = byKey[name.key] ?: return ResolveOutcome.NotFound
        return ResolveOutcome.Found(
            ResolvedObject(
                mainId = entry.objectId,
                names = listOf(entry.displayName),
                raDegrees = entry.ra * 15.0,
                decDegrees = entry.dec,
                type = entry.type,
                subType = entry.subType,
                sourceType = null,
                source = this.name,
            ),
        )
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromFeed(text: String) = CatalogResolver(json.decodeFromString<List<CatalogEntry>>(text))
    }
}
