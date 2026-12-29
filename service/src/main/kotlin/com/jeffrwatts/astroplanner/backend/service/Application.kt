package com.jeffrwatts.astroplanner.backend.service

import com.google.cloud.firestore.FirestoreOptions
import com.jeffrwatts.astroplanner.backend.resolver.NedResolver
import com.jeffrwatts.astroplanner.backend.resolver.ObjectName
import com.jeffrwatts.astroplanner.backend.resolver.OpenNgcResolver
import com.jeffrwatts.astroplanner.backend.resolver.ResolverChain
import com.jeffrwatts.astroplanner.backend.resolver.SimbadResolver
import com.jeffrwatts.astroplanner.backend.resolver.resolverHttpClient
import com.jeffrwatts.astroplanner.backend.skyimages.ImageOutcome
import com.jeffrwatts.astroplanner.backend.skyimages.ObjectImageMaker
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Base64
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.request.receiveText
import kotlin.coroutines.cancellation.CancellationException
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

fun main() {
    val config = Config.fromEnvironment()
    when (config.role) {
        Role.LOOKUP -> runLookup(config)
        Role.PHOTOMETRY_WORKER -> runPhotometryWorker(config)
        Role.SKY_IMAGE_WORKER -> runSkyImageWorker(config)
    }
}

private fun runLookup(config: Config) {
    val client = resolverHttpClient()
    val catalog = CatalogSource(client, config.catalogFeedUrl)
    val index = PhotometryIndexSource(client, config.photometryIndexUrl)
    val campaigns = PhotometryIndexSource.campaigns(client, config.campaignsUrl)
    val store = config.firestoreProject
        ?.let { FirestoreResolvedNameStore(FirestoreOptions.newBuilder().setProjectId(it).build().service) }
        ?: InMemoryResolvedNameStore()
    val service = ResolveService(
        catalog = { catalog.current },
        reference = OpenNgcResolver.bundled(),
        outside = ResolverChain(listOf(SimbadResolver(client), NedResolver(client))),
        store = store,
        outsideLookups = config.outsideLookups,
        outsideLimiter = RateLimiter(config.limits.outsidePerMinute, 1.minutes),
        images = config.imageRequestTopic
            ?.let { LookupImageRequests(PubSubImageRequestPublisher(client, MetadataAccessTokens(client), it)) },
    )
    val prepare = PrepareRequests(
        variables = { index.ensureLoaded(); campaigns.ensureLoaded(); index.current.keys + campaigns.current.keys },
        store = GcsStarStore(client, config.bucket, tokens = null),
        queue = config.photometryQueue
            ?.let { CloudTasksQueue(client, MetadataAccessTokens(client), it.queue, it.workerUrl, it.invokerAccount) }
            ?: InMemoryPrepareQueue(),
        dailyLimiter = RateLimiter(config.limits.newStarsPerDay, PrepareRequests.DAY),
    )
    val verifier = config.firebaseProjectNumber?.let { FirebaseAppCheckVerifier(it) } ?: AppCheckVerifier { AppCheckResult.Missing }
    embeddedServer(CIO, port = config.port) {
        catalog.start(this)
        index.start(this)
        campaigns.start(this)
        lookupApi(
            service = service,
            appCheck = verifier,
            appCheckMode = config.appCheckMode,
            installLimiter = RateLimiter(config.limits.perInstallPerHour, 1.hours),
            addressLimiter = RateLimiter(config.limits.perAddressPerHour, 1.hours),
            prepare = prepare,
        )
    }.start(wait = true)
}

/**
 * The private worker Cloud Tasks calls (backend ADR 0008); Cloud Run lets only the tasks' account in.
 * Tasks are queued by the lookup service's prepare route (app ADR 0033), by `ops/seed-stars.sh`, and for
 * campaign stars by the Publish campaigns workflow (backend ADR 0010).
 */
private fun runPhotometryWorker(config: Config) {
    val client = resolverHttpClient()
    val variables = PhotometryIndexSource(client, config.photometryIndexUrl)
    val campaigns = PhotometryIndexSource.campaigns(client, config.campaignsUrl)
    val preparer = StarPreparer(
        variables = { variables.current + campaigns.current },
        refresh = { campaigns.reloadIfOlderThan(10.minutes) },
        vsp = SpacedVspSource(HttpVspSource(client)),
        store = GcsStarStore(client, config.bucket, MetadataAccessTokens(client)),
        refreshAfterDays = config.starRefreshDays,
        images = config.imageRequestTopic?.let { PubSubImageRequestPublisher(client, MetadataAccessTokens(client), it) },
    )
    embeddedServer(CIO, port = config.port) {
        variables.start(this)
        campaigns.start(this)
        workerApi(preparer, ready = { variables.ensureLoaded(); campaigns.ensureLoaded(); variables.current.isNotEmpty() })
    }.start(wait = true)
}

/**
 * The private image worker Pub/Sub pushes to (ADR 0006). Its own HTTP client: a 3000-pixel hips2fits
 * cut-out takes up to about 25 s, past the lookup's 8-second timeout.
 */
private fun runSkyImageWorker(config: Config) {
    val client = HttpClient(io.ktor.client.engine.cio.CIO) {
        install(HttpTimeout) { requestTimeoutMillis = 180_000 }
        defaultRequest { headers.append(HttpHeaders.UserAgent, com.jeffrwatts.astroplanner.backend.skyimages.USER_AGENT) }
    }
    val maker = ObjectImageMaker(client, GcsImageBucket(client, config.bucket, MetadataAccessTokens(client)))
    embeddedServer(CIO, port = config.port) {
        imageWorkerApi(maker)
    }.start(wait = true)
}

private val log = LoggerFactory.getLogger("LookupApi")
private val INSTALL_ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
const val INSTALL_ID_HEADER = "X-Install-Id"

/**
 * The HTTP API (specs/openapi.yaml). Each lookup passes, in order: App Check (per [appCheckMode]),
 * the per-install and per-address limits, then name validation, before [ResolveService] sees it.
 */
fun Application.lookupApi(
    service: ResolveService,
    appCheck: AppCheckVerifier,
    appCheckMode: AppCheckMode,
    installLimiter: RateLimiter,
    addressLimiter: RateLimiter,
    prepare: PrepareRequests? = null,
) {
    install(ContentNegotiation) { json() }
    install(CallLogging)
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            log.error("unhandled", cause)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("Something went wrong."))
        }
    }
    routing {
        get("/health") { call.respondText("ok") }

        get("/v1/objects/resolve") {
            if (!call.admitted(appCheck, appCheckMode, installLimiter, addressLimiter)) return@get

            val name = ObjectName.parse(call.request.queryParameters["name"].orEmpty())
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("Enter a catalog ID or name of up to ${ObjectName.MAX_LENGTH} characters."))

            val response = service.resolve(name)
            val status = when (response.status) {
                ResolveResponse.Status.found -> HttpStatusCode.OK
                ResolveResponse.Status.notFound -> HttpStatusCode.NotFound
                ResolveResponse.Status.unavailable -> HttpStatusCode.ServiceUnavailable
            }
            call.respond(status, response)
        }

        // Asking for a star the bucket doesn't have yet (app ADR 0033). The answer never carries the star.
        post("/v1/prepare/{id}") {
            val requests = prepare ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("Not available."))
            if (!call.admitted(appCheck, appCheckMode, installLimiter, addressLimiter)) return@post
            val id = call.parameters["id"].orEmpty()
            if (!StarPaths.isStarId(id)) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Expected a star id like vsx25269."))
            when (requests.request(id)) {
                PrepareAnswer.Accepted -> call.respond(HttpStatusCode.Accepted)
                PrepareAnswer.NotInIndex -> call.respond(HttpStatusCode.NotFound, ErrorResponse("That star is not in the photometry index."))
                PrepareAnswer.DailyLimit -> {
                    call.response.header(HttpHeaders.RetryAfter, (6 * 3600).toString())
                    call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("Too many new stars today; try again tomorrow."))
                }
                PrepareAnswer.Unavailable -> call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("Try again later."))
            }
        }
    }
}

/**
 * App Check (per [mode]) and the per-install and per-address limits, in that order. Answers the
 * refusal itself and returns false when the call may not go on.
 */
private suspend fun ApplicationCall.admitted(
    appCheck: AppCheckVerifier,
    mode: AppCheckMode,
    installLimiter: RateLimiter,
    addressLimiter: RateLimiter,
): Boolean {
    if (mode != AppCheckMode.OFF) {
        val result = appCheck.verify(request.headers[FirebaseAppCheckVerifier.HEADER])
        if (result !is AppCheckResult.Valid && mode == AppCheckMode.ENFORCE) {
            respond(HttpStatusCode.Unauthorized, ErrorResponse("This service answers AstroPlanner only."))
            return false
        }
        // Monitor mode logs every outcome, valid ones too, so the switch to enforce can be
        // judged from the logs: which apps send valid tokens and how many calls would fail.
        if (mode == AppCheckMode.MONITOR) log.info("app check: {}", result)
    }
    val installId = request.headers[INSTALL_ID_HEADER]?.takeIf { INSTALL_ID.matches(it) }
    val refusedFor = installId?.let { installLimiter.acquire(it) } ?: addressLimiter.acquire(clientAddress())
    if (refusedFor != null) {
        tooMany(refusedFor)
        return false
    }
    return true
}

/**
 * The worker's one route. Cloud Tasks retries any answer but 2xx, with backoff, so a failure of VSP
 * or the bucket answers 503 and a request that can never succeed answers 200 with nothing done.
 */
fun Application.workerApi(preparer: StarPreparer, ready: suspend () -> Boolean) {
    install(ContentNegotiation) { json() }
    install(CallLogging)
    routing {
        get("/health") { call.respondText("ok") }
        post(WORKER_PATH) {
            val lastAttempt = isLastAttempt(call.request.headers[TASK_RETRY_COUNT_HEADER])
            val request = runCatching { starJson.decodeFromString(PrepareRequest.serializer(), call.receiveText()) }.getOrNull()
                ?: return@post call.respond(HttpStatusCode.OK, ErrorResponse("Not a prepare request; dropped."))
            if (!ready()) {
                if (lastAttempt) log.error("prepare {} {}: the photometry index never loaded", request.id, GAVE_UP)
                return@post call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("The photometry index is not loaded yet."))
            }
            val outcome = try {
                preparer.prepare(request.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (lastAttempt) {
                    log.error("prepare {} {}: {}", request.id, GAVE_UP, e.message)
                } else {
                    log.warn("prepare {} failed; Cloud Tasks will retry: {}", request.id, e.message)
                }
                return@post call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("Try again later."))
            }
            if (outcome == PrepareOutcome.NOT_ON_LIST) log.warn("prepare {}: not on the variable list; dropped", request.id)
            call.respondText(outcome.name)
        }
    }
}

const val WORKER_PATH = "/tasks/prepare-star"

/** Cloud Tasks' count of earlier attempts at a task: 0 on the first. */
const val TASK_RETRY_COUNT_HEADER = "X-CloudTasks-TaskRetryCount"

/** The queue's `--max-attempts`, as `ops/setup-photometry-preparation.sh` sets it. */
const val PREPARE_MAX_ATTEMPTS = 6

/** In the log line of a star the queue drops; the alert in `ops/setup-monitoring.sh` matches it. */
const val GAVE_UP = "gave up after $PREPARE_MAX_ATTEMPTS attempts"

/** True on the queue's last attempt, after which Cloud Tasks drops the task without a word. */
fun isLastAttempt(retryCountHeader: String?): Boolean =
    (retryCountHeader?.toIntOrNull() ?: 0) >= PREPARE_MAX_ATTEMPTS - 1

/**
 * The image worker's one route, for Pub/Sub's push subscription (`specs/image-requests.md`). Pub/Sub
 * redelivers anything but 2xx, with backoff, then dead-letters it. So a request that can never
 * succeed answers 204 as well, logged. Requests are made one at a time, whatever the instance's
 * concurrency: one request to CDS at a time, as the Sky images workflow makes them.
 */
fun Application.imageWorkerApi(maker: ObjectImageMaker) {
    val oneAtATime = Mutex()
    install(CallLogging)
    routing {
        get("/health") { call.respondText("ok") }
        post(IMAGE_REQUESTS_PATH) {
            val request = runCatching {
                val envelope = starJson.decodeFromString(PushEnvelope.serializer(), call.receiveText())
                starJson.decodeFromString(ImageRequest.serializer(), String(Base64.getDecoder().decode(envelope.message.data)))
            }.getOrElse {
                log.error("image request unreadable; dropped: {}", it.message)
                return@post call.respond(HttpStatusCode.NoContent)
            }
            request.problem()?.let {
                log.error("image request for {} can never succeed ({}); dropped", request.name, it)
                return@post call.respond(HttpStatusCode.NoContent)
            }
            try {
                val results = oneAtATime.withLock { maker.make(request.raDegrees, request.decDegrees, request.frameArcmin) }
                val gaps = results.filter { it.second == ImageOutcome.SURVEY_GAP }.map { it.first }
                log.info("images for {} ({}): {}", request.name, request.requestedBy, results.joinToString { "${it.first} ${it.second.name.lowercase()}" })
                if (gaps.isNotEmpty()) log.warn("images for {}: the survey does not cover {}", request.name, gaps)
                call.respond(HttpStatusCode.NoContent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("images for {} failed; Pub/Sub will retry: {}", request.name, e.message)
                call.respond(HttpStatusCode.InternalServerError)
            }
        }
    }
}

const val IMAGE_REQUESTS_PATH = "/v1/image-requests"

/**
 * The caller's address. Cloud Run appends the address it received the request from to
 * `X-Forwarded-For`, after anything the caller put there, so only the last entry can be trusted.
 */
private fun ApplicationCall.clientAddress(): String =
    request.headers[HttpHeaders.XForwardedFor]?.substringAfterLast(',')?.trim()?.takeIf { it.isNotEmpty() }
        ?: request.origin.remoteHost

private suspend fun ApplicationCall.tooMany(retryAfter: Duration) {
    response.header(HttpHeaders.RetryAfter, retryAfter.inWholeSeconds.coerceAtLeast(1).toString())
    respond(HttpStatusCode.TooManyRequests, ErrorResponse("Too many lookups; try again later."))
}
