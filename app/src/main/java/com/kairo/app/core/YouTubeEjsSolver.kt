package com.kairo.app.core

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.coroutines.resume

data class CipherParams(
    val signature: String,
    val sp: String,
    val url: String,
)

data class EjsInput(
    val rawUrl: String?,
    val signatureCipher: String?,
)

data class PlayerJsBundle(
    val url: String,
    val sts: Int?,
    val jsCode: String,
    val sigFnName: String?,
    val nFnName: String?,
)

/**
 * Pure Kotlin/JVM-testable helpers for YouTube `MWEB` + `EJS` (player.js extraction,
 * signatureCipher parsing, `n`-parameter / `pot` URL rewriting).
 */
object YouTubeEjsParser {

    private val JS_URL_REGEX = Regex(
        """(?:"jsUrl"\s*:\s*"|<script[^>]+src=")(/s/player/[^"]+?\.js)"""
    )
    private val STS_REGEX = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5,6})""")
    private val SIG_FN_REGEXES = listOf(
        Regex("""\b[cs]\s*&&\s*[adf]\.set\([^,]+,\s*encodeURIComponent\(([a-zA-Z0-9$]+)\("""),
        Regex("""\b[a-zA-Z0-9]+\s*&&\s*[a-zA-Z0-9]+\.set\([^,]+,\s*encodeURIComponent\(([a-zA-Z0-9$]+)\("""),
        Regex("""\bm=([a-zA-Z0-9$]{2,})\(decodeURIComponent\(h\.s\)\)"""),
        Regex("""\b[cs]\s*&&\s*\([cs]\s*=\s*([a-zA-Z0-9$]+)\(decodeURIComponent\("""),
        Regex("""\bc\s*&&\s*d\.set\([^,]+,\s*(?:encodeURIComponent\s*\()?\s*([a-zA-Z0-9$]+)\("""),
        Regex("""\.sig\|\|([a-zA-Z0-9$]+)\("""),
    )
    private val N_FN_REGEXES = listOf(
        Regex("""\.get\("n"\)\)\s*&&\s*\(b=([a-zA-Z0-9$]+)(?:\[(\d+)\])?\(b\)"""),
        Regex("""\b([a-zA-Z0-9$]+)\s*=\s*function\([a-zA-Z0-9$]+\)\s*\{[^}]*?\.split\(""\).*?\.join\(""\)[^}]*?\}"""),
    )

    fun extractPlayerJsUrl(watchHtml: String): String? {
        val path = JS_URL_REGEX.find(watchHtml)?.groupValues?.getOrNull(1)?.trim() ?: return null
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        return "https://www.youtube.com$path"
    }

    fun extractSignatureTimestamp(playerJs: String): Int? {
        return STS_REGEX.find(playerJs)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun extractSigFunctionName(playerJs: String): String? {
        for (regex in SIG_FN_REGEXES) {
            val name = regex.find(playerJs)?.groupValues?.getOrNull(1)?.trim()
            if (!name.isNullOrBlank()) return name
        }
        return null
    }

    fun extractNFunctionName(playerJs: String): String? {
        val first = N_FN_REGEXES[0].find(playerJs)
        if (first != null) {
            val base = first.groupValues.getOrNull(1)?.trim()
            val idx = first.groupValues.getOrNull(2)?.trim()
            if (!base.isNullOrBlank()) {
                return if (!idx.isNullOrBlank()) "$base[$idx]" else base
            }
        }
        return N_FN_REGEXES[1].find(playerJs)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun parseCipherParams(cipher: String): CipherParams? {
        if (cipher.isBlank()) return null
        var sig: String? = null
        var sp = "sig"
        var url: String? = null
        cipher.split("&").forEach { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) return@forEach
            val key = decodeUrlComponent(part.substring(0, eq))
            val value = decodeUrlComponent(part.substring(eq + 1))
            when (key) {
                "s" -> sig = value
                "sp" -> if (value.isNotBlank()) sp = value
                "url" -> url = value
            }
        }
        val finalSig = sig?.takeIf { it.isNotBlank() } ?: return null
        val finalUrl = url?.takeIf { it.startsWith("http") } ?: return null
        return CipherParams(signature = finalSig, sp = sp, url = finalUrl)
    }

    fun extractQueryParam(url: String, paramName: String): String? {
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return null
        for (part in query.split("&")) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = decodeUrlComponent(part.substring(0, eq))
            if (k == paramName) return decodeUrlComponent(part.substring(eq + 1))
        }
        return null
    }

    fun upsertQueryParam(url: String, key: String, value: String): String {
        val base = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        val encodedKey = encodeUrlComponent(key)
        val encodedVal = encodeUrlComponent(value)
        if (query.isBlank()) return "$base?$encodedKey=$encodedVal"
        val parts = query.split("&").filter { it.isNotBlank() }
        var replaced = false
        val updated = parts.map { part ->
            val eq = part.indexOf('=')
            val k = if (eq > 0) decodeUrlComponent(part.substring(0, eq)) else decodeUrlComponent(part)
            if (k == key) {
                replaced = true
                "$encodedKey=$encodedVal"
            } else {
                part
            }
        }
        val all = if (replaced) updated else updated + "$encodedKey=$encodedVal"
        return "$base?${all.joinToString("&")}"
    }

    fun finalizeStreamUrl(
        baseUrl: String,
        decipheredSig: String?,
        sigParamName: String = "sig",
        transformedN: String?,
        poToken: String?,
    ): String {
        var out = baseUrl
        if (!decipheredSig.isNullOrBlank()) {
            out = upsertQueryParam(out, sigParamName, decipheredSig)
        }
        if (!transformedN.isNullOrBlank()) {
            out = upsertQueryParam(out, "n", transformedN)
        }
        if (!poToken.isNullOrBlank() && extractQueryParam(out, "pot").isNullOrBlank()) {
            out = upsertQueryParam(out, "pot", poToken)
        }
        return out
    }

    private fun decodeUrlComponent(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun encodeUrlComponent(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}

/**
 * Android WebView-backed EJS & PO Token solver used exclusively as fallback
 * for `MWEB` streams when primary InnerTube clients fail.
 */
class YouTubeEjsSolver(
    private val context: Context,
    private val http: KairoHttpClient,
) {
    companion object {
        const val MWEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
    }

    suspend fun fetchPlayerBundle(videoId: String): PlayerJsBundle? {
        return http.cached("yt:ejs_bundle_v1", 12 * 3600_000L) {
            val watchHtml = runCatching {
                http.getTextDirect(
                    "https://m.youtube.com/watch?v=$videoId",
                    headers = mapOf("User-Agent" to MWEB_USER_AGENT, "Accept-Language" to "pt-BR,pt;q=0.9"),
                    timeoutMs = 6_000L,
                )
            }.getOrNull() ?: return@cached null
            val jsUrl = YouTubeEjsParser.extractPlayerJsUrl(watchHtml) ?: return@cached null
            val jsCode = runCatching {
                http.getTextDirect(
                    jsUrl,
                    headers = mapOf("User-Agent" to MWEB_USER_AGENT),
                    timeoutMs = 8_000L,
                )
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@cached null
            PlayerJsBundle(
                url = jsUrl,
                sts = YouTubeEjsParser.extractSignatureTimestamp(jsCode),
                jsCode = jsCode,
                sigFnName = YouTubeEjsParser.extractSigFunctionName(jsCode),
                nFnName = YouTubeEjsParser.extractNFunctionName(jsCode),
            )
        }
    }

    /**
     * Best-effort PO Token acquisition via hidden WebView BotGuard/ytcfg runtime (6h cache).
     * Returns null cleanly on timeout or error so MWEB fallback never blocks playback.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun obtainPoToken(visitorData: String?): String? {
        val cacheKey = "yt:potoken:${visitorData.orEmpty().take(24)}"
        return http.cached(cacheKey, 6 * 3600_000L) {
            withTimeoutOrNull(4_500L) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine<String?> { cont ->
                        var webView: WebView? = null
                        fun finish(token: String?) {
                            if (cont.isActive) cont.resume(token)
                            webView?.let { wv ->
                                runCatching {
                                    wv.stopLoading()
                                    wv.destroy()
                                }
                            }
                            webView = null
                        }
                        runCatching {
                            val wv = WebView(context.applicationContext)
                            webView = wv
                            wv.settings.javaScriptEnabled = true
                            wv.settings.domStorageEnabled = true
                            wv.settings.userAgentString = MWEB_USER_AGENT
                            wv.settings.cacheMode = WebSettings.LOAD_DEFAULT
                            wv.webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val probeJs = """
                                        (function() {
                                            try {
                                                var cfg = window.ytcfg && window.ytcfg.data_ ? window.ytcfg.data_ : {};
                                                if (cfg.POTOKEN) return cfg.POTOKEN;
                                                if (cfg.SERVICE_INTEGRITY_DIMENSIONS && cfg.SERVICE_INTEGRITY_DIMENSIONS.poToken) {
                                                    return cfg.SERVICE_INTEGRITY_DIMENSIONS.poToken;
                                                }
                                                return "";
                                            } catch (e) { return ""; }
                                        })();
                                    """.trimIndent()
                                    view?.evaluateJavascript(probeJs) { raw ->
                                        val cleaned = raw?.trim()?.trim('"')?.takeIf {
                                            it.isNotBlank() && it != "null" && it.length >= 16
                                        }
                                        finish(cleaned)
                                    } ?: finish(null)
                                }
                            }
                            cont.invokeOnCancellation {
                                webView?.let { w -> runCatching { w.stopLoading(); w.destroy() } }
                                webView = null
                            }
                            wv.loadUrl("https://m.youtube.com/embed/dQw4w9WgXcQ?hl=pt")
                        }.onFailure {
                            finish(null)
                        }
                    }
                }
            }
        }
    }

    /**
     * Resolves `signatureCipher` / `n`-parameter for a batch of MWEB stream items
     * using Android WebView's V8 engine and appends `pot` when available.
     */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun solveStreams(
        inputs: List<EjsInput>,
        bundle: PlayerJsBundle?,
        poToken: String?,
    ): List<String?> {
        if (inputs.isEmpty()) return emptyList()
        val parsedItems = inputs.map { input ->
            val cipher = input.signatureCipher?.let { YouTubeEjsParser.parseCipherParams(it) }
            val baseUrl = cipher?.url ?: input.rawUrl
            Triple(baseUrl, cipher, baseUrl?.let { YouTubeEjsParser.extractQueryParam(it, "n") })
        }

        val needsJs = bundle != null && parsedItems.any { (_, cipher, nVal) ->
            (cipher != null && !bundle.sigFnName.isNullOrBlank()) ||
                (!nVal.isNullOrBlank() && !bundle.nFnName.isNullOrBlank())
        }

        if (!needsJs || bundle == null) {
            return parsedItems.map { (baseUrl, cipher, _) ->
                if (baseUrl.isNullOrBlank() || cipher != null) {
                    null
                } else {
                    YouTubeEjsParser.finalizeStreamUrl(
                        baseUrl = baseUrl,
                        decipheredSig = null,
                        transformedN = null,
                        poToken = poToken,
                    )
                }
            }
        }

        val solvedPairs = evaluateBatchInWebView(
            bundle = bundle,
            sigs = parsedItems.map { it.second?.signature.orEmpty() },
            ns = parsedItems.map { it.third.orEmpty() },
        )

        return parsedItems.mapIndexed { idx, (baseUrl, cipher, _) ->
            if (baseUrl.isNullOrBlank()) return@mapIndexed null
            val pair = solvedPairs?.getOrNull(idx)
            val decipheredSig = pair?.first?.takeIf { it.isNotBlank() }
            if (cipher != null && decipheredSig == null) return@mapIndexed null
            val transformedN = pair?.second?.takeIf { it.isNotBlank() }
            YouTubeEjsParser.finalizeStreamUrl(
                baseUrl = baseUrl,
                decipheredSig = decipheredSig,
                sigParamName = cipher?.sp ?: "sig",
                transformedN = transformedN,
                poToken = poToken,
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun evaluateBatchInWebView(
        bundle: PlayerJsBundle,
        sigs: List<String>,
        ns: List<String>,
    ): List<Pair<String, String>>? {
        return withTimeoutOrNull(4_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<List<Pair<String, String>>?> { cont ->
                    var webView: WebView? = null
                    fun finish(res: List<Pair<String, String>>?) {
                        if (cont.isActive) cont.resume(res)
                        webView?.let { wv ->
                            runCatching { wv.stopLoading(); wv.destroy() }
                        }
                        webView = null
                    }
                    runCatching {
                        val wv = WebView(context.applicationContext)
                        webView = wv
                        wv.settings.javaScriptEnabled = true
                        wv.settings.userAgentString = MWEB_USER_AGENT
                        val sigsJson = sigs.joinToString(",", "[", "]") { org.json.JSONObject.quote(it) }
                        val nsJson = ns.joinToString(",", "[", "]") { org.json.JSONObject.quote(it) }
                        val exportSnippet = buildString {
                            bundle.sigFnName?.let { append("try{window._kairoSig=$it;}catch(_e){}") }
                            bundle.nFnName?.let { append("try{window._kairoN=$it;}catch(_e){}") }
                        }
                        val lastIifeEnd = bundle.jsCode.lastIndexOf("})(")
                        val instrumentedJs = if (lastIifeEnd > 0 && exportSnippet.isNotEmpty()) {
                            bundle.jsCode.substring(0, lastIifeEnd) + ";$exportSnippet" + bundle.jsCode.substring(lastIifeEnd)
                        } else {
                            bundle.jsCode + ";$exportSnippet"
                        }
                        val html = """
                            <!DOCTYPE html>
                            <html><head><script>
                            window._kairoRunEjs = function() {
                                var sigs = $sigsJson;
                                var ns = $nsJson;
                                var res = [];
                                for (var i = 0; i < sigs.length; i++) {
                                    var s = sigs[i];
                                    var n = ns[i];
                                    var outS = '';
                                    var outN = '';
                                    try { if (s && window._kairoSig) outS = window._kairoSig(s); } catch(e) { outS = ''; }
                                    try { if (n && window._kairoN) outN = window._kairoN(n); } catch(e) { outN = ''; }
                                    res.push([String(outS || ''), String(outN || '')]);
                                }
                                return JSON.stringify(res);
                            };
                            </script>
                            <script>$instrumentedJs</script>
                            </head><body></body></html>
                        """.trimIndent()
                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript("window._kairoRunEjs()") { raw ->
                                    val parsed = runCatching {
                                        val unquoted = org.json.JSONTokener(raw ?: "null").nextValue() as? String
                                            ?: return@runCatching null
                                        val arr = KairoJson.parseToJsonElement(unquoted).jsonArray
                                        arr.map { item ->
                                            val pair = item as? JsonArray
                                            val s = pair?.getOrNull(0)?.jsonPrimitive?.content.orEmpty()
                                            val n = pair?.getOrNull(1)?.jsonPrimitive?.content.orEmpty()
                                            s to n
                                        }
                                    }.getOrNull()
                                    finish(parsed)
                                } ?: finish(null)
                            }
                        }
                        cont.invokeOnCancellation {
                            webView?.let { w -> runCatching { w.stopLoading(); w.destroy() } }
                            webView = null
                        }
                        wv.loadDataWithBaseURL("https://m.youtube.com/", html, "text/html", "UTF-8", null)
                    }.onFailure {
                        finish(null)
                    }
                }
            }
        }
    }
}
