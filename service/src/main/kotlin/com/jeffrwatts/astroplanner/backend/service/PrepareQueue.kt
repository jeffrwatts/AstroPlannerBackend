package com.jeffrwatts.astroplanner.backend.service

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

enum class EnqueueResult {
    QUEUED,

    /** A task of that name exists, or ran recently: the work is already asked for. */
    ALREADY_QUEUED,
}

/** The throttled queue of star preparations (backend ADR 0008: `aavso-chart-requests`), which the photometry worker drains. */
fun interface PrepareQueue {
    /** Asks for [starId] to be prepared; [taskName] makes repeated asks one task. */
    suspend fun enqueue(taskName: String, starId: String): EnqueueResult
}

/**
 * Cloud Tasks over its REST API. Each task posts `{"id": …}` to the worker, signed with an OIDC token
 * for [invokerAccount], which alone may call the private worker. The queue's own settings (one at a
 * time, one every 20 seconds) pace AAVSO, whatever runs here.
 */
class CloudTasksQueue(
    private val client: HttpClient,
    private val tokens: AccessTokens,
    /** `projects/<p>/locations/<l>/queues/<q>`. */
    private val queue: String,
    private val workerUrl: String,
    private val invokerAccount: String,
) : PrepareQueue {

    override suspend fun enqueue(taskName: String, starId: String): EnqueueResult {
        val payload = Base64.getEncoder().encodeToString(starJson.encodeToString(PrepareRequest.serializer(), PrepareRequest(starId)).toByteArray())
        val body = buildJsonObject {
            putJsonObject("task") {
                put("name", "$queue/tasks/$taskName")
                putJsonObject("httpRequest") {
                    put("url", "$workerUrl$WORKER_PATH")
                    put("httpMethod", "POST")
                    putJsonObject("headers") { put("Content-Type", "application/json") }
                    put("body", payload)
                    putJsonObject("oidcToken") {
                        put("serviceAccountEmail", invokerAccount)
                        put("audience", workerUrl)
                    }
                }
            }
        }
        val response = client.post("https://cloudtasks.googleapis.com/v2/$queue/tasks") {
            bearerAuth(tokens.token())
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        return when {
            response.status.isSuccess() -> EnqueueResult.QUEUED
            response.status == HttpStatusCode.Conflict -> EnqueueResult.ALREADY_QUEUED
            else -> error("enqueue $taskName: HTTP ${response.status.value} ${response.bodyAsText().take(200)}")
        }
    }
}

/** For local runs and tests. */
class InMemoryPrepareQueue : PrepareQueue {
    val tasks = ConcurrentHashMap<String, String>()

    override suspend fun enqueue(taskName: String, starId: String) =
        if (tasks.putIfAbsent(taskName, starId) == null) EnqueueResult.QUEUED else EnqueueResult.ALREADY_QUEUED
}
