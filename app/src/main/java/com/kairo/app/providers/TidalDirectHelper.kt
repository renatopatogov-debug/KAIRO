package com.kairo.app.providers

import android.content.Context
import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.KairoSecretVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.Request
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@Serializable
data class TidalSessionData(
    val clientSecret: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val userId: String = "",
    val countryCode: String = "BR",
)

data class TidalAuthState(
    val isConfigured: Boolean = false,
    val isConnected: Boolean = false,
    val clientLabel: String = "",
    val countryCode: String = "",
)

data class TidalDeviceAuth(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val intervalSec: Int,
    val expiresAtMs: Long,
)

sealed class TidalPollResult {
    data object Pending : TidalPollResult()
    data object SlowDown : TidalPollResult()
    data class Done(val session: TidalSessionData) : TidalPollResult()
    data object Expired : TidalPollResult()
    data object Denied : TidalPollResult()
    data class Error(val message: String) : TidalPollResult()
}

data class TidalCheckResult(
    val ok: Boolean,
    val message: String,
)

/**
 * Auth TIDAL (device flow RFC 8628) para a RESERVA FINAL de áudio.
 * Mesmo padrão do TomatoAuthManager: credenciais (clientSecret) e tokens cifrados
 * no KairoSecretVault (AES/GCM no Keystore), refresh automático.
 * As credenciais (developer.tidal.com) vêm dos Ajustes — nunca hardcoded.
 */
class TidalAuthManager(context: Context, private val http: KairoHttpClient) {

    private val prefs = context.getSharedPreferences("kairo_tidal_session", Context.MODE_PRIVATE)
    private val authMutex = Mutex()
    private val tidalHttp = http.directOkHttp.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var clientId: String = prefs.getString("client_id", "").orEmpty()

    @Volatile
    private var session: TidalSessionData = loadSession()

    private val _state = MutableStateFlow(toState())
    val state: StateFlow<TidalAuthState> = _state.asStateFlow()

    private fun toState(): TidalAuthState {
        val configured = clientId.isNotBlank() && session.clientSecret.isNotBlank()
        val connected = session.accessToken.isNotBlank() &&
            (session.expiresAtMs > System.currentTimeMillis() || session.refreshToken.isNotBlank())
        return TidalAuthState(
            isConfigured = configured,
            isConnected = connected,
            clientLabel = TidalDirectHelper.maskClientId(clientId),
            countryCode = session.countryCode,
        )
    }

    private fun loadSession(): TidalSessionData {
        val raw = prefs.getString("session", "").orEmpty()
        if (raw.isBlank()) return TidalSessionData()
        val dec = KairoSecretVault.decrypt(raw)
        if (dec.isBlank()) return TidalSessionData()
        return runCatching { KairoJson.decodeFromString<TidalSessionData>(dec) }
            .getOrDefault(TidalSessionData())
    }

    private fun persist(next: TidalSessionData): Boolean {
        if (next.clientSecret.isBlank() && next.accessToken.isBlank()) {
            session = next
            prefs.edit().remove("session").apply()
            _state.value = toState()
            return true
        }
        val enc = KairoSecretVault.encrypt(KairoJson.encodeToString(next)) ?: return false
        prefs.edit().putString("session", enc).apply()
        session = next
        _state.value = toState()
        return true
    }

    /** Chamado pelos Ajustes quando o usuário salva as credenciais do próprio app TIDAL. */
    fun saveCredentials(id: String, secret: String): Boolean {
        val cleanId = id.trim()
        val cleanSecret = secret.trim()
        if (cleanId.isBlank() || cleanSecret.isBlank()) return false
        val appChanged = clientId.isNotBlank() && clientId != cleanId
        val nextSession = if (appChanged) {
            TidalSessionData(clientSecret = cleanSecret)
        } else {
            session.copy(clientSecret = cleanSecret)
        }
        val saved = persist(nextSession)
        if (!saved) {
            KairoDiagnosticLog.record("TIDAL", "Falha ao criptografar credenciais no cofre do aparelho")
            return false
        }
        clientId = cleanId
        prefs.edit().putString("client_id", cleanId).apply()
        _state.value = toState()
        return true
    }

    fun currentClientId(): String = clientId

    fun isConfigured(): Boolean = clientId.isNotBlank() && session.clientSecret.isNotBlank()

    /** Desconecta a sessão mantendo as credenciais salvas no cofre. */
    fun signOut() {
        persist(TidalSessionData(clientSecret = session.clientSecret))
    }

    /** Remove sessão e credenciais salvas. */
    fun clearCredentials() {
        clientId = ""
        prefs.edit().clear().apply()
        session = TidalSessionData()
        _state.value = toState()
    }

    /** Passo 1 do device flow: pede o deviceCode e devolve o link/código para o usuário aprovar. */
    suspend fun startDeviceAuth(): TidalDeviceAuth? = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext null
        val form = FormBody.Builder().add("client_id", clientId).build()
        val req = Request.Builder()
            .url("${TidalDirectHelper.AUTH_BASE}/device_authorization")
            .post(form)
            .header("User-Agent", TidalDirectHelper.TIDAL_UA)
            .header("Accept", "application/json")
            .build()
        try {
            tidalHttp.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    KairoDiagnosticLog.record("TIDAL", "device_authorization HTTP ${res.code}")
                    return@use null
                }
                TidalDirectHelper.parseDeviceAuth(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KairoDiagnosticLog.record("TIDAL", "Falha ao iniciar device flow", e)
            null
        }
    }

    /**
     * Passo 2: uma consulta ao endpoint de token. A UI chama em loop respeitando o intervalo,
     * sem segurar [authMutex] durante a espera.
     */
    suspend fun pollDeviceAuth(deviceCode: String): TidalPollResult = withContext(Dispatchers.IO) {
        val secret = session.clientSecret
        if (clientId.isBlank() || secret.isBlank()) {
            return@withContext TidalPollResult.Error("Salve Client ID e Client Secret antes de conectar.")
        }
        val form = FormBody.Builder()
            .add("grant_type", TidalDirectHelper.DEVICE_GRANT)
            .add("device_code", deviceCode)
            .add("client_id", clientId)
            .add("client_secret", secret)
            .build()
        val req = Request.Builder()
            .url("${TidalDirectHelper.AUTH_BASE}/token")
            .post(form)
            .header("User-Agent", TidalDirectHelper.TIDAL_UA)
            .header("Accept", "application/json")
            .build()
        try {
            tidalHttp.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                val obj = runCatching { KairoJson.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: return@use TidalPollResult.Error("Resposta inválida do TIDAL (HTTP ${res.code})")
                when (val error = obj["error"]?.jsonPrimitive?.contentOrNull) {
                    "authorization_pending" -> TidalPollResult.Pending
                    "slow_down" -> TidalPollResult.SlowDown
                    "expired_token" -> TidalPollResult.Expired
                    "access_denied" -> TidalPollResult.Denied
                    null -> {
                        val parsed = TidalDirectHelper.parseTokenResponse(body)
                            ?: return@use TidalPollResult.Error("TIDAL sem access_token (HTTP ${res.code})")
                        val done = parsed.copy(clientSecret = secret)
                        if (!persist(done)) {
                            return@use TidalPollResult.Error("Não foi possível salvar a sessão no cofre do aparelho.")
                        }
                        TidalPollResult.Done(done)
                    }
                    else -> TidalPollResult.Error("TIDAL: $error")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KairoDiagnosticLog.record("TIDAL", "Falha no polling de token", e)
            TidalPollResult.Error("Falha de rede no TIDAL")
        }
    }

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): String? = authMutex.withLock {
        val cur = session
        val now = System.currentTimeMillis()
        if (cur.accessToken.isBlank()) return@withLock null
        if (!forceRefresh && cur.expiresAtMs > now + 120_000L) return@withLock cur.accessToken
        if (cur.refreshToken.isBlank() || clientId.isBlank() || cur.clientSecret.isBlank()) {
            return@withLock if (!forceRefresh && cur.expiresAtMs > now) cur.accessToken else null
        }

        val refreshed = withContext(Dispatchers.IO) {
            val form = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", cur.refreshToken)
                .add("client_id", clientId)
                .add("client_secret", cur.clientSecret)
                .build()
            val req = Request.Builder()
                .url("${TidalDirectHelper.AUTH_BASE}/token")
                .post(form)
                .header("User-Agent", TidalDirectHelper.TIDAL_UA)
                .header("Accept", "application/json")
                .build()
            try {
                tidalHttp.newCall(req).execute().use { res ->
                    val body = res.body?.string().orEmpty()
                    if (!res.isSuccessful) {
                        KairoDiagnosticLog.record("TIDAL", "Refresh falhou (HTTP ${res.code})")
                        return@use null
                    }
                    TidalDirectHelper.parseTokenResponse(body)?.copy(
                        clientSecret = cur.clientSecret,
                        refreshToken = runCatching {
                            KairoJson.parseToJsonElement(body).jsonObject["refresh_token"]
                                ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        }.getOrNull() ?: cur.refreshToken,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                KairoDiagnosticLog.record("TIDAL", "Falha de rede no refresh", e)
                null
            }
        }
        if (refreshed != null) {
            persist(refreshed)
            refreshed.accessToken
        } else {
            if (!forceRefresh && cur.expiresAtMs > now) cur.accessToken else null
        }
    }

    /** Diagnóstico nos Ajustes: valida token e tenta resolver uma faixa conhecida. */
    suspend fun testConnection(): TidalCheckResult {
        if (!isConfigured()) {
            return TidalCheckResult(false, "Salve Client ID e Client Secret antes de testar.")
        }
        val stream = TidalDirectHelper.resolvePlaybackStream(
            auth = this,
            http = http,
            title = "Bohemian Rhapsody",
            artist = "Queen",
            durationSec = 355L,
            preferLossless = true,
        )
        return if (stream != null) {
            TidalCheckResult(true, "TIDAL OK · ${stream.codec} ${stream.bitrateKbps}k")
        } else {
            TidalCheckResult(false, "TIDAL não resolveu a faixa de teste. Verifique sessão e assinatura.")
        }
    }
}

/**
 * FONTE ALTERNATIVA de áudio (fallback ONLY, última da cadeia após SoundCloud).
 * Reutiliza HifiMusicHelper.decodeTrackResponse para DASH MPD e BTS JSON; trata BTS XML explicitamente.
 */
object TidalDirectHelper {
    const val AUTH_BASE = "https://auth.tidal.com/v1/oauth2"
    const val API_BASE = "https://api.tidal.com/v1"
    const val SOURCE_LABEL = "KAIRO AUDIO · TIDAL"
    const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
    const val TIDAL_UA = "KAIRO/1.0 (Android)"

    private val BTS_URL_REGEX = Regex(
        """<url[^>]*>(?:<!\[CDATA\[)?\s*(https?://[^\]<\s"]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val BTS_MIME_REGEX = Regex("""<mimeType>([^<]+)</mimeType>""", RegexOption.IGNORE_CASE)

    data class TidalTrackMatch(val id: String, val durationSec: Long)

    fun maskClientId(id: String): String = when {
        id.isBlank() -> ""
        id.length <= 8 -> id.take(2) + "…"
        else -> id.take(4) + "…" + id.takeLast(4)
    }

    /** Aceita camelCase oficial do TIDAL e faz fallback para snake_case do RFC 8628. */
    fun parseDeviceAuth(rawJson: String, nowMs: Long = System.currentTimeMillis()): TidalDeviceAuth? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val deviceCode = obj["deviceCode"]?.jsonPrimitive?.contentOrNull
            ?: obj["device_code"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val userCode = obj["userCode"]?.jsonPrimitive?.contentOrNull
            ?: obj["user_code"]?.jsonPrimitive?.contentOrNull
            .orEmpty()
        val rawUrl = obj["verificationUriComplete"]?.jsonPrimitive?.contentOrNull
            ?: obj["verification_uri_complete"]?.jsonPrimitive?.contentOrNull
            ?: obj["verificationUri"]?.jsonPrimitive?.contentOrNull
            ?: obj["verification_uri"]?.jsonPrimitive?.contentOrNull
            ?: return null
        val normalizedUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        if (!normalizedUrl.startsWith("https://")) return null
        val intervalSec = (obj["interval"]?.jsonPrimitive?.intOrNull ?: 5).coerceIn(3, 15)
        val expiresInSec = (obj["expiresIn"]?.jsonPrimitive?.longOrNull
            ?: obj["expires_in"]?.jsonPrimitive?.longOrNull
            ?: 300L).coerceAtLeast(30L)
        return TidalDeviceAuth(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUrl = normalizedUrl,
            intervalSec = intervalSec,
            expiresAtMs = nowMs + expiresInSec * 1000L,
        )
    }

    fun parseTokenResponse(rawJson: String, nowMs: Long = System.currentTimeMillis()): TidalSessionData? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val access = obj["access_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val expiresInSec = (obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 7200L).coerceAtLeast(60L)
        val userObj = obj["user"] as? JsonObject
        val userId = userObj?.get("userId")?.jsonPrimitive?.contentOrNull
            ?: (obj["user"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            .orEmpty()
        val countryCode = obj["countryCode"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "BR"
        return TidalSessionData(
            accessToken = access,
            refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            expiresAtMs = nowMs + expiresInSec * 1000L,
            userId = userId,
            countryCode = countryCode,
        )
    }

    /** Lê `items` no topo (`/v1/search/tracks`) ou `tracks.items` (`/v1/search?types=TRACKS`). */
    fun pickBestTrack(
        rawJson: String,
        title: String,
        artist: String,
        durationSec: Long,
    ): TidalTrackMatch? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val items = (root["items"] as? JsonArray)
            ?: ((root["tracks"] as? JsonObject)?.get("items") as? JsonArray)
            ?: return null
        var best: TidalTrackMatch? = null
        var bestScore = 0.0
        for (el in items) {
            val o = el as? JsonObject ?: continue
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: continue
            val t = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val a = (o["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val dur = o["duration"]?.jsonPrimitive?.longOrNull
                ?: o["duration"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()?.toLong()
                ?: 0L
            if (durationSec > 0 && dur > 0 && abs(dur - durationSec) > 12) continue
            var score = TitleMatcher.similarity(title, t)
            if (artist.isNotBlank() && a.isNotBlank()) score += 0.2 * TitleMatcher.similarity(artist, a)
            if (score > bestScore && score >= 0.55) {
                bestScore = score
                best = TidalTrackMatch(id, dur)
            }
        }
        return best
    }

    private fun decodeBase64(raw: String): String {
        val cleaned = raw.trim()
        val decoded = runCatching { Base64.getDecoder().decode(cleaned) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(cleaned) }.getOrNull()
            ?: return cleaned
        return String(decoded, Charsets.UTF_8).trim()
    }

    private fun codecForQuality(audioQuality: String): Pair<String, Int> = when (audioQuality.uppercase()) {
        "HI_RES_LOSSLESS" -> "FLAC 24B" to 2304
        "LOSSLESS" -> "FLAC" to 1411
        "HIGH" -> "AAC" to 320
        else -> "AAC" to 96
    }

    /**
     * Decodifica `playbackinfopostpaywall`:
     * - BTS XML (`<Manifest>`) é tratado diretamente para não ser confundido com DASH `<MPD>`.
     * - DASH XML (`<MPD>`) e BTS JSON reutilizam [HifiMusicHelper.decodeTrackResponse].
     */
    fun decodePlaybackInfo(rawJson: String): ResolvedAudioStream? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        val manifestMime = obj["manifestMimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val rawManifest = obj["manifest"]?.jsonPrimitive?.contentOrNull
        if (!rawManifest.isNullOrBlank()) {
            val decoded = decodeBase64(rawManifest)
            val isBtsXml = decoded.trimStart().startsWith("<") &&
                !manifestMime.contains("dash+xml", ignoreCase = true) &&
                !decoded.contains("<MPD", ignoreCase = true)
            if (isBtsXml) {
                val url = BTS_URL_REGEX.find(decoded)?.groupValues?.getOrNull(1) ?: return null
                val mime = BTS_MIME_REGEX.find(decoded)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val (codec, bitrate) = codecForQuality(obj["audioQuality"]?.jsonPrimitive?.contentOrNull.orEmpty())
                return ResolvedAudioStream(
                    url = url,
                    codec = codec,
                    bitrateKbps = bitrate,
                    mimeType = when {
                        mime.contains("flac", ignoreCase = true) -> "audio/flac"
                        mime.contains("mp4", ignoreCase = true) || mime.contains("m4a", ignoreCase = true) -> "audio/mp4"
                        else -> if (codec.startsWith("FLAC")) "audio/flac" else "audio/mp4"
                    },
                    sourceLabel = SOURCE_LABEL,
                )
            }
        }
        val audioQuality = obj["audioQuality"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val isLosslessQuality = audioQuality.isBlank() || audioQuality.contains("LOSSLESS", ignoreCase = true)
        val (fallbackCodec, fallbackBitrate) = codecForQuality(audioQuality)
        return when (val manifest = HifiMusicHelper.decodeTrackResponse(rawJson)) {
            is TidalDecodedManifest.DirectAudioUrl -> ResolvedAudioStream(
                url = manifest.url,
                codec = if (isLosslessQuality) manifest.codec else fallbackCodec,
                bitrateKbps = if (isLosslessQuality) manifest.bitrateKbps else fallbackBitrate,
                mimeType = manifest.mimeType,
                sourceLabel = SOURCE_LABEL,
            )
            is TidalDecodedManifest.DashXmlMpd -> ResolvedAudioStream(
                url = "",
                codec = if (isLosslessQuality) manifest.codec else fallbackCodec,
                bitrateKbps = if (isLosslessQuality) manifest.bitrateKbps else fallbackBitrate,
                mimeType = "application/dash+xml",
                sourceLabel = "$SOURCE_LABEL DASH",
                inlineDashMpdXml = manifest.mpdXml,
            )
            null -> null
        }
    }

    suspend fun resolvePlaybackStream(
        auth: TidalAuthManager,
        http: KairoHttpClient,
        title: String,
        artist: String,
        durationSec: Long,
        preferLossless: Boolean,
    ): ResolvedAudioStream? = withContext(Dispatchers.IO) {
        if (!auth.isConfigured() || title.isBlank()) return@withContext null
        val country = auth.state.value.countryCode.ifBlank { "BR" }
        val quality = if (preferLossless) "LOSSLESS" else "HIGH"
        val enc = URLEncoder.encode("$title $artist".trim(), "UTF-8")

        suspend fun getJsonWithRetry(url: String): String? {
            var token = auth.getValidAccessToken() ?: return null
            repeat(2) { attempt ->
                try {
                    return http.getJsonDirect(
                        url,
                        headers = mapOf("Authorization" to "Bearer $token"),
                        timeoutMs = 7_000L,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpException) {
                    if (e.code == 401 && attempt == 0) {
                        token = auth.getValidAccessToken(forceRefresh = true) ?: return null
                    } else {
                        KairoDiagnosticLog.record("TIDAL", "HTTP ${e.code} em ${KairoDiagnosticLog.hostSummary(url)}")
                        return null
                    }
                } catch (e: Exception) {
                    KairoDiagnosticLog.record("TIDAL", "Falha em ${KairoDiagnosticLog.hostSummary(url)}", e)
                    return null
                }
            }
            return null
        }

        val searchRaw = getJsonWithRetry(
            "$API_BASE/search/tracks?query=$enc&limit=5&countryCode=$country",
        ) ?: return@withContext null
        val match = pickBestTrack(searchRaw, title, artist, durationSec) ?: return@withContext null

        val infoRaw = getJsonWithRetry(
            "$API_BASE/tracks/${match.id}/playbackinfopostpaywall" +
                "?videoformats=MPEG4,HLS&audioquality=$quality&playbackmode=STREAM&assetpresentation=FULL" +
                "&countryCode=$country",
        ) ?: return@withContext null

        decodePlaybackInfo(infoRaw)
    }
}
