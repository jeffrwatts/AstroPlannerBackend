rootProject.name = "AstroPlannerBackend"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include(":sky-images")
include(":resolver")
include(":service")
