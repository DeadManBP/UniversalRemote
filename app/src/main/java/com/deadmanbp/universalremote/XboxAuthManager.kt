package com.deadmanbp.universalremote

import android.content.Context
import android.net.Uri
import android.util.Base64
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

data class XboxAuthState(
    val gamertag: String = "",
    val userhash: String = "",
    val xstsToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L
) {
    val isSignedIn: Boolean get() = refreshToken.isNotBlank() || (userhash.isNotBlank() && xstsToken.isNotBlank())
    val hasValidXsts: Boolean get() = userhash.isNotBlank() && xstsToken.isNotBlank() && System.currentTimeMillis() < (expiresAtMs - 5 * 60_000L)
}

data class SisuAuthSession(
    val deviceToken: String,
    val sessionId: String,
    val authUrl: String,
    val codeVerifier: String,
    val state: String
)

internal class XboxRequestSigner(private val keyPair: KeyPair) {
    companion object {
        private const val SIGNATURE_VERSION = 1
        private const val MAX_BODY_BYTES = 8192
        private const val EPOCH_DIFF_MS = 11644473600000L

        fun loadOrCreate(context: Context): XboxRequestSigner {
            val prefs = context.getSharedPreferences("xbox_auth", Context.MODE_PRIVATE)
            val privB64 = prefs.getString("ec_priv", null)
            val pubB64 = prefs.getString("ec_pub", null)
            if (!privB64.isNullOrBlank() && !pubB64.isNullOrBlank()) {
                val restored = runCatching {
                    val kf = KeyFactory.getInstance("EC")
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privB64, Base64.NO_WRAP)))
                    val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pubB64, Base64.NO_WRAP)))
                    KeyPair(pub, priv)
                }.getOrNull()
                if (restored != null) return XboxRequestSigner(restored)
            }
            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
            val kp = kpg.generateKeyPair()
            prefs.edit()
                .putString("ec_priv", Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP))
                .putString("ec_pub", Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP))
                .apply()
            return XboxRequestSigner(kp)
        }

        fun derToRaw64(der: ByteArray): ByteArray {
            if (der.size < 8 || der[0].toInt() != 0x30) {
                throw IllegalArgumentException("Invalid ECDSA DER signature")
            }
            var idx = 2
            if ((der[1].toInt() and 0x80) != 0) {
                idx = 2 + (der[1].toInt() and 0x7F)
            }
            if (der[idx].toInt() != 0x02) throw IllegalArgumentException("Expected INTEGER r")
            val rLen = der[idx + 1].toInt() and 0xFF
            val rBytes = der.copyOfRange(idx + 2, idx + 2 + rLen)
            idx += 2 + rLen

            if (der[idx].toInt() != 0x02) throw IllegalArgumentException("Expected INTEGER s")
            val sLen = der[idx + 1].toInt() and 0xFF
            val sBytes = der.copyOfRange(idx + 2, idx + 2 + sLen)

            val rFixed = XboxPacketUtil.bigIntToFixedBytes(BigInteger(1, rBytes), 32)
            val sFixed = XboxPacketUtil.bigIntToFixedBytes(BigInteger(1, sBytes), 32)
            return rFixed + sFixed
        }
    }

    fun proofFieldJson(): JSONObject {
        val ecPub = keyPair.public as ECPublicKey
        val xBytes = XboxPacketUtil.bigIntToFixedBytes(ecPub.w.affineX, 32)
        val yBytes = XboxPacketUtil.bigIntToFixedBytes(ecPub.w.affineY, 32)
        return JSONObject()
            .put("use", "sig")
            .put("alg", "ES256")
            .put("kty", "EC")
            .put("crv", "P-256")
            .put("x", base64UrlNoPad(xBytes))
            .put("y", base64UrlNoPad(yBytes))
    }

    fun sign(
        method: String,
        pathAndQuery: String,
        body: ByteArray = ByteArray(0),
        authorization: String = "",
        timestampMillis: Long = System.currentTimeMillis()
    ): String {
        val filetime = (timestampMillis + EPOCH_DIFF_MS) * 10000L
        val versionBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(SIGNATURE_VERSION).array()
        val tsBytes = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(filetime).array()

        val methodBytes = method.uppercase().toByteArray(Charsets.US_ASCII)
        val pathBytes = pathAndQuery.toByteArray(Charsets.US_ASCII)
        val authBytes = authorization.toByteArray(Charsets.US_ASCII)
        val bodySliceLen = minOf(body.size, MAX_BODY_BYTES)

        val totalLen = versionBytes.size + 1 + tsBytes.size + 1 +
            methodBytes.size + 1 + pathBytes.size + 1 + authBytes.size + 1 + bodySliceLen + 1
        val toSign = ByteBuffer.allocate(totalLen)
            .put(versionBytes).put(0)
            .put(tsBytes).put(0)
            .put(methodBytes).put(0)
            .put(pathBytes).put(0)
            .put(authBytes).put(0)
            .put(body, 0, bodySliceLen).put(0)
            .array()

        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(keyPair.private as PrivateKey)
        sig.update(toSign)
        val raw64 = derToRaw64(sig.sign())

        val out = ByteArray(versionBytes.size + tsBytes.size + raw64.size)
        System.arraycopy(versionBytes, 0, out, 0, versionBytes.size)
        System.arraycopy(tsBytes, 0, out, versionBytes.size, tsBytes.size)
        System.arraycopy(raw64, 0, out, versionBytes.size + tsBytes.size, raw64.size)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun base64UrlNoPad(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}

class XboxAuthManager(context: Context) {
    companion object {
        const val APP_ID = "000000004c12ae6f"
        const val TITLE_ID = "328178078"
        const val REDIRECT_URI = "ms-xal-000000004c12ae6f://auth"
        private const val SCOPE = "service::user.auth.xboxlive.com::MBI_SSL"
        private const val USER_AGENT = "XAL Android 2020.07.20200714.000"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("xbox_auth", Context.MODE_PRIVATE)
    private val signer by lazy { XboxRequestSigner.loadOrCreate(appContext) }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val deviceId: String by lazy {
        val existing = prefs.getString("device_id", null)
        if (!existing.isNullOrBlank()) return@lazy existing
        val created = "{${UUID.randomUUID()}}"
        prefs.edit().putString("device_id", created).apply()
        created
    }

    fun getState(): XboxAuthState = XboxAuthState(
        gamertag = prefs.getString("gamertag", "") ?: "",
        userhash = prefs.getString("userhash", "") ?: "",
        xstsToken = prefs.getString("xsts_token", "") ?: "",
        refreshToken = prefs.getString("refresh_token", "") ?: "",
        expiresAtMs = prefs.getLong("expires_at_ms", 0L)
    )

    fun signOut() {
        prefs.edit()
            .remove("gamertag")
            .remove("userhash")
            .remove("xsts_token")
            .remove("refresh_token")
            .remove("expires_at_ms")
            .apply()
    }

    fun startSisuAuth(): Result<SisuAuthSession> = runCatching {
        val deviceToken = requestDeviceToken()
        val randomBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val codeVerifier = Base64.encodeToString(randomBytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val challengeDigest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = Base64.encodeToString(challengeDigest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val state = Base64.encodeToString(UUID.randomUUID().toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

        val bodyJson = JSONObject()
            .put("AppId", APP_ID)
            .put("TitleId", TITLE_ID)
            .put("RedirectUri", REDIRECT_URI)
            .put("DeviceToken", deviceToken)
            .put("Sandbox", "RETAIL")
            .put("TokenType", "code")
            .put("Offers", JSONArray().put(SCOPE))
            .put("Query", JSONObject()
                .put("display", "android_phone")
                .put("code_challenge", codeChallenge)
                .put("code_challenge_method", "S256")
                .put("state", state))

        val (respJson, sessionId) = postSigned(
            url = "https://sisu.xboxlive.com/authenticate",
            pathAndQuery = "/authenticate",
            json = bodyJson,
            extraHeaders = mapOf("x-xbl-contract-version" to "1")
        )
        val authUrl = respJson.getString("MsaOauthRedirect")
        if (sessionId.isBlank() || authUrl.isBlank()) {
            error("Xbox login URL missing from SISU response")
        }
        SisuAuthSession(
            deviceToken = deviceToken,
            sessionId = sessionId,
            authUrl = authUrl,
            codeVerifier = codeVerifier,
            state = state
        )
    }

    fun completeSisuAuth(session: SisuAuthSession, redirectUrl: String): Result<XboxAuthState> = runCatching {
        val uri = Uri.parse(redirectUrl)
        val code = uri.getQueryParameter("code") ?: error("Missing authorization code")
        val returnedState = uri.getQueryParameter("state") ?: ""
        if (returnedState != session.state) {
            error("Login state mismatch")
        }

        val form = FormBody.Builder()
            .add("client_id", APP_ID)
            .add("code", code)
            .add("code_verifier", session.codeVerifier)
            .add("grant_type", "authorization_code")
            .add("redirect_uri", REDIRECT_URI)
            .add("scope", SCOPE)
            .build()

        val oauthReq = Request.Builder()
            .url("https://login.live.com/oauth20_token.srf")
            .header("User-Agent", USER_AGENT)
            .post(form)
            .build()
        val oauthJson = http.newCall(oauthReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Microsoft token exchange failed (${resp.code})")
            JSONObject(raw)
        }
        val accessToken = oauthJson.getString("access_token")
        val refreshToken = oauthJson.optString("refresh_token", "")

        authorizeWithSisu(
            deviceToken = session.deviceToken,
            sessionId = session.sessionId,
            accessToken = accessToken,
            refreshToken = refreshToken
        )
    }

    fun ensureValidTokens(): Result<XboxAuthState> = runCatching {
        val current = getState()
        if (current.hasValidXsts) return@runCatching current
        if (current.refreshToken.isBlank()) {
            error("Please sign in with your Xbox account")
        }

        val form = FormBody.Builder()
            .add("client_id", APP_ID)
            .add("refresh_token", current.refreshToken)
            .add("grant_type", "refresh_token")
            .add("redirect_uri", REDIRECT_URI)
            .add("scope", SCOPE)
            .build()

        val oauthReq = Request.Builder()
            .url("https://login.live.com/oauth20_token.srf")
            .header("User-Agent", USER_AGENT)
            .post(form)
            .build()
        val oauthJson = http.newCall(oauthReq).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Xbox session expired (${resp.code}) • Sign in again")
            JSONObject(raw)
        }
        val accessToken = oauthJson.getString("access_token")
        val newRefresh = oauthJson.optString("refresh_token", current.refreshToken)
        val deviceToken = requestDeviceToken()

        // Try SISU authorize first; fallback to user.auth + xsts.auth
        val sisuAttempt = runCatching {
            authorizeWithSisu(deviceToken, "", accessToken, newRefresh)
        }
        if (sisuAttempt.isSuccess) return@runCatching sisuAttempt.getOrThrow()

        val userReq = JSONObject()
            .put("RelyingParty", "http://auth.xboxlive.com")
            .put("TokenType", "JWT")
            .put("Properties", JSONObject()
                .put("AuthMethod", "RPS")
                .put("SiteName", "user.auth.xboxlive.com")
                .put("RpsTicket", "t=$accessToken"))
        val (userJson, _) = postSigned(
            url = "https://user.auth.xboxlive.com/user/authenticate",
            pathAndQuery = "/user/authenticate",
            json = userReq,
            extraHeaders = mapOf("x-xbl-contract-version" to "1")
        )
        val userToken = userJson.getString("Token")

        val xstsReq = JSONObject()
            .put("RelyingParty", "http://xboxlive.com")
            .put("TokenType", "JWT")
            .put("Properties", JSONObject()
                .put("SandboxId", "RETAIL")
                .put("DeviceToken", deviceToken)
                .put("UserTokens", JSONArray().put(userToken)))
        val (xstsJson, _) = postSigned(
            url = "https://xsts.auth.xboxlive.com/xsts/authorize",
            pathAndQuery = "/xsts/authorize",
            json = xstsReq,
            extraHeaders = mapOf("x-xbl-contract-version" to "1")
        )
        saveAndReturnXsts(xstsJson, newRefresh, current.gamertag)
    }

    private fun authorizeWithSisu(
        deviceToken: String,
        sessionId: String,
        accessToken: String,
        refreshToken: String
    ): XboxAuthState {
        val authBody = JSONObject()
            .put("AccessToken", "t=$accessToken")
            .put("AppId", APP_ID)
            .put("DeviceToken", deviceToken)
            .put("Sandbox", "RETAIL")
            .put("SiteName", "user.auth.xboxlive.com")
            .put("ProofKey", signer.proofFieldJson())
        if (sessionId.isNotBlank()) {
            authBody.put("SessionId", sessionId)
        }
        val (authJson, _) = postSigned(
            url = "https://sisu.xboxlive.com/authorize",
            pathAndQuery = "/authorize",
            json = authBody
        )
        val xstsObj = authJson.getJSONObject("AuthorizationToken")
        return saveAndReturnXsts(xstsObj, refreshToken, getState().gamertag)
    }

    private fun saveAndReturnXsts(
        xstsObj: JSONObject,
        refreshToken: String,
        fallbackGamertag: String
    ): XboxAuthState {
        val xstsToken = xstsObj.getString("Token")
        val xui = xstsObj.getJSONObject("DisplayClaims").getJSONArray("xui").getJSONObject(0)
        val userhash = xui.getString("uhs")
        val gamertag = xui.optString("gtg", "").ifBlank { fallbackGamertag }
        val notAfter = xstsObj.optString("NotAfter", "")
        val expiresAtMs = runCatching { Instant.parse(notAfter).toEpochMilli() }
            .getOrDefault(System.currentTimeMillis() + 3600_000L)

        prefs.edit()
            .putString("gamertag", gamertag)
            .putString("userhash", userhash)
            .putString("xsts_token", xstsToken)
            .putString("refresh_token", refreshToken)
            .putLong("expires_at_ms", expiresAtMs)
            .apply()

        return XboxAuthState(
            gamertag = gamertag,
            userhash = userhash,
            xstsToken = xstsToken,
            refreshToken = refreshToken,
            expiresAtMs = expiresAtMs
        )
    }

    private fun requestDeviceToken(): String {
        val bodyJson = JSONObject()
            .put("RelyingParty", "http://auth.xboxlive.com")
            .put("TokenType", "JWT")
            .put("Properties", JSONObject()
                .put("AuthMethod", "ProofOfPossession")
                .put("Id", deviceId)
                .put("DeviceType", "Android")
                .put("Version", "8.0.0")
                .put("ProofKey", signer.proofFieldJson()))

        val (json, _) = postSigned(
            url = "https://device.auth.xboxlive.com/device/authenticate",
            pathAndQuery = "/device/authenticate",
            json = bodyJson,
            extraHeaders = mapOf("x-xbl-contract-version" to "1")
        )
        return json.getString("Token")
    }

    private fun postSigned(
        url: String,
        pathAndQuery: String,
        json: JSONObject,
        extraHeaders: Map<String, String> = emptyMap()
    ): Pair<JSONObject, String> {
        val bodyBytes = json.toString().toByteArray(Charsets.UTF_8)
        val signature = signer.sign("POST", pathAndQuery, bodyBytes, "")
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Signature", signature)
            .post(bodyBytes.toRequestBody(JSON_MEDIA))
        for ((k, v) in extraHeaders) {
            reqBuilder.header(k, v)
        }
        http.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("Xbox Live HTTP ${resp.code}: ${raw.take(160)}")
            }
            val sessionId = resp.header("X-SessionId").orEmpty()
            return JSONObject(raw) to sessionId
        }
    }
}
