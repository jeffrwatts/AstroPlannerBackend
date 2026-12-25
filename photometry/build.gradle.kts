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
}

// `./gradlew :photometry:run --args="fetch"` fetches what cache/ lacks (AAVSO VSP, VizieR VSX).
// `./gradlew :photometry:run --args="build"` rebuilds out/ from data/ and cache/, offline.
application {
    mainClass = "com.jeffrwatts.astroplanner.backend.photometry.PhotometryJobKt"
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
}

tasks.test {
    useJUnitPlatform()
    workingDir = projectDir
}
