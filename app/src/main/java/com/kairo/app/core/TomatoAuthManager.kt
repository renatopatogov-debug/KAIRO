package com.kairo.app.core

import android.content.Context
import android.os.Build
import com.kairo.app.providers.TomatoParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

@Serializable
data class TomatoSessionData(
    val mode: String = "manual", // "v3" | "manual"
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val deviceModel: String = "",
    val fingerprint: String = "",
    val userName: String? = null,
    val userEmail: String? = null,
    val suspendedUntilMs: Long = 0L,
)

data class TomatoAccountState(
    val isConnected: Boolean = false,
    val userName: String? = null,
    val userEmail: String? = null,
    val mode: String = "manual",
    val suspendedUntilMs: Long = 0L,
) {
    fun isSuspended(nowMs: Long = System.currentTimeMillis()): Boolean =
        suspendedUntilMs > nowMs

    val displayLabel: String
        get() = userName?.takeIf { it.isNotBlank() }
            ?: userEmail?.takeIf { it.isNotBlank() }
            ?: if (isConnected) "Conta Tomato" else "Desconectado"
}

data class TomatoAuthOutcome(
    val ok: Boolean,
    val message: String,
    val state: TomatoAccountState = TomatoAccountState(),
)

/**
 * Pure-Kotlin auth helpers & DTO parsers for Tomato (JVM-tested).
 */
object TomatoAuthHelper {
    const val HCAPTCHA_SITEKEY = "d0706611-1d89-4b8c-af79-3caf0f14feba"
    const val APP_VERSION = "1.4.3"
    const val TOMATO_UA = "okhttp/4.11.0"
    const val BAN_SUSPEND_MS = 24L * 60L * 60L * 1000L

    val BASES = listOf(
        "https://prod-api.tomatoanimes.com",
        "https://edge.betomato.com",
        "https://beta-api.tomatoanimes.com",
    )

    fun generateRefreshToken(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun buildFingerprint(release: String, manufacturer: String, model: String): String {
        val rel = release.trim().ifBlank { "14" }
        val mfg = manufacturer.trim().lowercase().ifBlank { "android" }
        val mod = model.trim().ifBlank { "KAIRO" }
        return "$rel/$mfg/$mod"
    }

    fun isBannedResponse(rawBody: String): Boolean {
        if (rawBody.isBlank()) return false
        val obj = runCatching { KairoJson.parseToJsonElement(rawBody) as? JsonObject }.getOrNull()
        val code = obj?.get("status_code")?.jsonPrimitive?.intOrNull
        if (code == 12) return true
        val msg = obj?.get("message")?.jsonPrimitive?.contentOrNull
            ?: (obj?.get("error") as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
        if (msg?.contains("banned", ignoreCase = true) == true) return true
        return rawBody.contains("\"status_code\":12") || rawBody.contains("Banned user", ignoreCase = true)
    }

    fun parseTokenLoginUser(rawBody: String): String? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawBody) as? JsonObject }.getOrNull() ?: return null
        val code = obj["status_code"]?.jsonPrimitive?.intOrNull
        if (code != 4) return null
        return obj["user_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Usuário Tomato"
    }

    fun parseV3Auth(rawBody: String, nowMs: Long = System.currentTimeMillis()): Triple<String, Long, Pair<String?, String?>?>? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawBody) as? JsonObject }.getOrNull() ?: return null
        val access = obj["access_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val expiresInSec = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 1800L
        val expMs = nowMs + (expiresInSec.coerceAtLeast(60L) * 1000L)
        val acc = obj["account"] as? JsonObject
        val userPair = if (acc != null) {
            acc["user_name"]?.jsonPrimitive?.contentOrNull to acc["user_email"]?.jsonPrimitive?.contentOrNull
        } else null
        return Triple(access, expMs, userPair)
    }

    fun parseV3RotatedRefresh(rawBody: String): String? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawBody) as? JsonObject }.getOrNull() ?: return null
        return obj["refresh_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    fun parseErrorMessage(rawBody: String): String? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawBody) as? JsonObject }.getOrNull() ?: return null
        val errObj = obj["error"] as? JsonObject
        return errObj?.get("message")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}

class TomatoBannedException(message: String = "Token Tomato banido (suspenso por 24h).") : Exception(message)

class TomatoAuthManager(
    context: Context,
    private val http: KairoHttpClient,
) {
    private val prefs = context.getSharedPreferences("kairo_tomato_session", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val authMutex = Mutex()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val tomatoHttp = http.directOkHttp.newBuilder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var session: TomatoSessionData = loadStoredSession()

    private val _state = MutableStateFlow(session.toAccountState())
    val state: StateFlow<TomatoAccountState> = _state.asStateFlow()

    private fun defaultFingerprint(): String = TomatoAuthHelper.buildFingerprint(
        release = Build.VERSION.RELEASE ?: "14",
        manufacturer = Build.MANUFACTURER ?: "android",
        model = Build.MODEL ?: "KAIRO",
    )

    private fun TomatoSessionData.toAccountState(): TomatoAccountState = TomatoAccountState(
        isConnected = accessToken.isNotBlank(),
        userName = userName,
        userEmail = userEmail,
        mode = mode,
        suspendedUntilMs = suspendedUntilMs,
    )

    private fun loadStoredSession(): TomatoSessionData {
        val raw = prefs.getString("session", "").orEmpty()
        if (raw.isBlank()) return TomatoSessionData()
        val dec = KairoSecretVault.decrypt(raw)
        if (dec.isBlank()) return TomatoSessionData()
        return runCatching { KairoJson.decodeFromString<TomatoSessionData>(dec) }
            .getOrDefault(TomatoSessionData())
    }

    private fun persistSession(next: TomatoSessionData) {
        session = next
        _state.value = next.toAccountState()
        if (next.accessToken.isBlank() && next.suspendedUntilMs <= 0L) {
            prefs.edit().clear().apply()
            return
        }
        val json = KairoJson.encodeToString(next)
        val encrypted = KairoSecretVault.encrypt(json)
        if (encrypted != null) {
            prefs.edit().putString("session", encrypted).apply()
        }
    }

    fun isUsable(): Boolean {
        val cur = session
        return cur.accessToken.isNotBlank() && !cur.toAccountState().isSuspended()
    }

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): String? = authMutex.withLock {
        val cur = session
        val now = System.currentTimeMillis()
        if (cur.suspendedUntilMs > now) return@withLock null
        if (cur.accessToken.isBlank()) return@withLock null

        val shouldRefresh = cur.mode == "v3" &&
            cur.refreshToken.isNotBlank() &&
            (forceRefresh || cur.expiresAtMs <= now + 120_000L)

        if (!shouldRefresh) return@withLock cur.accessToken

        val refreshed = refreshV3Locked(cur)
        refreshed?.accessToken ?: if (!forceRefresh && cur.expiresAtMs > now) cur.accessToken else null
    }

    private suspend fun postRawAcrossBases(path: String, bodyJson: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        var lastCode = 0
        var lastBody = ""
        for (base in TomatoAuthHelper.BASES) {
            val req = Request.Builder()
                .url("$base$path")
                .post(bodyJson.toRequestBody(jsonMedia))
                .header("User-Agent", TomatoAuthHelper.TOMATO_UA)
                .header("Accept", "application/json")
                .header("request-time", System.currentTimeMillis().toString())
                .build()
            try {
                tomatoHttp.newCall(req).execute().use { res ->
                    val txt = res.body?.string().orEmpty()
                    if (res.code in 200..499) return@withContext res.code to txt
                    lastCode = res.code
                    lastBody = txt
                }
            } catch (t: Throwable) {
                KairoDiagnosticLog.record("TOMATO_AUTH", "Falha $base$path", t)
            }
        }
        lastCode to lastBody
    }

    private suspend fun refreshV3Locked(cur: TomatoSessionData): TomatoSessionData? {
        val payload = buildJsonObject {
            put("refresh_token", cur.refreshToken)
            put("device_model", cur.deviceModel.ifBlank { Build.MODEL ?: "KAIRO" })
        }.toString()
        val (code, body) = postRawAcrossBases("/v3/auth/refresh", payload)
        if (TomatoAuthHelper.isBannedResponse(body)) {
            markBannedInternal()
            return null
        }
        if (code !in 200..299) {
            KairoDiagnosticLog.record("TOMATO_AUTH", "Refresh v3 HTTP $code")
            return null
        }
        val parsed = TomatoAuthHelper.parseV3Auth(body) ?: return null
        val rotatedRefresh = TomatoAuthHelper.parseV3RotatedRefresh(body) ?: cur.refreshToken
        val updated = cur.copy(
            accessToken = parsed.first,
            expiresAtMs = parsed.second,
            refreshToken = rotatedRefresh,
            suspendedUntilMs = 0L,
        )
        persistSession(updated)
        return updated
    }

    suspend fun loginWithV3(
        email: String,
        password: String,
        hcaptchaToken: String,
    ): TomatoAuthOutcome = authMutex.withLock {
        val cleanEmail = email.trim()
        val cleanPass = password
        val cleanCaptcha = hcaptchaToken.trim()
        if (cleanEmail.isBlank() || cleanPass.isBlank()) {
            return@withLock TomatoAuthOutcome(false, "Preencha e-mail e senha.", session.toAccountState())
        }
        if (cleanCaptcha.isBlank()) {
            return@withLock TomatoAuthOutcome(false, "Complete o hCaptcha antes de entrar.", session.toAccountState())
        }

        val fp = defaultFingerprint()
        val model = (Build.MODEL ?: "KAIRO").trim()
        val refresh = TomatoAuthHelper.generateRefreshToken()
        val payload = buildJsonObject {
            put("email", cleanEmail)
            put("password", cleanPass)
            put("verification", cleanCaptcha)
            put("fingerprint", fp)
            put("device_model", model)
            put("refresh_token", refresh)
        }.toString()

        val (code, body) = postRawAcrossBases("/v3/auth/login", payload)
        if (TomatoAuthHelper.isBannedResponse(body)) {
            markBannedInternal()
            return@withLock TomatoAuthOutcome(false, "Conta Tomato banida (status_code 12).", session.toAccountState())
        }
        val parsed = TomatoAuthHelper.parseV3Auth(body)
        if (code in 200..299 && parsed != null) {
            val rotated = TomatoAuthHelper.parseV3RotatedRefresh(body) ?: refresh
            val next = TomatoSessionData(
                mode = "v3",
                accessToken = parsed.first,
                refreshToken = rotated,
                expiresAtMs = parsed.second,
                deviceModel = model,
                fingerprint = fp,
                userName = parsed.third?.first,
                userEmail = parsed.third?.second ?: cleanEmail,
                suspendedUntilMs = 0L,
            )
            persistSession(next)
            TomatoParser.invalidateCaches(http)
            return@withLock TomatoAuthOutcome(true, "Conta Tomato conectada (${next.toAccountState().displayLabel})!", next.toAccountState())
        }
        val errMsg = TomatoAuthHelper.parseErrorMessage(body)
            ?: if (code == 429) "Muitas tentativas. Aguarde alguns instantes." else "Falha no login Tomato (HTTP $code)."
        TomatoAuthOutcome(false, errMsg, session.toAccountState())
    }

    suspend fun connectManualToken(rawToken: String): TomatoAuthOutcome = authMutex.withLock {
        val clean = rawToken.trim().removePrefix("Bearer ").trim()
        if (clean.length < 16) {
            return@withLock TomatoAuthOutcome(false, "Token inválido ou curto demais.", session.toAccountState())
        }
        val fp = defaultFingerprint()
        val payload = buildJsonObject {
            put("token", clean)
            put("fingerprint", fp)
        }.toString()
        val (code, body) = postRawAcrossBases("/tokenlogin/", payload)
        if (TomatoAuthHelper.isBannedResponse(body)) {
            markBannedInternal()
            return@withLock TomatoAuthOutcome(false, "Token banido pela Tomato (status_code 12).", session.toAccountState())
        }
        val userName = TomatoAuthHelper.parseTokenLoginUser(body)
        if (code in 200..299 && userName != null) {
            val next = TomatoSessionData(
                mode = "manual",
                accessToken = clean,
                refreshToken = "",
                expiresAtMs = 0L,
                deviceModel = (Build.MODEL ?: "KAIRO").trim(),
                fingerprint = fp,
                userName = userName,
                suspendedUntilMs = 0L,
            )
            persistSession(next)
            TomatoParser.invalidateCaches(http)
            return@withLock TomatoAuthOutcome(true, "Token Tomato validado ($userName)!", next.toAccountState())
        }
        val msg = TomatoAuthHelper.parseErrorMessage(body) ?: "Token rejeitado pela Tomato (HTTP $code)."
        TomatoAuthOutcome(false, msg, session.toAccountState())
    }

    suspend fun testSession(): TomatoAuthOutcome {
        val cur = session
        if (cur.accessToken.isBlank()) {
            return TomatoAuthOutcome(false, "Nenhuma conta Tomato conectada.", cur.toAccountState())
        }
        val token = getValidAccessToken(forceRefresh = cur.mode == "v3")
        if (token.isNullOrBlank()) {
            val nowState = session.toAccountState()
            return TomatoAuthOutcome(
                false,
                if (nowState.isSuspended()) "Sessão suspensa por 24h após banimento (status_code 12)."
                else "Não foi possível renovar a sessão Tomato.",
                nowState,
            )
        }
        val payload = buildJsonObject {
            put("token", token)
            put("fingerprint", cur.fingerprint.ifBlank { defaultFingerprint() })
        }.toString()
        val (code, body) = postRawAcrossBases("/tokenlogin/", payload)
        if (TomatoAuthHelper.isBannedResponse(body)) {
            markBanned()
            return TomatoAuthOutcome(false, "Token banido pela Tomato (suspenso 24h).", session.toAccountState())
        }
        val userName = TomatoAuthHelper.parseTokenLoginUser(body)
        return if (cur.mode == "v3" || (code in 200..299 && userName != null)) {
            val updated = session.copy(userName = userName ?: session.userName, suspendedUntilMs = 0L)
            persistSession(updated)
            TomatoAuthOutcome(true, "Conexão Tomato OK · ${updated.toAccountState().displayLabel}", updated.toAccountState())
        } else {
            TomatoAuthOutcome(false, "Token expirado ou inválido (HTTP $code).", session.toAccountState())
        }
    }

    suspend fun markBanned() = authMutex.withLock {
        markBannedInternal()
    }

    private fun markBannedInternal() {
        val until = System.currentTimeMillis() + TomatoAuthHelper.BAN_SUSPEND_MS
        val updated = session.copy(suspendedUntilMs = until)
        persistSession(updated)
        KairoDiagnosticLog.record("TOMATO_AUTH", "Conta suspensa por 24h após status_code 12")
    }

    fun signOut() {
        persistSession(TomatoSessionData())
        TomatoParser.invalidateCaches(http)
    }
}
