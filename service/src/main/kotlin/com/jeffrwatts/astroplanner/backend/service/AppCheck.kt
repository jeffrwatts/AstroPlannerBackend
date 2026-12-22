package com.jeffrwatts.astroplanner.backend.service

import com.auth0.jwk.JwkProviderBuilder
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.RSAKeyProvider
import java.net.URI
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit

sealed interface AppCheckResult {
    /** A token Firebase issued to one of our apps; [appId] names which app. */
    data class Valid(val appId: String) : AppCheckResult
    data object Missing : AppCheckResult
    data class Invalid(val reason: String) : AppCheckResult
}

fun interface AppCheckVerifier {
    fun verify(token: String?): AppCheckResult
}

/**
 * Verifies Firebase App Check tokens (`X-Firebase-AppCheck`) as Firebase documents for custom
 * backends: an RS256 JWT signed with one of Firebase's published keys, issued by
 * `https://firebaseappcheck.googleapis.com/<project number>`, for audience `projects/<project number>`.
 * Keys are fetched from Firebase's JWKS endpoint and cached.
 */
class FirebaseAppCheckVerifier(
    projectNumber: String,
    keys: RSAKeyProvider = firebaseKeys(),
) : AppCheckVerifier {
    private val verifier = JWT.require(Algorithm.RSA256(keys))
        .withIssuer("https://firebaseappcheck.googleapis.com/$projectNumber")
        .withAnyOfAudience("projects/$projectNumber")
        .build()

    override fun verify(token: String?): AppCheckResult {
        if (token.isNullOrBlank()) return AppCheckResult.Missing
        return try {
            AppCheckResult.Valid(verifier.verify(token).subject)
        } catch (e: Exception) {
            AppCheckResult.Invalid(e.message ?: e::class.simpleName.orEmpty())
        }
    }

    companion object {
        const val HEADER = "X-Firebase-AppCheck"
        private const val JWKS_URL = "https://firebaseappcheck.googleapis.com/v1/jwks"

        fun firebaseKeys(): RSAKeyProvider {
            val jwks = JwkProviderBuilder(URI(JWKS_URL).toURL())
                .cached(10, 6, TimeUnit.HOURS)
                .rateLimited(10, 1, TimeUnit.MINUTES)
                .build()
            return object : RSAKeyProvider {
                override fun getPublicKeyById(keyId: String) = jwks.get(keyId).publicKey as RSAPublicKey
                override fun getPrivateKey(): RSAPrivateKey? = null
                override fun getPrivateKeyId(): String? = null
            }
        }
    }
}
