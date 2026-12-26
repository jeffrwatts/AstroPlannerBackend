package com.jeffrwatts.astroplanner.backend.photometry

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Everything the app can add to its Photometry tab, format version 1 (`specs/photometry-index-v1.md`):
 * the variable list and the standard fields, one entry each. It holds no comparison stars; those are
 * in each target's own file.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class IndexFile(
    @EncodeDefault val version: Int = 1,
    /** The VSX release the variables come from, as VizieR names it. */
    val vsxVersion: String,
    val credits: List<Credit>,
    val targets: List<IndexEntry>,
)

@Serializable
data class IndexEntry(
    /** `vsx<oid>` for variables; the field's own id (`sa95`) for standard fields. */
    val id: String,
    val kind: Kind,
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    /** The field of its thumbnail and hero image, in whole arcminutes. */
    val frameArcmin: Int,
    val vsxOid: Long? = null,
    val variableType: String? = null,
    val magnitudeBright: Double? = null,
    val magnitudeFaint: Double? = null,
    val magnitudeBand: String? = null,
    val periodDays: Double? = null,
    val periodUncertaintyDays: Double? = null,
    val epochHjd: Double? = null,
    val epochKind: EpochKind? = null,
)

/**
 * One target's own file (`specs/photometry-stars-v1.md`): a prepared variable star, written by the
 * photometry worker, or a standard field, built here. `star` holds the target for fields too.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TargetFile(
    @EncodeDefault val version: Int = 1,
    /** The day its comparison stars came from VSP (ISO date, UTC). */
    val fetchedAt: String,
    val credits: List<Credit>,
    val star: PhotometryTarget,
)

object PhotometryIndex {
    /** The hero frame of every variable on the list, as the photometry worker writes it. */
    const val VARIABLE_FRAME_ARCMIN = 30

    fun build(variables: VariableFile, fields: List<PhotometryTarget>, credits: List<Credit>): IndexFile {
        val entries = variables.variables.map { v ->
            IndexEntry(
                id = v.id, kind = Kind.VARIABLE, name = v.name, raHours = v.raHours, decDegrees = v.decDegrees,
                frameArcmin = VARIABLE_FRAME_ARCMIN, vsxOid = v.vsxOid, variableType = v.variableType,
                magnitudeBright = v.magnitudeBright, magnitudeFaint = v.magnitudeFaint, magnitudeBand = v.magnitudeBand,
                periodDays = v.periodDays, periodUncertaintyDays = v.periodUncertaintyDays,
                epochHjd = v.epochHjd, epochKind = v.epochKind,
            )
        } + fields.map { f ->
            require(f.kind == Kind.STANDARD_FIELD) { "${f.id}: only standard fields are listed from fields.csv" }
            IndexEntry(id = f.id, kind = f.kind, name = f.name, raHours = f.raHours, decDegrees = f.decDegrees, frameArcmin = f.frameArcmin)
        }
        val repeated = entries.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(repeated.isEmpty()) { "The index repeats ids: ${repeated.joinToString()}" }
        return IndexFile(vsxVersion = variables.vsxVersion, credits = credits, targets = entries)
    }
}

/** The star as the photometry worker reads it: only variables, which carry every field below. */
fun IndexEntry.toVariable(): Variable {
    require(kind == Kind.VARIABLE) { "$id is not a variable" }
    return Variable(
        id = id, vsxOid = vsxOid!!, name = name, raHours = raHours, decDegrees = decDegrees, variableType = variableType!!,
        magnitudeBright = magnitudeBright!!, magnitudeFaint = magnitudeFaint, magnitudeBand = magnitudeBand,
        periodDays = periodDays!!, periodUncertaintyDays = periodUncertaintyDays!!, epochHjd = epochHjd!!, epochKind = epochKind!!,
    )
}

/**
 * The standard fields as `{"objects": [...]}`, the shape the sky-image job reads, so one Sky images run
 * makes every field's hero, thumbnail, 5° and 10° images.
 */
fun IndexFile.fieldList(): String {
    val compact = Json { encodeDefaults = false; explicitNulls = false }
    val lines = targets.filter { it.kind == Kind.STANDARD_FIELD }.joinToString(",\n") { "    " + compact.encodeToString(IndexEntry.serializer(), it) }
    return "{\n  \"objects\": [\n$lines\n  ]\n}\n"
}

/** One entry per line, so a new release reads as a line-by-line diff. */
fun IndexFile.toText(): String {
    val compact = Json { encodeDefaults = false; explicitNulls = false }
    val credits = compact.encodeToString(ListSerializer(Credit.serializer()), credits)
    val lines = targets.joinToString(",\n") { "    " + compact.encodeToString(IndexEntry.serializer(), it) }
    return "{\n  \"version\": $version,\n  \"vsxVersion\": \"$vsxVersion\",\n  \"credits\": $credits,\n  \"targets\": [\n$lines\n  ]\n}\n"
}
