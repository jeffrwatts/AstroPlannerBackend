package com.jeffrwatts.astroplanner.backend.resolver

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One object of the app's catalog (`specs/catalog-v2.md`), with the fields lookups use. */
@Serializable
data class CatalogEntry(
    val id: String,
    val name: String,
    val designations: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val raHours: Double,
    val decDegrees: Double,
    val type: ObjectType,
    val subType: String,
)

@Serializable
private data class CatalogFeed(val version: Int, val objects: List<CatalogEntry>)

/**
 * Our own catalog, in memory, asked first: no network, and the answer is exactly what the app
 * shows. Matches a name against each object's id, name, designations and aliases by
 * [Designations.key], so `Caldwell 49`, `C49` and `NGC 2237` all find the Rosette Nebula.
 */
class CatalogResolver(entries: List<CatalogEntry>) : NameResolver {
    override val name = "catalog"

    private val byKey: Map<String, CatalogEntry> = buildMap {
        // Designations first: a designation belongs to one object, while a common name can be shared.
        for (entry in entries) (listOf(entry.id) + entry.designations).forEach { putIfAbsent(Designations.key(it), entry) }
        for (entry in entries) (listOf(entry.name) + entry.aliases).forEach { putIfAbsent(Designations.key(it), entry) }
    }

    override suspend fun resolve(name: ObjectName): ResolveOutcome {
        val entry = byKey[Designations.key(name.text)] ?: return ResolveOutcome.NotFound
        return ResolveOutcome.Found(
            ResolvedObject(
                mainId = entry.id,
                names = (listOf(entry.name) + entry.designations + entry.aliases).distinct(),
                raDegrees = entry.raHours * 15.0,
                decDegrees = entry.decDegrees,
                type = entry.type,
                subType = entry.subType,
                sourceType = null,
                source = this.name,
            ),
        )
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads the published catalog file (format version 2). */
        fun fromFeed(text: String): CatalogResolver {
            val feed = json.decodeFromString<CatalogFeed>(text)
            require(feed.version == 2) { "catalog format ${feed.version} is not supported" }
            return CatalogResolver(feed.objects)
        }
    }
}
