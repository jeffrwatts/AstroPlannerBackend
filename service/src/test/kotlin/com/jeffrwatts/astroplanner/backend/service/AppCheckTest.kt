package com.jeffrwatts.astroplanner.backend.service

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.RSAKeyProvider
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AppCheckTest {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val keys = object : RSAKeyProvider {
        override fun getPublicKeyById(keyId: String) = if (keyId == "k1") pair.public as RSAPublicKey else error("unknown key $keyId")
        override fun getPrivateKey(): RSAPrivateKey? = null
        override fun getPrivateKeyId(): String? = null
    }
    private val verifier = FirebaseAppCheckVerifier("662528039437", keys)

    private fun token(
        issuer: String = "https://firebaseappcheck.googleapis.com/662528039437",
        audience: Array<String> = arrayOf("projects/662528039437", "projects/astroplanner-backend"),
        expiresInSeconds: Long = 3600,
        signWith: RSAPrivateKey = pair.private as RSAPrivateKey,
    ) = JWT.create()
        .withKeyId("k1")
        .withIssuer(issuer)
        .withAudience(*audience)
        .withSubject("1:662528039437:android:abc")
        .withExpiresAt(Date(System.currentTimeMillis() + expiresInSeconds * 1000))
        .sign(Algorithm.RSA256(null, signWith))

    @Test
    fun acceptsATokenFirebaseIssuedForThisProject() {
        assertEquals(AppCheckResult.Valid("1:662528039437:android:abc"), verifier.verify(token()))
    }

    @Test
    fun refusesEverythingElse() {
        assertEquals(AppCheckResult.Missing, verifier.verify(null))
        assertIs<AppCheckResult.Invalid>(verifier.verify("not a jwt"))
        assertIs<AppCheckResult.Invalid>(verifier.verify(token(issuer = "https://firebaseappcheck.googleapis.com/1")))
        assertIs<AppCheckResult.Invalid>(verifier.verify(token(audience = arrayOf("projects/1"))))
        assertIs<AppCheckResult.Invalid>(verifier.verify(token(expiresInSeconds = -60)))
        assertIs<AppCheckResult.Invalid>(verifier.verify(token(signWith = other.private as RSAPrivateKey)))
    }
}
