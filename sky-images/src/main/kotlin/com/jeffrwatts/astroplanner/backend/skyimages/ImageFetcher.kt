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
 * Why a fetch gave no image. [surveyGap]: the image came back but the survey's plates do not cover
 * enough of the field, which a retry will not change (unlike a timeout or a server error).
 */
internal data class FetchProblem(val message: String, val surveyGap: Boolean = false) {
    override fun toString() = message
}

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
    suspend fun fetch(url: String, onProblem: (FetchProblem) -> Unit): ByteArray? = try {
        val response = client.get(url)
        val body = response.bodyAsBytes()
        when {
            !response.status.isSuccess() -> null.also { onProblem(FetchProblem("HTTP ${response.status.value}")) }
            response.contentType()?.match(ContentType.Image.JPEG) != true ->
                null.also { onProblem(FetchProblem("not a JPEG (${response.contentType()})")) }
            body.size < minBytes -> null.also { onProblem(FetchProblem("only ${body.size} bytes")) }
            else -> {
                val flat = flatShare(body)
                when {
                    flat == null -> null.also { onProblem(FetchProblem("not a readable image")) }
                    flat > maxFlatShare -> null.also { onProblem(FetchProblem("survey data missing in ${(flat * 100).toInt()}% of the field", surveyGap = true)) }
                    else -> body
                }
            }
        }
    } catch (e: Exception) {
        null.also { onProblem(FetchProblem(e.message ?: e::class.simpleName.orEmpty())) }
    }
}
