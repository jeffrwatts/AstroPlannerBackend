plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.coroutines.test)
}

// `./gradlew :resolver:run --args="Wizard Nebula"` resolves one name against the real services.
application {
    mainClass = "com.jeffrwatts.astroplanner.backend.resolver.ResolveCliKt"
}

tasks.test {
    useJUnitPlatform()
}
