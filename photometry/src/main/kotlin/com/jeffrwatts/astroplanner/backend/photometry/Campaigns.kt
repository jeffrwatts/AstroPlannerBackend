package com.jeffrwatts.astroplanner.backend.photometry

import java.time.LocalDate
import java.time.Period
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * AAVSO's current photometry campaigns with every target resolved (backend ADR 0010,
 * `specs/photometry-campaigns-v1.md`), published daily as `photometry/v1/campaigns.json`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CampaignsFile(
    @EncodeDefault val version: Int = 1,
    /** When AAVSO was asked (ISO instant, UTC). */
    val fetchedAt: String,
    val credits: List<Credit>,
    /** Newest first by start date. */
    val campaigns: List<Campaign>,
)

@Serializable
data class Campaign(
    /** AAVSO's campaign number. */
    val id: Int,
    val title: String,
    val abstract: String,
    /** ISO dates. */
    val startDate: String,
    val endDate: String? = null,
    /** As AAVSO writes it: `Photometry`, `Photometry, Spectroscopy`. */
    val requestedDataTypes: String,
    val forumUrl: String? = null,
    /** In AAVSO's order. */
    val targets: List<CampaignTarget>,
)

/**
 * A campaign's target. [name] is as the campaign writes it; everything else is from VSX and absent
 * when the name couldn't be resolved.
 */
@Serializable
data class CampaignTarget(
    val name: String,
    /** `vsx<oid>`, the same id the photometry index uses; absent when unresolved. */
    val id: String? = null,
    /** VSX's name, when it differs from [name] (`V0380 Oph` for `V380 Oph`). */
    val vsxName: String? = null,
    /** True when the star is in the photometry index too, so it has an ephemeris there. */
    val inIndex: Boolean? = null,
    val raHours: Double? = null,
    val decDegrees: Double? = null,
    val vsxOid: Long? = null,
    val variableType: String? = null,
    val magnitudeBright: Double? = null,
    val magnitudeFaint: Double? = null,
    val magnitudeBand: String? = null,
    val periodDays: Double? = null,
) {
    val resolved: Boolean get() = id != null

    /**
     * The star as the photometry worker prepares it, by VSX's name: no ephemeris, since only index
     * stars have one the app predicts from. Null when unresolved.
     */
    fun toVariable(): Variable? {
        val id = id ?: return null
        return Variable(
            id = id, vsxOid = vsxOid ?: return null, name = vsxName ?: name,
            raHours = raHours ?: return null, decDegrees = decDegrees ?: return null,
            variableType = variableType, magnitudeBright = magnitudeBright, magnitudeFaint = magnitudeFaint,
            magnitudeBand = magnitudeBand, periodDays = null, periodUncertaintyDays = null, epochHjd = null, epochKind = null,
        )
    }
}

/** Every resolved target of every campaign, by id: the campaign stars the worker may prepare. */
fun CampaignsFile.variables(): Map<String, Variable> =
    campaigns.flatMap { it.targets }.mapNotNull { it.toVariable() }.associateBy { it.id }

/** One campaign as AAVSO's `/v2/api/campaigns` returns it; only the fields used. */
@Serializable
data class AavsoCampaign(
    val id: Int,
    val title: String,
    val state: String? = null,
    val abstract: String? = null,
    val target: List<String>? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("requested_data_types") val requestedDataTypes: String? = null,
    @SerialName("forum_url") val forumUrl: String? = null,
)

@Serializable
data class AavsoCampaignPage(val count: Int, val next: String? = null, val results: List<AavsoCampaign>)

object Campaigns {
    const val URL = "https://api.aavso.org/v2/api/campaigns?active=true"

    /** A campaign with no end date counts as current for this long after its start. */
    val OPEN_ENDED_WINDOW: Period = Period.ofYears(2)

    val CREDITS = listOf(
        Credit("AAVSO Observing Campaigns", "https://www.aavso.org/observing-campaigns"),
    ) + VARIABLE_CREDITS

    private val aavsoJson = Json { ignoreUnknownKeys = true }

    fun parsePage(text: String): AavsoCampaignPage = aavsoJson.decodeFromString(AavsoCampaignPage.serializer(), text)

    /**
     * Campaigns asking for photometry that are current on [today]: an end date today or later, or no
     * end date and a start within [OPEN_ENDED_WINDOW]. AAVSO's `active=true` also returns campaigns
     * from 2012–2021 with no end date, which this leaves out.
     */
    fun isCurrentPhotometry(c: AavsoCampaign, today: LocalDate): Boolean {
        if (c.requestedDataTypes?.contains("photometry", ignoreCase = true) != true) return false
        val end = c.endDate?.let(LocalDate::parse)
        if (end != null) return !end.isBefore(today)
        val start = c.startDate?.let(LocalDate::parse) ?: return false
        return !start.isBefore(today.minus(OPEN_ENDED_WINDOW))
    }

    /**
     * A star name reduced for matching, as the app's search does it: lower case, letters and digits
     * only, and a variable's zero-padded number unpadded, so `V380 Oph` and `V0380 Oph` meet.
     */
    fun key(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }.replace(Regex("^v0+(?=\\d)"), "v")

    /** The spellings to ask VSX for: as written, then with a `V` number zero-padded to four digits as VSX writes it. */
    fun vsxSpellings(name: String): List<String> {
        val trimmed = name.trim()
        val m = Regex("^V0*(\\d{1,4}) (.+)$").matchEntire(trimmed) ?: return listOf(trimmed)
        val padded = "V" + m.groupValues[1].padStart(4, '0') + " " + m.groupValues[2]
        return listOf(trimmed, padded).distinct()
    }

    fun targetFromIndex(name: String, e: IndexEntry) = CampaignTarget(
        name = name, id = e.id, vsxName = e.name.takeIf { it != name }, inIndex = true,
        raHours = e.raHours, decDegrees = e.decDegrees, vsxOid = e.vsxOid, variableType = e.variableType,
        magnitudeBright = e.magnitudeBright, magnitudeFaint = e.magnitudeFaint, magnitudeBand = e.magnitudeBand,
        periodDays = e.periodDays,
    )

    fun targetFromVsx(name: String, row: VsxRow) = CampaignTarget(
        name = name, id = "vsx${row.oid}", vsxName = row.name.takeIf { it != name },
        raHours = round(row.raDegrees / 15.0, 7), decDegrees = round(row.decDegrees, 6), vsxOid = row.oid,
        variableType = row.type.ifBlank { null }, magnitudeBright = row.magnitudeBright,
        magnitudeFaint = row.magnitudeFaint?.let { if (row.faintIsAmplitude) row.magnitudeBright?.plus(it) else it },
        magnitudeBand = row.bandBright.ifBlank { null }, periodDays = row.periodDays,
    )

    fun campaignOf(c: AavsoCampaign, targets: List<CampaignTarget>) = Campaign(
        id = c.id, title = c.title.trim(), abstract = c.abstract.orEmpty().trim(),
        startDate = c.startDate!!, endDate = c.endDate, requestedDataTypes = c.requestedDataTypes!!.trim(),
        forumUrl = c.forumUrl?.ifBlank { null }, targets = targets,
    )

    /** Newest first by start date, then by AAVSO's number. */
    fun ordered(campaigns: List<Campaign>) = campaigns.sortedWith(compareByDescending<Campaign> { it.startDate }.thenByDescending { it.id })

    /** What the daily run says: counts, and every name no source resolved. */
    fun report(file: CampaignsFile): String = buildString {
        val targets = file.campaigns.flatMap { it.targets }
        appendLine("${file.campaigns.size} current photometry campaigns, ${targets.size} targets: " +
            "${targets.count { it.inIndex == true }} in the index, ${targets.count { it.resolved && it.inIndex != true }} resolved in VSX, " +
            "${targets.count { !it.resolved }} unresolved.")
        file.campaigns.filter { c -> c.targets.any { !it.resolved } }.forEach { c ->
            appendLine("- ${c.id}: ${c.targets.filter { !it.resolved }.joinToString { it.name }}")
        }
    }

    private val compact = Json { encodeDefaults = false; explicitNulls = false }

    /** One campaign per line, so a day's change reads as a line diff. */
    fun toText(file: CampaignsFile): String {
        val credits = compact.encodeToString(kotlinx.serialization.builtins.ListSerializer(Credit.serializer()), file.credits)
        val lines = file.campaigns.joinToString(",\n") { "    " + compact.encodeToString(Campaign.serializer(), it) }
        return "{\n  \"version\": ${file.version},\n  \"fetchedAt\": \"${file.fetchedAt}\",\n  \"credits\": $credits,\n  \"campaigns\": [\n$lines\n  ]\n}\n"
    }

    fun parse(text: String): CampaignsFile = aavsoJson.decodeFromString(CampaignsFile.serializer(), text)

    private fun round(x: Double, digits: Int) = java.math.BigDecimal(x).setScale(digits, java.math.RoundingMode.HALF_UP).toDouble()
}
