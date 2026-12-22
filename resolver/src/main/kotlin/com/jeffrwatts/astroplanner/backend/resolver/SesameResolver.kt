package com.jeffrwatts.astroplanner.backend.resolver

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import org.w3c.dom.Element
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.cancellation.CancellationException
import org.xml.sax.InputSource

/**
 * CDS Sesame, which looks a name up in SIMBAD, then NED, then VizieR, and normalises it first, so
 * `ngc7380` and common names such as `Wizard Nebula` resolve. Asks each of [endpoints] in turn
 * until one answers; "not found" from one is final, since every mirror holds the same data.
 */
class SesameResolver(
    private val client: HttpClient,
    private val endpoints: List<String> = DEFAULT_ENDPOINTS,
) : NameResolver {
    override val name = "sesame"

    override suspend fun resolve(name: ObjectName): ResolveOutcome {
        val problems = mutableListOf<String>()
        for (endpoint in endpoints) {
            when (val outcome = ask(endpoint, name)) {
                is ResolveOutcome.Unavailable -> problems += "${hostOf(endpoint)}: ${outcome.reason}"
                else -> return outcome
            }
        }
        return ResolveOutcome.Unavailable(problems.joinToString("; "))
    }

    private suspend fun ask(endpoint: String, name: ObjectName): ResolveOutcome = try {
        // -oxpI: XML with identifiers. SNV: SIMBAD, then NED, then VizieR; the first that knows it answers.
        val response = client.get("$endpoint/-oxpI/SNV?${name.text.encodeURLPathPart()}")
        if (!response.status.isSuccess()) ResolveOutcome.Unavailable("HTTP ${response.status.value}") else parse(response.bodyAsBytes().decodeToString())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ResolveOutcome.Unavailable(e.message ?: e::class.simpleName.orEmpty())
    }

    internal fun parse(xml: String): ResolveOutcome {
        val target = try {
            parser().parse(InputSource(StringReader(xml))).documentElement.child("Target")
        } catch (e: Exception) {
            null
        } ?: return ResolveOutcome.Unavailable("not a Sesame reply")

        val resolver = target.child("Resolver")
        if (resolver == null) {
            val info = target.child("INFO")?.textContent.orEmpty()
            return if ("nothing found" in info.lowercase().replace("nnn", "n")) {
                ResolveOutcome.NotFound
            } else {
                ResolveOutcome.Unavailable("no answer: ${info.trim().take(80)}")
            }
        }
        val ra = resolver.text("jradeg")?.toDoubleOrNull()
        val dec = resolver.text("jdedeg")?.toDoubleOrNull()
        if (ra == null || dec == null) return ResolveOutcome.Unavailable("reply without a position")

        val otype = resolver.text("otype")
        // SIMBAD marks common names with "NAME " (`NAME Cave Nebula`); the prefix is not part of the name.
        val mainId = (resolver.text("oname")?.let(::tidyIdentifier) ?: target.text("name").orEmpty()).removePrefix("NAME ")
        // SIMBAD codes need the SIMBAD mapping; NED codes reach Sesame unchanged when NED answers.
        val fromNed = resolver.getAttribute("name").contains("NED", ignoreCase = true)
        val (type, subType) = when {
            otype == null -> ObjectType.OTHER to "Unknown"
            fromNed -> TypeMapping.fromNed(otype)
            else -> TypeMapping.fromSimbad(otype)
        }
        val names = resolver.children("alias").map { tidyIdentifier(it.textContent).removePrefix("NAME ") }
        return ResolveOutcome.Found(
            ResolvedObject(mainId, names.filter { it != mainId }.distinct(), ra, dec, type, subType, otype, name),
        )
    }

    private fun hostOf(endpoint: String) = endpoint.substringAfter("://").substringBefore('/')

    companion object {
        /** CDS in Strasbourg, then its mirror at the Harvard-Smithsonian Center for Astrophysics. */
        val DEFAULT_ENDPOINTS = listOf(
            "https://cds.unistra.fr/cgi-bin/nph-sesame",
            "https://vizier.cfa.harvard.edu/viz-bin/nph-sesame",
        )

        /** A parser that refuses DTDs and external entities, so a reply can't make it read files or URLs. */
        private fun parser() = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }.newDocumentBuilder()
    }
}

private fun Element.children(tag: String): List<Element> {
    val nodes = getElementsByTagName(tag)
    return (0 until nodes.length).map { nodes.item(it) as Element }.filter { it.parentNode == this }
}

private fun Element.child(tag: String): Element? = children(tag).firstOrNull()

private fun Element.text(tag: String): String? = child(tag)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
