package com.kairo.app.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class GoogleAccountState(
    val isConnected: Boolean = false,
    val accountName: String? = null,
    val accountHandle: String? = null,
    val avatarUrl: String? = null,
    val cookieHeader: String = "",
) {
    val displayLabel: String
        get() = accountName ?: accountHandle ?: if (isConnected) "Conta Google" else "Desconectado"
}

/**
 * Pure-Kotlin SAPISIDHASH generator (unit-tested on JVM).
 * Same authentication header scheme used by Metrolist, Vivi Music, and InnerTune
 * to query authenticated YouTube & YouTube Music InnerTube endpoints directly from device.
 */
object SapisidAuth {
    fun extractCookieValue(cookieHeader: String, key: String): String? {
        if (cookieHeader.isBlank()) return null
        for (part in cookieHeader.split(";")) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val k = part.substring(0, idx).trim()
            if (k == key) {
                return part.substring(idx + 1).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    fun extractSapisid(cookieHeader: String): String? {
        return extractCookieValue(cookieHeader, "SAPISID")
            ?: extractCookieValue(cookieHeader, "__Secure-3PAPISID")
            ?: extractCookieValue(cookieHeader, "__Secure-1PAPISID")
    }

    fun hasValidGoogleSession(cookieHeader: String): Boolean {
        return !extractSapisid(cookieHeader).isNullOrBlank()
    }

    fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append("%02x".format(b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun buildSapisidHash(
        sapisid: String,
        origin: String,
        epochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val hash = sha1Hex("$epochSeconds $sapisid $origin")
        return "SAPISIDHASH ${epochSeconds}_$hash"
    }

    fun buildAuthHeaders(
        cookieHeader: String,
        origin: String,
        epochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Map<String, String> {
        val sapisid = extractSapisid(cookieHeader) ?: return emptyMap()
        val auth = buildSapisidHash(sapisid, origin, epochSeconds)
        return mapOf(
            "Cookie" to cookieHeader,
            "Authorization" to auth,
            "Origin" to origin,
            "X-Origin" to origin,
            "Referer" to "$origin/",
            "X-Goog-AuthUser" to "0",
        )
    }
}

object KairoSecretVault {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "kairo_google_session_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val ENVELOPE_PREFIX = "enc_v1:"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    fun isEncryptedEnvelope(raw: String): Boolean = raw.startsWith(ENVELOPE_PREFIX)

    fun encrypt(plainText: String): String? {
        if (plainText.isEmpty()) return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(cipher.doFinal(plainText.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            "$ENVELOPE_PREFIX$ivB64:$ctB64"
        }.onFailure { t ->
            KairoDiagnosticLog.record("AUTH", "Falha ao criptografar cookie com Keystore", t)
        }.getOrNull()
    }

    fun decrypt(stored: String): String {
        if (!isEncryptedEnvelope(stored)) return stored
        val parts = stored.removePrefix(ENVELOPE_PREFIX).split(':', limit = 2)
        if (parts.size != 2) return ""
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.onFailure { t ->
            KairoDiagnosticLog.record("AUTH", "Falha ao descriptografar cookie do Keystore", t)
        }.getOrDefault("")
    }
}

class GoogleAuthManager(
    context: Context,
    private val http: KairoHttpClient,
) {
    private val prefs = context.getSharedPreferences("kairo_google_session", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(loadStoredState())
    val state: StateFlow<GoogleAccountState> = _state.asStateFlow()

    private fun loadStoredState(): GoogleAccountState {
        val rawStored = prefs.getString("cookie", "").orEmpty()
        if (rawStored.isEmpty()) return GoogleAccountState()
        val cookie = KairoSecretVault.decrypt(rawStored)
        val valid = SapisidAuth.hasValidGoogleSession(cookie)
        if (valid && !KairoSecretVault.isEncryptedEnvelope(rawStored)) {
            KairoSecretVault.encrypt(cookie)?.let { encrypted ->
                prefs.edit().putString("cookie", encrypted).apply()
            }
        }
        return if (valid) {
            GoogleAccountState(
                isConnected = true,
                accountName = prefs.getString("name", null),
                accountHandle = prefs.getString("handle", null),
                avatarUrl = prefs.getString("avatar", null),
                cookieHeader = cookie,
            )
        } else {
            GoogleAccountState()
        }
    }

    fun saveSession(cookieHeader: String, onProfileLoaded: (() -> Unit)? = null) {
        if (!SapisidAuth.hasValidGoogleSession(cookieHeader)) return
        // Sem Keystore o cookie nunca vai para o disco: a sessão vale só enquanto o app estiver aberto.
        val encrypted = KairoSecretVault.encrypt(cookieHeader)
        prefs.edit().apply {
            if (encrypted != null) putString("cookie", encrypted) else remove("cookie")
        }.apply()
        _state.value = _state.value.copy(isConnected = true, cookieHeader = cookieHeader)
        scope.launch {
            fetchAccountProfile(cookieHeader)
            onProfileLoaded?.invoke()
        }
    }

    fun signOut() {
        prefs.edit().clear().apply()
        _state.value = GoogleAccountState()
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    private suspend fun fetchAccountProfile(cookieHeader: String) {
        val origin = "https://music.youtube.com"
        val authHeaders = SapisidAuth.buildAuthHeaders(cookieHeader, origin)
        if (authHeaders.isEmpty()) return

        val body = buildJsonObject {
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20250310.01.00")
                    put("hl", "pt")
                    put("gl", "BR")
                })
            })
        }.toString()

        val headers = LinkedHashMap<String, String>().apply {
            putAll(authHeaders)
            put("User-Agent", KairoHttpClient.BROWSER_UA)
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", "1.20250310.01.00")
        }

        val raw = runCatching {
            http.postJsonDirect(
                "https://music.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false",
                body,
                headers = headers,
                timeoutMs = 7_000L,
            )
        }.getOrNull() ?: return

        val root = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val headerObj = findObjectByKey(root, "activeAccountHeaderRenderer") ?: return

        val name = readRuns(headerObj["accountName"] as? JsonObject)
        val handle = readRuns(headerObj["channelHandle"] as? JsonObject)
            ?: readRuns(headerObj["email"] as? JsonObject)
        val avatar = ((headerObj["accountPhoto"] as? JsonObject)?.get("thumbnails") as? JsonArray)
            ?.lastOrNull()
            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }

        prefs.edit()
            .putString("name", name)
            .putString("handle", handle)
            .putString("avatar", avatar)
            .apply()

        _state.value = _state.value.copy(
            isConnected = true,
            accountName = name ?: _state.value.accountName,
            accountHandle = handle ?: _state.value.accountHandle,
            avatarUrl = avatar ?: _state.value.avatarUrl,
        )
    }

    private fun readRuns(obj: JsonObject?): String? {
        if (obj == null) return null
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
        val runs = obj["runs"] as? JsonArray ?: return null
        return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .takeIf { it.isNotBlank() }
    }

    private fun findObjectByKey(el: JsonElement, key: String): JsonObject? {
        return when (el) {
            is JsonObject -> {
                (el[key] as? JsonObject)?.let { return it }
                for (v in el.values) {
                    findObjectByKey(v, key)?.let { return it }
                }
                null
            }
            is JsonArray -> {
                for (v in el) {
                    findObjectByKey(v, key)?.let { return it }
                }
                null
            }
            else -> null
        }
    }
}
