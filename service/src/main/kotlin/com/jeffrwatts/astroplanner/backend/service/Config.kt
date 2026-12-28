package com.jeffrwatts.astroplanner.backend.service

/** Which Cloud Run service this instance is (all run the same image). */
enum class Role { LOOKUP, PHOTOMETRY_WORKER, SKY_IMAGE_WORKER }

/** Where star preparations are queued; unset locally, where an in-memory queue stands in. */
data class PhotometryQueueConfig(val queue: String, val workerUrl: String, val invokerAccount: String)

/** How App Check tokens are treated: not checked, checked and logged only, or required. */
enum class AppCheckMode { OFF, MONITOR, ENFORCE }

/**
 * Settings from the environment, so the deploy workflow sets them and a change needs no rebuild.
 * Defaults are for running locally.
 */
data class Config(
    val role: Role = Role.LOOKUP,
    val port: Int = 8080,
    val catalogFeedUrl: String = "https://storage.googleapis.com/astroplanner-sky-images/catalog/v2/catalog.json",
    /** Firestore when set; an in-memory store otherwise (local runs and tests). */
    val firestoreProject: String? = null,
    val appCheckMode: AppCheckMode = AppCheckMode.OFF,
    val firebaseProjectNumber: String? = null,
    /** The kill switch: when false, only our catalog and the cache answer, and nothing is asked outside. */
    val outsideLookups: Boolean = true,
    val limits: Limits = Limits(),
    /** The public bucket the star files live in. */
    val bucket: String = "astroplanner-sky-images",
    /** The photometry index; its variables are the stars the worker may prepare. */
    val photometryIndexUrl: String = "https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/index.json",
    /** The campaigns file; its resolved targets may be prepared too (backend ADR 0010). */
    val campaignsUrl: String = "https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/campaigns.json",
    /** Where the lookup service queues preparation requests (app ADR 0033). */
    val photometryQueue: PhotometryQueueConfig? = null,
    /** A star file younger than this is left as it is when its star is queued again (backend ADR 0008). */
    val starRefreshDays: Int = 60,
    /** `projects/<p>/topics/<t>` the photometry worker asks for survey images on (ADR 0006); unset, it asks for none. */
    val imageRequestTopic: String? = null,
) {
    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()) = Config(
            role = env["ROLE"]?.let { Role.valueOf(it.uppercase().replace('-', '_')) } ?: Role.LOOKUP,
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
                newStarsPerDay = env["LIMIT_NEW_STARS_PER_DAY"]?.toIntOrNull() ?: Limits().newStarsPerDay,
            ),
            bucket = env["BUCKET"]?.takeIf { it.isNotBlank() } ?: Config().bucket,
            photometryIndexUrl = env["PHOTOMETRY_INDEX_URL"] ?: Config().photometryIndexUrl,
            campaignsUrl = env["CAMPAIGNS_URL"] ?: Config().campaignsUrl,
            photometryQueue = env["PHOTOMETRY_QUEUE"]?.takeIf { it.isNotBlank() }?.let {
                PhotometryQueueConfig(
                    queue = it,
                    workerUrl = requireNotNull(env["PHOTOMETRY_WORKER_URL"]) { "PHOTOMETRY_QUEUE needs PHOTOMETRY_WORKER_URL" },
                    invokerAccount = requireNotNull(env["PHOTOMETRY_TASKS_ACCOUNT"]) { "PHOTOMETRY_QUEUE needs PHOTOMETRY_TASKS_ACCOUNT" },
                )
            },
            starRefreshDays = env["STAR_REFRESH_DAYS"]?.toIntOrNull() ?: Config().starRefreshDays,
            imageRequestTopic = env["IMAGE_REQUEST_TOPIC"]?.takeIf { it.isNotBlank() },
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
    /** New stars queued for preparation each day, per instance (app ADR 0033). */
    val newStarsPerDay: Int = 100,
)
