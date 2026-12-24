package com.jeffrwatts.astroplanner.backend.skyimages

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess

/**
 * Downloads a JPEG and checks it is a real image of the sky: a JPEG, at least [minBytes] (anything
 * smaller is an error page or a blank field), and no more than [maxFlatShare] of it flat (a field
 * the survey's plates do not cover, see [flatShare]).
 */
internal class ImageFetcher(
    private val client: HttpClient,
    private val minBytes: Int,
    private val maxFlatShare: Double,
) {
    /** Whether the public bucket already serves [url]. */
    suspend fun exists(url: String): Boolean = client.head(url).status == HttpStatusCode.OK

    /** The image's bytes, or null with the reason passed to [onProblem]. */
    suspend fun fetch(url: String, onProblem: (String) -> Unit): ByteArray? = try {
        val response = client.get(url)
        val body = response.bodyAsBytes()
        when {
            !response.status.isSuccess() -> null.also { onProblem("HTTP ${response.status.value}") }
            response.contentType()?.match(ContentType.Image.JPEG) != true ->
                null.also { onProblem("not a JPEG (${response.contentType()})") }
            body.size < minBytes -> null.also { onProblem("only ${body.size} bytes") }
            else -> {
                val flat = flatShare(body)
                when {
                    flat == null -> null.also { onProblem("not a readable image") }
                    flat > maxFlatShare -> null.also { onProblem("survey data missing in ${(flat * 100).toInt()}% of the field") }
                    else -> body
                }
            }
        }
    } catch (e: Exception) {
        null.also { onProblem(e.message ?: e::class.simpleName.orEmpty()) }
    }
}
