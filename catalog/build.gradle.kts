plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":resolver"))
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
}

// `./gradlew :catalog:run --args="build"` rebuilds catalog/out from the inputs and caches, offline.
// `./gradlew :catalog:run --args="fetch"` refreshes the cached VizieR tables.
application {
    mainClass = "com.jeffrwatts.astroplanner.backend.catalog.CatalogJobKt"
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
}

tasks.test {
    useJUnitPlatform()
    // The check that the committed catalog matches its inputs reads files relative to the module.
    workingDir = projectDir
}
