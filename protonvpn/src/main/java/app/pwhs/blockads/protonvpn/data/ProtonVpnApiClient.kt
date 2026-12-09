package app.pwhs.blockads.protonvpn.data

import app.pwhs.blockads.protonvpn.crypto.ProtonSrp
import app.pwhs.blockads.protonvpn.crypto.ProtonWireGuardKeyGen
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

sealed class ProtonApiException(message: String) : Exception(message) {
    class ApiError(val code: Int, message: String) : ProtonApiException(message)
    class HumanVerificationRequired(
        val challenge: ProtonHumanVerificationChallenge,
        message: String,
    ) : ProtonApiException(message)
    class InvalidServerProof : ProtonApiException("Proton server proof verification failed")
    class Unauthorized : ProtonApiException("Proton session expired; please sign in again")
}

sealed interface ProtonLoginResult {
    data class Authenticated(val session: ProtonSession) : ProtonLoginResult
    data class RequiresTwoFactor(val pendingSession: ProtonSession) : ProtonLoginResult
}

/**
 * Ktor-based client for Proton VPN SRP-6a authentication, server discovery,
 * and persistent WireGuard key registration.
 */
class ProtonVpnApiClient(
    private val httpClient: HttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://vpn-api.proton.me"
        private const val APP_VERSION_HEADER = "android-vpn@5.22.3.0"
        private const val ACCEPT_HEADER = "application/vnd.protonmail.v1+json"
        private const val CODE_OK = 1000
        private const val CODE_HUMAN_VERIFICATION = 9001
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    suspend fun login(
        username: String,
        password: String,
        humanVerificationToken: String? = null,
        humanVerificationType: String? = null,
        existingUnauthSession: ProtonSession? = null,
    ): ProtonLoginResult {
        val trimmedUser = username.trim()
        val unauthSession = existingUnauthSession ?: run {
            val unauthResp = postJson<Map<String, String>, ProtonUnauthSessionResponse>(
                path = "/auth/v4/sessions",
                body = emptyMap(),
            )
            checkApiCode(unauthResp.code, unauthResp.error)
            ProtonSession(
                username = trimmedUser,
                uid = unauthResp.uid,
                accessToken = unauthResp.accessToken,
                refreshToken = unauthResp.refreshToken,
            )
        }

        val infoResp = postJson<ProtonAuthInfoRequest, ProtonAuthInfoResponse>(
            path = "/auth/v4/info",
            body = ProtonAuthInfoRequest(username = trimmedUser),
            session = unauthSession,
            hvToken = humanVerificationToken,
            hvType = humanVerificationType,
        )
        checkApiCode(infoResp.code, infoResp.error, infoResp.details, unauthSession)

        val proofs = ProtonSrp.generateProofs(
            version = infoResp.version,
            password = password,
            saltBase64 = infoResp.salt,
            signedModulus = infoResp.modulus,
            serverEphemeralBase64 = infoResp.serverEphemeral,
        )

        val authResp = postJson<ProtonAuthRequest, ProtonAuthResponse>(
            path = "/auth/v4",
            body = ProtonAuthRequest(
                username = trimmedUser,
                clientEphemeral = proofs.clientEphemeralBase64,
                clientProof = proofs.clientProofBase64,
                srpSession = infoResp.srpSession,
            ),
            session = unauthSession,
            hvToken = humanVerificationToken,
            hvType = humanVerificationType,
        )
        checkApiCode(authResp.code, authResp.error, authResp.details, unauthSession)

        if (authResp.serverProof != proofs.expectedServerProofBase64) {
            throw ProtonApiException.InvalidServerProof()
        }

        val baseSession = ProtonSession(
            username = trimmedUser,
            uid = authResp.uid,
            accessToken = authResp.accessToken,
            refreshToken = authResp.refreshToken,
        )

        if (authResp.requiresTotp) {
            return ProtonLoginResult.RequiresTwoFactor(baseSession)
        }

        return ProtonLoginResult.Authenticated(enrichAccountInfo(baseSession))
    }

    suspend fun submitTwoFactor(pendingSession: ProtonSession, totpCode: String): ProtonSession {
        val resp = postJson<ProtonTwoFactorRequest, ProtonApiError>(
            path = "/auth/v4/2fa",
            body = ProtonTwoFactorRequest(twoFactorCode = totpCode.trim()),
            session = pendingSession,
        )
        checkApiCode(resp.code, resp.error)
        return enrichAccountInfo(pendingSession)
    }

    suspend fun refreshSession(session: ProtonSession): ProtonSession {
        val response = httpClient.post("$baseUrl/auth/v4/refresh") {
            header("x-pm-appversion", APP_VERSION_HEADER)
            header("Accept", ACCEPT_HEADER)
            header("x-pm-uid", session.uid)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    ProtonRefreshRequest(
                        uid = session.uid,
                        refreshToken = session.refreshToken,
                    )
                )
            )
        }
        val resp = decodeResponse<ProtonRefreshResponse>(response)
        checkApiCode(resp.code, resp.error)
        if (resp.accessToken.isBlank()) {
            throw ProtonApiException.ApiError(
                code = resp.code,
                message = "Proton refresh response missing access token",
            )
        }
        return session.copy(
            uid = resp.uid.ifBlank { session.uid },
            accessToken = resp.accessToken,
            refreshToken = resp.refreshToken.ifBlank { session.refreshToken },
        )
    }

    suspend fun fetchAccountInfo(session: ProtonSession): ProtonVpnAccount {
        val resp = getJson<ProtonVpnInfoResponse>(path = "/vpn/v2", session = session)
        checkApiCode(resp.code, resp.error)
        return resp.vpn ?: ProtonVpnAccount()
    }

    suspend fun fetchLogicalServers(session: ProtonSession): List<ProtonLogicalServer> {
        // /vpn/v1/logicals includes live Load, Score, and Status inline in JSON;
        // /vpn/v2/logicals moves those fields into a separate Rust binary status file.
        val v1Servers = try {
            val response: HttpResponse = httpClient.get("$baseUrl/vpn/v1/logicals") {
                applyHeaders(session)
                parameter("WithEntriesForProtocols", "WireGuardUDP")
            }
            val parsed = decodeResponse<ProtonLogicalsResponse>(response)
            checkApiCode(parsed.code, parsed.error)
            parsed.logicalServers
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProtonApiException.Unauthorized) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (!v1Servers.isNullOrEmpty()) {
            return v1Servers
        }

        val response: HttpResponse = httpClient.get("$baseUrl/vpn/v2/logicals") {
            applyHeaders(session)
            parameter("WithEntriesForProtocols", "WireGuardUDP")
            parameter("WithState", "true")
        }
        val parsed = decodeResponse<ProtonLogicalsResponse>(response)
        checkApiCode(parsed.code, parsed.error)
        return parsed.logicalServers
    }

    suspend fun registerPersistentWireGuardKey(
        session: ProtonSession,
        deviceName: String = "BlockAds Android",
    ): ProtonSession {
        val keyMaterial = ProtonWireGuardKeyGen.generate()
        val resp = postJson<ProtonCertificateRequest, ProtonCertificateResponse>(
            path = "/vpn/v1/certificate",
            body = ProtonCertificateRequest(
                clientPublicKey = keyMaterial.ed25519PublicKeyPem,
                clientPublicKeyMode = "EC",
                deviceName = deviceName,
                mode = "persistent",
                features = emptyList(),
            ),
            session = session,
        )
        checkApiCode(resp.code, resp.error)
        return session.copy(
            x25519PrivateKey = keyMaterial.x25519PrivateKeyBase64,
            certExpiresAtEpochSec = resp.expirationTime,
        )
    }

    suspend fun logout(session: ProtonSession) {
        runCatching {
            httpClient.delete("$baseUrl/auth/v4") {
                applyHeaders(session)
            }
        }
    }

    private suspend fun enrichAccountInfo(session: ProtonSession): ProtonSession {
        val account = runCatching { fetchAccountInfo(session) }.getOrNull()
        return if (account != null) {
            session.copy(
                planTitle = account.resolvedPlanTitle,
                maxTier = account.resolvedMaxTier,
            )
        } else {
            session
        }
    }

    private suspend inline fun <reified Req, reified Res> postJson(
        path: String,
        body: Req,
        session: ProtonSession? = null,
        hvToken: String? = null,
        hvType: String? = null,
    ): Res {
        val response = httpClient.post("$baseUrl$path") {
            applyHeaders(session, hvToken, hvType)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(body))
        }
        return decodeResponse(response, session)
    }

    private suspend inline fun <reified Res> getJson(
        path: String,
        session: ProtonSession,
    ): Res {
        val response = httpClient.get("$baseUrl$path") {
            applyHeaders(session)
        }
        return decodeResponse(response, session)
    }

    private fun HttpRequestBuilder.applyHeaders(
        session: ProtonSession?,
        hvToken: String? = null,
        hvType: String? = null,
    ) {
        header("x-pm-appversion", APP_VERSION_HEADER)
        header("Accept", ACCEPT_HEADER)
        if (session != null) {
            header("x-pm-uid", session.uid)
            header("Authorization", "Bearer ${session.accessToken}")
        }
        if (!hvToken.isNullOrBlank() && !hvType.isNullOrBlank()) {
            header("x-pm-human-verification-token", hvToken)
            header("x-pm-human-verification-token-type", hvType)
        }
    }

    private suspend inline fun <reified Res> decodeResponse(
        response: HttpResponse,
        session: ProtonSession? = null,
    ): Res {
        val raw = response.bodyAsText()
        if (response.status.value == 401) {
            val err = runCatching { json.decodeFromString<ProtonApiError>(raw) }.getOrNull()
            if (err != null && err.code != 0 && err.code != 401) {
                checkApiCode(err.code, err.error, err.details, session)
            }
            throw ProtonApiException.Unauthorized()
        }
        return try {
            json.decodeFromString<Res>(raw)
        } catch (_: Exception) {
            val err = runCatching { json.decodeFromString<ProtonApiError>(raw) }.getOrNull()
            if (err != null && err.code != 0) {
                checkApiCode(err.code, err.error, err.details, session)
            }
            throw ProtonApiException.ApiError(
                response.status.value,
                err?.error?.takeIf { it.isNotBlank() } ?: "HTTP ${response.status.value}",
            )
        }
    }

    private fun checkApiCode(
        code: Int,
        error: String?,
        details: ProtonHumanVerificationDetails? = null,
        unauthSession: ProtonSession? = null,
    ) {
        if (code == CODE_OK || code == 0) return
        if (code == CODE_HUMAN_VERIFICATION) {
            val startToken = details?.humanVerificationToken.orEmpty()
            val methods = details?.humanVerificationMethods?.takeIf { it.isNotEmpty() } ?: listOf("captcha")
            throw ProtonApiException.HumanVerificationRequired(
                challenge = ProtonHumanVerificationChallenge(
                    startToken = startToken,
                    methods = methods,
                    webUrl = details?.webUrl,
                    unauthSession = unauthSession,
                ),
                message = error ?: "Human verification required by Proton.",
            )
        }
        throw ProtonApiException.ApiError(
            code = code,
            message = error?.takeIf { it.isNotBlank() } ?: "Proton API error ($code)",
        )
    }
}
