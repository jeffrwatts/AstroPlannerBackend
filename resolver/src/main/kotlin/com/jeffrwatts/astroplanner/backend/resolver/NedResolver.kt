package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.cancellation.CancellationException

/**
 * NED's object lookup (NASA/IPAC Extragalactic Database, Caltech). Independent of CDS, so it
 * still answers when CDS is down, and the strongest source for galaxies. It has no aliases or
 * Galactic nebula detail, so it comes after SIMBAD.
 */
class NedResolver(
    private val client: HttpClient,
    private val endpoint: String = DEFAULT_ENDPOINT,
) : NameResolver {
    override val name = "ned"

    override suspend fun resolve(name: ObjectName): ResolveOutcome = try {
        val query = buildJsonObject { putJsonObject("name") { put("v", name.text) } }.toString()
        val response = client.submitForm(endpoint, parameters { append("json", query) })
        // Decoded by hand: NED's Content-Type header repeats its own name inside the value, which
        // Ktor's charset detection rejects. Its body is UTF-8 JSON.
        if (!response.status.isSuccess()) ResolveOutcome.Unavailable("HTTP ${response.status.value}") else parse(response.bodyAsBytes().decodeToString())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ResolveOutcome.Unavailable(e.message ?: e::class.simpleName.orEmpty())
    }

    internal fun parse(text: String): ResolveOutcome {
        val reply = try {
            json.decodeFromString<NedReply>(text)
        } catch (e: Exception) {
            return ResolveOutcome.Unavailable("not a NED reply")
        }
        // ResultCode 3: found. 0: the name is unknown. Other codes are names NED recognises
        // without holding an object for them, which is not an answer either.
        if (reply.statusCode != 100) return ResolveOutcome.Unavailable("NED status ${reply.statusCode}")
        val preferred = reply.preferred
        if (reply.resultCode != 3 || preferred?.position == null) return ResolveOutcome.NotFound
        val objType = preferred.objType?.value
        val (type, subType) = objType?.let(TypeMapping::fromNed) ?: (ObjectType.OTHER to "Unknown")
        return ResolveOutcome.Found(
            ResolvedObject(
                mainId = tidyIdentifier(preferred.name),
                names = emptyList(),
                raDegrees = preferred.position.ra,
                decDegrees = preferred.position.dec,
                type = type,
                subType = subType,
                sourceType = objType,
                source = name,
            ),
        )
    }

    @Serializable
    private data class NedReply(
        @SerialName("StatusCode") val statusCode: Int,
        @SerialName("ResultCode") val resultCode: Int,
        @SerialName("Preferred") val preferred: Preferred? = null,
    )

    @Serializable
    private data class Preferred(
        @SerialName("Name") val name: String,
        @SerialName("Position") val position: Position? = null,
        @SerialName("ObjType") val objType: Value? = null,
    )

    @Serializable
    private data class Position(
        @SerialName("RA") val ra: Double,
        @SerialName("Dec") val dec: Double,
    )

    @Serializable
    private data class Value(@SerialName("Value") val value: String? = null)

    companion object {
        const val DEFAULT_ENDPOINT = "https://ned.ipac.caltech.edu/srs/ObjectLookup"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
