package com.jeffrwatts.astroplanner.backend.service

/** How App Check tokens are treated: not checked, checked and logged only, or required. */
enum class AppCheckMode { OFF, MONITOR, ENFORCE }

/**
 * Settings from the environment, so the deploy workflow sets them and a change needs no rebuild.
 * Defaults are for running locally.
 */
data class Config(
    val port: Int = 8080,
    val catalogFeedUrl: String = "https://storage.googleapis.com/astroplanner-sky-images/catalog/v2/catalog.json",
    /** Firestore when set; an in-memory store otherwise (local runs and tests). */
    val firestoreProject: String? = null,
    val appCheckMode: AppCheckMode = AppCheckMode.OFF,
    val firebaseProjectNumber: String? = null,
    /** The kill switch: when false, only our catalog and the cache answer, and nothing is asked outside. */
    val outsideLookups: Boolean = true,
    val limits: Limits = Limits(),
) {
    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()) = Config(
            port = env["PORT"]?.toIntOrNull() ?: 8080,
            catalogFeedUrl = env["CATALOG_FEED_URL"] ?: Config().catalogFeedUrl,
            firestoreProject = env["FIRESTORE_PROJECT"]?.takeIf { it.isNotBlank() },
            appCheckMode = env["APP_CHECK_MODE"]?.let { AppCheckMode.valueOf(it.uppercase()) } ?: AppCheckMode.OFF,
            firebaseProjectNumber = env["FIREBASE_PROJECT_NUMBER"]?.takeIf { it.isNotBlank() },
            outsideLookups = env["OUTSIDE_LOOKUPS"]?.lowercase() != "off",
            limits = Limits(
                perInstallPerHour = env["LIMIT_INSTALL_PER_HOUR"]?.toIntOrNull() ?: Limits().perInstallPerHour,
                perAddressPerHour = env["LIMIT_ADDRESS_PER_HOUR"]?.toIntOrNull() ?: Limits().perAddressPerHour,
                outsidePerMinute = env["LIMIT_OUTSIDE_PER_MINUTE"]?.toIntOrNull() ?: Limits().outsidePerMinute,
            ),
        ).also {
            require(it.appCheckMode == AppCheckMode.OFF || it.firebaseProjectNumber != null) {
                "APP_CHECK_MODE=${it.appCheckMode} needs FIREBASE_PROJECT_NUMBER"
            }
        }
    }
}

/**
 * Lookups allowed per install and per network address each hour, and lookups sent to outside
 * services each minute across all callers. Counted per instance; with at most two instances the
 * real ceiling is at most twice these.
 */
data class Limits(
    val perInstallPerHour: Int = 30,
    val perAddressPerHour: Int = 120,
    val outsidePerMinute: Int = 20,
)
