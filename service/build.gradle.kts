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
    implementation(project(":photometry"))
    implementation(project(":sky-images"))
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.serialization.json)
    implementation(libs.firestore)
    implementation(libs.java.jwt)
    implementation(libs.jwks.rsa)
    runtimeOnly(libs.logback)
    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.ktor.client.mock)
}

application {
    mainClass = "com.jeffrwatts.astroplanner.backend.service.ApplicationKt"
}

tasks.test {
    useJUnitPlatform()
}
