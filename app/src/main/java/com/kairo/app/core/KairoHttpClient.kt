package com.kairo.app.core

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

val KairoJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    encodeDefaults = true
}

/**
 * Cache em memória com validade (TTL) e remoção LRU: quando lota, sai primeiro o que venceu e depois
 * o item usado há mais tempo, nunca um item qualquer (o catálogo aberto na tela fica).
 */
class TtlMemoryCache(private val maxEntries: Int = 300) {
    private data class Entry(val value: Any, val expiresAtMs: Long)
    // accessOrder = true: cada get() move a entrada para o fim, então a mais antiga é a menos usada.
    private val map = LinkedHashMap<String, Entry>(64, 0.75f, true)
    private val lock = Any()

    val size: Int get() = synchronized(lock) { map.size }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(key: String): T? {
        synchronized(lock) {
            val entry = map[key] ?: return null
            if (System.currentTimeMillis() > entry.expiresAtMs) {
                map.remove(key)
                return null
            }
            return entry.value as? T
        }
    }

    fun <T : Any> put(key: String, value: T, ttlMs: Long) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (!map.containsKey(key) && map.size >= maxEntries) {
                map.entries.removeIf { it.value.expiresAtMs < now }
                val it = map.entries.iterator()
                while (map.size >= maxEntries && it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            map[key] = Entry(value, now + ttlMs)
        }
    }

    fun remove(key: String) {
        synchronized(lock) { map.remove(key) }
    }

    fun removeByPrefix(prefix: String) {
        synchronized(lock) { map.keys.removeIf { it.startsWith(prefix) } }
    }

    /**
     * Evicts expired entries first, then trims oldest/non-protected cold keys
     * without destroying active details or protected prefixes.
     */
    fun evictColdEntries(protectedPrefixes: Set<String> = emptySet()): Int = synchronized(lock) {
        val before = map.size
        val now = System.currentTimeMillis()
        map.entries.removeIf { it.value.expiresAtMs < now }
        if (protectedPrefixes.isEmpty()) {
            map.clear()
            return@synchronized before
        }
        val toRemove = map.keys.filter { key ->
            protectedPrefixes.none { prefix -> key.startsWith(prefix) || key.contains(prefix) }
        }
        toRemove.forEach { map.remove(it) }
        (before - map.size).coerceAtLeast(0)
    }

    fun clear() = synchronized(lock) { map.clear() }
}

/**
 * Cache com "single-flight": se a mesma chave já está sendo buscada (tela + pré-carregamento +
 * busca ao mesmo tempo), as outras chamadas esperam o mesmo resultado em vez de repetir a rede.
 */
class SingleFlightCache(private val cache: TtlMemoryCache) {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    suspend fun <T : Any> cached(
        key: String,
        ttlMs: Long,
        loader: suspend () -> T?,
    ): T? {
        while (true) {
            cache.get<T>(key)?.let { return it }
            val mine = CompletableDeferred<Any?>()
            val leader = inFlight.putIfAbsent(key, mine)
            if (leader != null) {
                try {
                    @Suppress("UNCHECKED_CAST")
                    return leader.await() as T?
                } catch (c: CancellationException) {
                    // Quem buscava foi cancelado (ex.: saiu da tela). Se nós seguimos ativos, buscamos nós mesmos.
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            try {
                val loaded = loader()
                if (loaded != null && !(loaded is Collection<*> && loaded.isEmpty())) {
                    cache.put(key, loaded, ttlMs)
                }
                mine.complete(loaded)
                return loaded
            } catch (t: Throwable) {
                if (t is CancellationException) mine.cancel(t) else mine.completeExceptionally(t)
                throw t
            } finally {
                inFlight.remove(key, mine)
            }
        }
    }
}

/**
 * Pure DNS routing policy (unit-tested on JVM).
 *
 * - YouTube / YT Music / googlevideo.com MUST NEVER pass through DoH, proxies, or Cloudflare
 *   because stream URLs are IP/geo-bound to the device's direct network context (Metrolist/Vivi rule).
 * - Only domains commonly blocked by Brazilian ISPs (MangaDex, RedeCanais, Plenoflu)
 *   proactively use Cloudflare DoH, with automatic DoH fallback if system DNS fails on non-Google hosts.
 */
/**
 * Política de tráfego sem criptografia aplicada em todos os clientes OkHttp (APIs, imagens via Coil
 * e streams via `OkHttpDataSource`).
 *
 * O `network_security_config.xml` precisa continuar aceitando HTTP no nível do sistema porque o
 * Android não permite curingas de IP (ex.: servidores self-hosted em `192.168.x.x`). Por isso a
 * restrição real fica aqui: HTTP só é usado para hosts locais/LAN; qualquer host público é
 * promovido automaticamente para HTTPS.
 */
object KairoCleartextPolicy {

    private val localSuffixes = listOf(".localhost", ".local", ".lan", ".home.arpa", ".internal")

    fun isLocalHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trim().removePrefix("[").removeSuffix("]")
        if (host.isEmpty()) return false
        if (host == "localhost" || localSuffixes.any { host.endsWith(it) }) return true
        if (host.contains(':')) {
            // IPv6: loopback, unique-local (fc00::/7) e link-local (fe80::/10).
            return host == "::1" || host.startsWith("fc") || host.startsWith("fd") ||
                host.startsWith("fe8") || host.startsWith("fe9") ||
                host.startsWith("fea") || host.startsWith("feb")
        }
        val octets = host.split('.')
        if (octets.size != 4) return false
        val nums = octets.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
        return when {
            nums[0] == 127 -> true
            nums[0] == 10 -> true
            nums[0] == 192 && nums[1] == 168 -> true
            nums[0] == 172 && nums[1] in 16..31 -> true
            nums[0] == 169 && nums[1] == 254 -> true
            else -> false
        }
    }

    /** Retorna `null` quando a URL pode seguir como está; senão, a URL equivalente em HTTPS. */
    fun upgradedUrlOrNull(url: okhttp3.HttpUrl): okhttp3.HttpUrl? {
        if (url.scheme != "http" || isLocalHost(url.host)) return null
        val builder = url.newBuilder().scheme("https")
        if (url.port == 80) builder.port(443)
        return builder.build()
    }
}

object KairoDnsPolicy {
    fun isRedeCanaisHost(hostname: String): Boolean {
        val lower = hostname.lowercase()
        return lower == "redecanais" ||
            lower.startsWith("redecanais.") ||
            lower.contains(".redecanais.")
    }

    fun isStrictDirectHost(hostname: String): Boolean {
        val lower = hostname.lowercase()
        return lower == "youtube.com" ||
            lower.endsWith(".youtube.com") ||
            lower == "youtu.be" ||
            lower.endsWith(".youtu.be") ||
            lower.endsWith("googlevideo.com") ||
            lower.endsWith("youtubei.googleapis.com") ||
            lower.endsWith("ytimg.com") ||
            lower.endsWith("ggpht.com") ||
            lower.endsWith("googleusercontent.com")
    }

    fun shouldUseDoh(hostname: String, dohEnabled: Boolean): Boolean {
        if (!dohEnabled) return false
        val lower = hostname.lowercase()
        if (isStrictDirectHost(lower)) return false
        return lower == "mangadex.org" ||
            lower.endsWith(".mangadex.org") ||
            lower == "mangadex.network" ||
            lower.endsWith(".mangadex.network") ||
            isRedeCanaisHost(lower) ||
            lower == "agenda-cultural-sul.pages.dev" ||
            lower == "plenoflu.com" ||
            lower.endsWith(".plenoflu.com") ||
            lower == "vaiquecol.com" ||
            lower.endsWith(".vaiquecol.com") ||
            lower == "vidsrc.sh" ||
            lower.endsWith(".vidsrc.sh") ||
            lower == "superflixapi.today" ||
            lower.endsWith(".superflixapi.today") ||
            lower == "cinesrc.st" ||
            lower.endsWith(".cinesrc.st")
    }

    /**
     * Orders resolved DNS addresses so IPv4 (`Inet4Address`) precedes IPv6 when [preferIpv4] is true,
     * preserving relative order and retaining IPv6 addresses as fallback for IPv6-only networks.
     */
    fun orderAddresses(addresses: List<InetAddress>, preferIpv4: Boolean): List<InetAddress> {
        if (!preferIpv4 || addresses.size <= 1) return addresses
        val ipv4 = addresses.filterIsInstance<Inet4Address>()
        if (ipv4.isEmpty() || ipv4.size == addresses.size) return addresses
        val others = addresses.filterNot { it is Inet4Address }
        return ipv4 + others
    }
}

/**
 * Executa uma chamada OkHttp síncrona cancelando o socket imediatamente quando o [job]
 * da coroutine for cancelado (por timeout, race ou fechamento de tela).
 */
internal inline fun <T> okhttp3.Call.executeCancellable(
    job: Job?,
    block: (okhttp3.Response) -> T,
): T {
    val handle = job?.invokeOnCompletion { cause ->
        if (cause != null) runCatching { cancel() }
    }
    return try {
        execute().use(block)
    } finally {
        handle?.dispose()
    }
}

class KairoHttpClient(context: Context) {

    companion object {
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        const val KAIRO_UA = "KAIRO-Android/1.0"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val DNS_CACHE_TTL_MS = 10 * 60_000L
        private const val BLOCK_COOLDOWN_MS = 2 * 60_000L
    }

    val cache = TtlMemoryCache()

    /** Hosts em pausa (bloqueio anti-bot / limite de requisições). */
    val cooldowns = HostCooldowns()

    @Volatile
    var dohEnabled: Boolean = true

    @Volatile
    var preferIpv4: Boolean = true

    private data class CachedDns(val addresses: List<InetAddress>, val expiresAtMs: Long)
    private val dohCache = ConcurrentHashMap<String, CachedDns>()

    private val sharedPool = ConnectionPool(16, 5, TimeUnit.MINUTES)
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 12
    }

    private val bootstrapClient = OkHttpClient.Builder()
        .connectionPool(sharedPool)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val dohDns = DnsOverHttps.Builder()
        .client(bootstrapClient)
        .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
        .bootstrapDnsHosts(
            InetAddress.getByName("1.1.1.1"),
            InetAddress.getByName("1.0.0.1"),
            InetAddress.getByName("8.8.8.8"),
        )
        .includeIPv6(false)
        .build()

    private val cleartextUpgradeInterceptor = Interceptor { chain ->
        val req = chain.request()
        val upgraded = KairoCleartextPolicy.upgradedUrlOrNull(req.url)
        if (upgraded == null) {
            chain.proceed(req)
        } else {
            chain.proceed(req.newBuilder().url(upgraded).build())
        }
    }

    private val smartHeaderInterceptor = Interceptor { chain ->
        val req = chain.request()
        val host = req.url.host.lowercase()
        val builder = req.newBuilder()

        if (req.header("User-Agent") == null) {
            val ua = when {
                host.endsWith("mangadex.org") || host.endsWith("mangadex.network") -> KAIRO_UA
                else -> BROWSER_UA
            }
            builder.header("User-Agent", ua)
        }

        if (req.header("Referer") == null) {
            when {
                host.endsWith("2xstorage.com") || host.endsWith("mangagoku.com") ->
                    builder.header("Referer", "https://www.mangagoku.com/")
                host.endsWith("kakamanga.com") ->
                    builder.header("Referer", "https://www.kakamanga.com/")
                host.endsWith("mangadex.org") || host.endsWith("mangadex.network") ->
                    builder.header("Referer", "https://mangadex.org/")
                host.endsWith("animesfhd.net") ->
                    builder.header("Referer", "https://animesfhd.net/")
                host.endsWith("animestvs.org") ->
                    builder.header("Referer", "https://animestvs.org/")
                host.endsWith("mangalivre.blog") || host.endsWith("xn--c5wx58dnej.online") ->
                    builder.header("Referer", "https://mangalivre.blog/")
                host.endsWith("mangaonline.plus") ->
                    builder.header("Referer", "https://mangaonline.plus/")
                host.endsWith("mangaler.site") ->
                    builder.header("Referer", "https://mangaler.site/")
                KairoDnsPolicy.isRedeCanaisHost(host) || host == "agenda-cultural-sul.pages.dev" ->
                    builder.header("Referer", "https://$host/")
            }
        }

        if (req.header("Accept") == null &&
            (host.endsWith("tomatoanimes.com") || host.endsWith("betomato.com"))
        ) {
            builder.header("Accept", "image/webp,image/png,image/jpeg,*/*;q=0.8")
        }

        chain.proceed(builder.build())
    }

    /**
     * Direct OkHttpClient with Android system DNS only (zero DoH, zero Cloudflare, zero Referer injection).
     * Used exclusively for YouTube InnerTube, YouTube Music, googlevideo.com streams, and LRCLIB.
     */
    val directOkHttp: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedPool)
        .dispatcher(sharedDispatcher)
        .dns(
            object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return KairoDnsPolicy.orderAddresses(okhttp3.Dns.SYSTEM.lookup(hostname), preferIpv4)
                }
            },
        )
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .addInterceptor(cleartextUpgradeInterceptor)
        .build()

    fun clearDnsCache() {
        dohCache.clear()
    }

    private fun lookupDohCached(hostname: String): List<InetAddress> {
        val key = hostname.lowercase()
        val now = System.currentTimeMillis()
        dohCache[key]?.takeIf { it.expiresAtMs > now && it.addresses.isNotEmpty() }?.let {
            return it.addresses
        }
        val resolved = runCatching { dohDns.lookup(hostname) }.getOrDefault(emptyList())
        if (resolved.isNotEmpty()) {
            dohCache[key] = CachedDns(resolved, now + DNS_CACHE_TTL_MS)
        }
        return resolved
    }

    /**
     * General OkHttpClient with selective Cloudflare DoH for ISP-blocked domains
     * plus automatic DoH fallback when system DNS fails on non-YouTube hosts.
     */
    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedPool)
        .dispatcher(sharedDispatcher)
        .cache(Cache(File(context.cacheDir, "http_cache"), 40L * 1024L * 1024L))
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .dns(
            object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (KairoDnsPolicy.shouldUseDoh(hostname, dohEnabled)) {
                        val dohResolved = lookupDohCached(hostname)
                        if (dohResolved.isNotEmpty()) {
                            return KairoDnsPolicy.orderAddresses(dohResolved, preferIpv4)
                        }
                        return KairoDnsPolicy.orderAddresses(okhttp3.Dns.SYSTEM.lookup(hostname), preferIpv4)
                    }
                    val systemResult = runCatching { okhttp3.Dns.SYSTEM.lookup(hostname) }
                    val systemAddrs = systemResult.getOrNull().orEmpty()
                    if (systemAddrs.isNotEmpty()) {
                        return KairoDnsPolicy.orderAddresses(systemAddrs, preferIpv4)
                    }
                    if (dohEnabled && !KairoDnsPolicy.isStrictDirectHost(hostname)) {
                        val dohFallback = lookupDohCached(hostname)
                        if (dohFallback.isNotEmpty()) {
                            return KairoDnsPolicy.orderAddresses(dohFallback, preferIpv4)
                        }
                    }
                    systemResult.exceptionOrNull()?.let { throw it }
                    return emptyList()
                }
            },
        )
        .followSslRedirects(false)
        .addInterceptor(cleartextUpgradeInterceptor)
        .addInterceptor(smartHeaderInterceptor)
        .build()

    private fun clientFor(base: OkHttpClient, timeoutMs: Long): OkHttpClient {
        return if (timeoutMs != 15_000L) {
            base.newBuilder()
                .connectTimeout(timeoutMs.coerceAtMost(8_000L), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            base
        }
    }

    /** [expectJson]: a resposta deve ser JSON; HTML de verificação anti-bot vira [SourceBlockedException]. */
    suspend fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_500L,
        expectJson: Boolean = false,
    ): String = executeGetText(okHttp, url, headers, timeoutMs, expectJson)

    suspend fun getTextDirect(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000L,
        expectJson: Boolean = false,
    ): String = executeGetText(directOkHttp, url, headers, timeoutMs, expectJson)

    private suspend fun executeGetText(
        base: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
        expectJson: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val client = clientFor(base, timeoutMs)
        val rb = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> rb.header(k, v) }
        val request = rb.build()
        val host = request.url.host
        // Host em pausa: não insiste (evita martelar a fonte).
        cooldowns.active(host)?.let { issue ->
            throw SourceBlockedException(host, issue.kind, (issue.untilMs - System.currentTimeMillis()).coerceAtLeast(0L), "Fonte em pausa: $host")
        }
        val call = client.newCall(request)
        val job = currentCoroutineContext()[Job]
        try {
            call.executeCancellable(job) { res ->
                if (!res.isSuccessful) {
                    KairoDiagnosticLog.record("HTTP", "GET ${res.code} ${KairoDiagnosticLog.hostSummary(url)}")
                    if (res.code == 429) {
                        val wait = KairoBlockDetector.retryAfterMs(res.header("Retry-After"))
                        cooldowns.block(host, SourceIssueKind.RATE_LIMITED, wait)
                        throw SourceBlockedException(host, SourceIssueKind.RATE_LIMITED, wait, "Limite de requisições em $host")
                    }
                    if (expectJson && (res.code == 403 || res.code == 503) &&
                        KairoBlockDetector.looksLikeChallenge(res.peekBody(4_096).string())
                    ) {
                        throw blockedByChallenge(host)
                    }
                    throw HttpException(res.code, "HTTP ${res.code} em $url")
                }
                val body = res.body?.string().orEmpty()
                if (expectJson && KairoBlockDetector.looksLikeHtml(body)) {
                    if (KairoBlockDetector.looksLikeChallenge(body)) throw blockedByChallenge(host)
                    throw HttpException(res.code, "Resposta não é JSON em $url")
                }
                cooldowns.clear(host)
                body
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    private fun blockedByChallenge(host: String): SourceBlockedException {
        val wait = BLOCK_COOLDOWN_MS
        cooldowns.block(host, SourceIssueKind.BLOCKED, wait)
        KairoDiagnosticLog.record("HTTP", "Verificação anti-bot em $host; pausa de ${wait / 1_000}s")
        return SourceBlockedException(host, SourceIssueKind.BLOCKED, wait, "Verificação anti-bot em $host")
    }

    /** Como [getText], mas a resposta TEM que ser JSON: página de bloqueio anti-bot vira [SourceBlockedException]. */
    suspend fun getJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_500L,
    ): String = getText(url, headers, timeoutMs, expectJson = true)

    suspend fun getJsonDirect(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000L,
    ): String = getTextDirect(url, headers, timeoutMs, expectJson = true)

    suspend fun postJson(
        url: String,
        bodyJson: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_500L,
    ): String = executePostJson(okHttp, url, bodyJson, headers, timeoutMs)

    suspend fun postJsonDirect(
        url: String,
        bodyJson: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000L,
    ): String = executePostJson(directOkHttp, url, bodyJson, headers, timeoutMs)

    private suspend fun executePostJson(
        base: OkHttpClient,
        url: String,
        bodyJson: String,
        headers: Map<String, String>,
        timeoutMs: Long,
    ): String = withContext(Dispatchers.IO) {
        val client = clientFor(base, timeoutMs)
        val rb = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .header("Accept", "application/json, text/plain, */*")
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                KairoDiagnosticLog.record("HTTP", "POST ${res.code} ${KairoDiagnosticLog.hostSummary(url)}")
                throw HttpException(res.code, "HTTP ${res.code} em $url", body)
            }
            body
        }
    }

    suspend fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 12_000L,
    ): ByteArray = executeGetBytes(okHttp, url, headers, timeoutMs)

    suspend fun getBytesDirect(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 25_000L,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
    ): ByteArray {
        if (YoutubeChunkRangePlanner.shouldChunkVideoPlayback(url)) {
            return getBytesChunkedDirect(url, headers, timeoutMs, onProgress)
        }
        return executeGetBytes(directOkHttp, url, headers, timeoutMs, onProgress)
    }

    /**
     * Downloads YouTube `videoplayback` media in 512 KB `&range=` slices so neither
     * unbounded-GET 403 nor n-parameter throttling slows offline downloads.
     */
    suspend fun getBytesChunkedDirect(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 25_000L,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
    ): ByteArray = withContext(Dispatchers.IO) {
        val client = clientFor(directOkHttp, timeoutMs)
        val out = java.io.ByteArrayOutputStream()
        var pos = 0L
        var knownTotal = YoutubeChunkRangePlanner.extractClen(url)
        var reqNum = 0
        val resolvedUa = YoutubeChunkRangePlanner.resolveUserAgentForUrl(url, headers)

        while (true) {
            coroutineContext.ensureActive()
            if (knownTotal > 0L && pos >= knownTotal) break
            val end = YoutubeChunkRangePlanner.computeChunkEnd(pos, -1L, knownTotal)
            val chunkUrl = YoutubeChunkRangePlanner.buildChunkUrl(url, pos, end, reqNum++)
            val rb = Request.Builder().url(chunkUrl).get()
            headers.forEach { (k, v) ->
                if (!k.equals("Range", ignoreCase = true)) rb.header(k, v)
            }
            if (!resolvedUa.isNullOrBlank() && headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                rb.header("User-Agent", resolvedUa)
            }
            val expectedLen = (end - pos + 1L).coerceAtLeast(1L)
            var got = 0
            client.newCall(rb.build()).execute().use { res ->
                if (res.code == 416 && pos > 0L) return@withContext out.toByteArray()
                if (!res.isSuccessful) {
                    KairoDiagnosticLog.record("HTTP", "CHUNK ${res.code} ${KairoDiagnosticLog.hostSummary(chunkUrl)}")
                    throw HttpException(res.code, "HTTP ${res.code} em $chunkUrl")
                }
                if (knownTotal <= 0L) {
                    val crTotal = YoutubeChunkRangePlanner.parseContentRangeTotal(res.header("Content-Range"))
                    if (crTotal > 0L) knownTotal = crTotal
                }
                val chunkBytes = res.body?.bytes() ?: ByteArray(0)
                if (chunkBytes.isEmpty()) return@withContext out.toByteArray()
                out.write(chunkBytes)
                got = chunkBytes.size
                pos += got
                onProgress?.invoke(pos, knownTotal)
            }
            if (got < expectedLen) break
        }
        out.toByteArray()
    }

    private suspend fun executeGetBytes(
        base: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null,
    ): ByteArray = withContext(Dispatchers.IO) {
        val client = clientFor(base, timeoutMs)
        val rb = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { res ->
            if (!res.isSuccessful) {
                KairoDiagnosticLog.record("HTTP", "BYTES ${res.code} ${KairoDiagnosticLog.hostSummary(url)}")
                throw HttpException(res.code, "HTTP ${res.code} em $url")
            }
            val body = res.body ?: return@withContext ByteArray(0)
            if (onProgress == null) {
                return@withContext body.bytes()
            }
            val total = body.contentLength()
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var downloaded = 0L
            body.byteStream().use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    downloaded += read
                    onProgress.invoke(downloaded, total)
                }
            }
            out.toByteArray()
        }
    }

    private val singleFlight = SingleFlightCache(cache)

    /** Ver [SingleFlightCache.cached]. */
    suspend fun <T : Any> cached(
        key: String,
        ttlMs: Long,
        loader: suspend () -> T?,
    ): T? = singleFlight.cached(key, ttlMs, loader)
}

class HttpException(
    val code: Int,
    message: String,
    val responseBody: String = "",
) : Exception(message)
