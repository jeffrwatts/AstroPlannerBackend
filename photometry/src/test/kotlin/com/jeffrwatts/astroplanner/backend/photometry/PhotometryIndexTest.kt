package com.jeffrwatts.astroplanner.backend.photometry

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The index and field files from the committed inputs, and the promises in `specs/photometry-index-v1.md`. */
class PhotometryIndexTest {
    private val variables = buildVariables().first
    private val built = buildIndex(variables)
    private val index = built.first
    private val fieldFiles = built.second
    private val fieldsReport = built.third
    private val stale = "run ./gradlew :photometry:run --args=build and commit out/"

    @Test
    fun committedOutputMatchesItsInputs() {
        assertEquals(index.toText(), PhotometryPaths.index.readText(), "out/index.json is stale: $stale")
        assertEquals(index.fieldList(), PhotometryPaths.fieldList.readText(), "out/fields.json is stale: $stale")
        assertEquals(fieldsReport, PhotometryPaths.fieldsReport.readText(), "out/fields-report.md is stale: $stale")
        val committed = PhotometryPaths.fieldFiles.listFiles().orEmpty().map { it.name }.sorted()
        assertEquals(fieldFiles.map { "${it.star.id}.json" }.sorted(), committed, "out/fields/ is stale: $stale")
        val json = Json { ignoreUnknownKeys = false }
        fieldFiles.forEach { f ->
            assertEquals(f, json.decodeFromString(TargetFile.serializer(), File(PhotometryPaths.fieldFiles, "${f.star.id}.json").readText()), "out/fields/${f.star.id}.json is stale: $stale")
        }
    }

    @Test
    fun everyVariableAndEveryFieldIsListedOnce() {
        val fields = fieldInputs()
        assertEquals(variables.variables.size + fields.size, index.targets.size)
        assertEquals(index.targets.size, index.targets.map { it.id }.toSet().size)
        assertTrue(fields.all { f -> index.targets.single { it.id == f.id }.kind == Kind.STANDARD_FIELD })
    }

    @Test
    fun variablesCarryTheirEphemerisAndTheWorkersFrame() {
        val mpUma = index.targets.single { it.id == "vsx136545" }
        assertEquals(Kind.VARIABLE, mpUma.kind)
        assertEquals(PhotometryIndex.VARIABLE_FRAME_ARCMIN, mpUma.frameArcmin)
        assertEquals(variables.variables.single { it.id == "vsx136545" }.periodDays, mpUma.periodDays)
    }

    @Test
    fun aFieldsEntryAndFileAgreeAndTheFileHoldsItsStandards() {
        val sa95 = index.targets.single { it.id == "sa95" }
        val file = fieldFiles.single { it.star.id == "sa95" }
        assertEquals(sa95.raHours, file.star.raHours)
        assertEquals(sa95.frameArcmin, file.star.frameArcmin)
        assertEquals(null, sa95.periodDays)
        assertTrue(file.star.comparisonStars.isNotEmpty())
        assertEquals("2026-12-25", file.fetchedAt)
    }

    @Test
    fun everySeedStarIsAVariableInTheIndex() {
        val seeds = File("data/seed-stars.csv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(';') }
        val byId = index.targets.associateBy { it.id }
        seeds.forEach { (id, name) ->
            val entry = byId[id] ?: error("seed-stars.csv: $id is not in the index")
            assertEquals(Kind.VARIABLE, entry.kind)
            assertEquals(name, entry.name, "seed-stars.csv: $id is ${entry.name}")
        }
    }

    @Test
    fun aRepeatedIdIsRefused() {
        val field = fieldFiles.first().star
        assertFailsWith<IllegalArgumentException> { PhotometryIndex.build(variables, listOf(field, field), INDEX_CREDITS) }
    }

    @Test
    fun theWorkerReadsEachVariableBackAsItWasBuilt() {
        val byId = variables.variables.associateBy { it.id }
        index.targets.filter { it.kind == Kind.VARIABLE }.forEach { assertEquals(byId.getValue(it.id), it.toVariable()) }
        assertFailsWith<IllegalArgumentException> { index.targets.first { it.kind == Kind.STANDARD_FIELD }.toVariable() }
    }
}
