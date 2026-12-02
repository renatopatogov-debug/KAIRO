package com.kairo.app.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.File
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

val KairoJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    encodeDefaults = true
}

class TtlMemoryCache(private val maxEntries: Int = 250) {
    private data class Entry(val value: Any, val expiresAtMs: Long)
    private val map = ConcurrentHashMap<String, Entry>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(key: String): T? {
        val entry = map[key] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            map.remove(key)
            return null
        }
        return entry.value as? T
    }

    fun <T : Any> put(key: String, value: T, ttlMs: Long) {
        if (map.size >= maxEntries) {
            val now = System.currentTimeMillis()
            map.entries.removeIf { it.value.expiresAtMs < now }
            if (map.size >= maxEntries) {
                map.keys.take(maxEntries / 4).forEach { map.remove(it) }
            }
        }
        map[key] = Entry(value, System.currentTimeMillis() + ttlMs)
    }

    fun clear() = map.clear()
}

class KairoHttpClient(context: Context) {

    companion object {
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
        const val KAIRO_UA = "KAIRO-Android/1.0"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    val cache = TtlMemoryCache()

    @Volatile
    var dohEnabled: Boolean = true

    private val bootstrapClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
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

    private val smartHeaderInterceptor = Interceptor { chain ->
        val req = chain.request()
        val host = req.url.host.lowercase()
        val builder = req.newBuilder()

        if (req.header("User-Agent") == null) {
            val ua = when {
                host.endsWith("mangadex.org") || host.endsWith("mangadex.network") -> KAIRO_UA
                host.contains("tomatoanimes") || host.contains("betomato") -> "okhttp/4.11.0"
                else -> BROWSER_UA
            }
            builder.header("User-Agent", ua)
        }

        if (req.header("Referer") == null) {
            when {
                host.endsWith("2xstorage.com") || host.endsWith("kakamanga.com") ->
                    builder.header("Referer", "https://www.kakamanga.com/")
                host.endsWith("mangadex.org") || host.endsWith("mangadex.network") ->
                    builder.header("Referer", "https://mangadex.org/")
                host.endsWith("animesfhd.net") ->
                    builder.header("Referer", "https://animesfhd.net/")
                host.endsWith("myembed.biz") ->
                    builder.header("Referer", "https://assistiranimesonline.net/")
            }
        }

        chain.proceed(builder.build())
    }

    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(File(context.cacheDir, "http_cache"), 30L * 1024L * 1024L))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .dns(
            object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val lower = hostname.lowercase()
                    val shouldUseDoh = dohEnabled && (
                        lower.endsWith("mangadex.org") ||
                            lower.endsWith("mangadex.network") ||
                            lower.endsWith("2xstorage.com") ||
                            lower.endsWith("kakamanga.com") ||
                            lower.endsWith("otakulogia.com") ||
                            lower.endsWith("animesfhd.net")
                        )
                    return if (shouldUseDoh) {
                        try {
                            dohDns.lookup(hostname)
                        } catch (_: Throwable) {
                            okhttp3.Dns.SYSTEM.lookup(hostname)
                        }
                    } else {
                        okhttp3.Dns.SYSTEM.lookup(hostname)
                    }
                }
            },
        )
        .addInterceptor(smartHeaderInterceptor)
        .build()

    suspend fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_500L,
    ): String = withContext(Dispatchers.IO) {
        val client = if (timeoutMs != 15_000L) {
            okHttp.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        } else {
            okHttp
        }
        val rb = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { res ->
            if (!res.isSuccessful) {
                throw HttpException(res.code, "HTTP ${res.code} em $url")
            }
            res.body?.string().orEmpty()
        }
    }

    suspend fun postJson(
        url: String,
        bodyJson: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_500L,
    ): String = withContext(Dispatchers.IO) {
        val client = if (timeoutMs != 15_000L) {
            okHttp.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        } else {
            okHttp
        }
        val rb = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .header("Accept", "application/json, text/plain, */*")
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw HttpException(res.code, "HTTP ${res.code} em $url", body)
            }
            body
        }
    }

    suspend fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 12_000L,
    ): ByteArray = withContext(Dispatchers.IO) {
        val client = okHttp.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val rb = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { res ->
            if (!res.isSuccessful) {
                throw HttpException(res.code, "HTTP ${res.code} em $url")
            }
            res.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend inline fun <T : Any> cached(
        key: String,
        ttlMs: Long,
        crossinline loader: suspend () -> T?,
    ): T? {
        cache.get<T>(key)?.let { return it }
        val loaded = loader() ?: return null
        if (loaded is Collection<*> && loaded.isEmpty()) return loaded
        cache.put(key, loaded, ttlMs)
        return loaded
    }
}

class HttpException(
    val code: Int,
    message: String,
    val responseBody: String = "",
) : Exception(message)
