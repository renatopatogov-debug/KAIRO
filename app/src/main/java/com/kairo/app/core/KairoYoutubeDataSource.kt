package com.kairo.app.core

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.kairo.app.providers.YouTubeProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

/**
 * Pure Kotlin helper for YouTube chunked streaming & header matching (unit-tested on JVM).
 */
object YoutubeChunkRangePlanner {
    const val CHUNK_SIZE_BYTES = 524_288L // 512 KB slices prevent both 403 & n-param throttling
    private val CLEN_REGEX = Regex("[?&]clen=(\\d+)")
    private val CLIENT_REGEX = Regex("[?&]c=([A-Za-z0-9_]+)")

    fun shouldChunkVideoPlayback(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.contains("/videoplayback")) return false
        if (lower.contains(".m3u8") || lower.contains("playlist_type=live")) return false
        if (lower.contains("&range=") || lower.contains("?range=")) return false
        return true
    }

    fun extractClen(url: String): Long {
        return CLEN_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
    }

    fun parseContentRangeTotal(contentRangeHeader: String?): Long {
        val raw = contentRangeHeader?.trim() ?: return C.LENGTH_UNSET.toLong()
        val slash = raw.lastIndexOf('/')
        if (slash < 0 || slash + 1 >= raw.length) return C.LENGTH_UNSET.toLong()
        val tail = raw.substring(slash + 1).trim()
        if (tail == "*") return C.LENGTH_UNSET.toLong()
        return tail.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
    }

    fun computeChunkEnd(
        startPos: Long,
        requestedEndInclusive: Long,
        knownTotalLength: Long,
        chunkSize: Long = CHUNK_SIZE_BYTES,
    ): Long {
        var end = startPos + chunkSize - 1L
        if (requestedEndInclusive >= startPos) {
            end = min(end, requestedEndInclusive)
        }
        if (knownTotalLength > 0L) {
            end = min(end, knownTotalLength - 1L)
        }
        return end.coerceAtLeast(startPos)
    }

    fun buildChunkUrl(baseUrl: String, startPos: Long, endPos: Long, requestNumber: Int): String {
        val sep = if (baseUrl.contains('?')) '&' else '?'
        val sb = StringBuilder(baseUrl)
        sb.append(sep).append("range=").append(startPos).append('-').append(endPos)
        if (!baseUrl.contains("&rn=") && !baseUrl.contains("?rn=")) {
            sb.append("&rn=").append(requestNumber)
        }
        return sb.toString()
    }

    fun resolveUserAgentForUrl(url: String, explicitHeaders: Map<String, String> = emptyMap()): String? {
        explicitHeaders.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?.takeIf { it.isNotBlank() }?.let { return it }

        val client = CLIENT_REGEX.find(url)?.groupValues?.getOrNull(1)?.uppercase()
        return when (client) {
            "VISIONOS" -> YouTubeProvider.VISIONOS_USER_AGENT
            "IOS" -> YouTubeProvider.IOS_USER_AGENT
            "ANDROID" -> YouTubeProvider.ANDROID_USER_AGENT
            "ANDROID_VR" -> YouTubeProvider.VR_USER_AGENT
            else -> if (url.contains("googlevideo.com", ignoreCase = true)) {
                YouTubeProvider.VISIONOS_USER_AGENT
            } else {
                null
            }
        }
    }
}

/**
 * Media3 [DataSource] backed by OkHttp that transparently:
 * 1. Matches the exact InnerTube client `User-Agent` (VISIONOS / IOS / ANDROID / VR) per URL.
 * 2. Splits `/videoplayback` non-HLS requests into 512 KB `&range=start-end&rn=N` chunks,
 *    bypassing both YouTube GVS unbounded-Range 403 blocks and n-parameter bandwidth throttling.
 * 3. Streams HLS manifests/segments and generic URLs directly without extra overhead.
 */
@UnstableApi
class KairoYoutubeDataSource(
    private val okHttpClient: OkHttpClient,
    private val defaultHeaders: Map<String, String> = emptyMap(),
) : BaseDataSource(true) {

    class Factory(
        private val okHttpClient: OkHttpClient,
        private val defaultHeaders: Map<String, String> = emptyMap(),
    ) : DataSource.Factory {
        private var transferListener: TransferListener? = null

        fun setTransferListener(listener: TransferListener?): Factory {
            transferListener = listener
            return this
        }

        override fun createDataSource(): DataSource {
            val ds = KairoYoutubeDataSource(okHttpClient, defaultHeaders)
            transferListener?.let { ds.addTransferListener(it) }
            return ds
        }
    }

    private var currentDataSpec: DataSpec? = null
    private var delegateSource: DataSource? = null
    private val delegateListeners = ArrayList<TransferListener>()
    private var activeResponse: Response? = null
    private var activeStream: InputStream? = null
    private var responseHeaders: Map<String, List<String>> = emptyMap()
    private var opened = false

    override fun addTransferListener(transferListener: TransferListener) {
        super.addTransferListener(transferListener)
        delegateListeners.add(transferListener)
        delegateSource?.addTransferListener(transferListener)
    }

    private var baseUrl = ""
    private var mergedHeaders: Map<String, String> = emptyMap()
    private var currentPos = 0L
    private var requestedEndInclusive = -1L
    private var totalEntityLength = C.LENGTH_UNSET.toLong()
    private var currentChunkExpectedBytes = -1L
    private var currentChunkReadBytes = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var requestNumber = 0
    private var reachedTrueEof = false

    override fun open(dataSpec: DataSpec): Long {
        currentDataSpec = dataSpec
        val url = dataSpec.uri.toString()
        baseUrl = url

        val combined = LinkedHashMap<String, String>(defaultHeaders.size + dataSpec.httpRequestHeaders.size + 1)
        combined.putAll(defaultHeaders)
        combined.putAll(dataSpec.httpRequestHeaders)
        val resolvedUa = YoutubeChunkRangePlanner.resolveUserAgentForUrl(url, combined)
        if (!resolvedUa.isNullOrBlank() && combined.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            combined["User-Agent"] = resolvedUa
        }
        mergedHeaders = combined

        if (!YoutubeChunkRangePlanner.shouldChunkVideoPlayback(url)) {
            val delegate = OkHttpDataSource.Factory(okHttpClient)
                .setDefaultRequestProperties(combined)
                .createDataSource()
            delegateListeners.forEach { delegate.addTransferListener(it) }
            delegateSource = delegate
            opened = true
            return delegate.open(dataSpec)
        }

        delegateSource = null
        transferInitializing(dataSpec)

        currentPos = dataSpec.position.coerceAtLeast(0L)
        requestedEndInclusive = if (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length > 0L) {
            currentPos + dataSpec.length - 1L
        } else {
            -1L
        }
        reachedTrueEof = false
        requestNumber = 0
        totalEntityLength = YoutubeChunkRangePlanner.extractClen(url)

        if (!openNextChunk(dataSpec, isInitial = true)) {
            opened = true
            transferStarted(dataSpec)
            return 0L
        }
        opened = true
        transferStarted(dataSpec)
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            totalEntityLength > 0L -> (totalEntityLength - currentPos).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        return bytesRemaining
    }

    private fun openNextChunk(dataSpec: DataSpec, isInitial: Boolean): Boolean {
        closeCurrentStreamOnly()
        if (totalEntityLength > 0L && currentPos >= totalEntityLength) {
            reachedTrueEof = true
            return false
        }
        if (requestedEndInclusive >= 0L && currentPos > requestedEndInclusive) {
            reachedTrueEof = true
            return false
        }

        val endPos = YoutubeChunkRangePlanner.computeChunkEnd(
            startPos = currentPos,
            requestedEndInclusive = requestedEndInclusive,
            knownTotalLength = totalEntityLength,
        )
        val chunkUrl = YoutubeChunkRangePlanner.buildChunkUrl(baseUrl, currentPos, endPos, requestNumber++)
        val reqBuilder = Request.Builder().url(chunkUrl).get()
        mergedHeaders.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }

        val res = try {
            okHttpClient.newCall(reqBuilder.build()).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        responseHeaders = res.headers.toMultimap()

        // HTTP 416 at subsequent chunk boundary simply indicates EOF
        if (!isInitial && res.code == 416) {
            res.close()
            reachedTrueEof = true
            return false
        }

        if (!res.isSuccessful) {
            val code = res.code
            val msg = res.message
            res.close()
            throw HttpDataSource.InvalidResponseCodeException(
                code,
                msg,
                null,
                responseHeaders,
                dataSpec,
                ByteArray(0),
            )
        }

        if (totalEntityLength <= 0L) {
            val crTotal = YoutubeChunkRangePlanner.parseContentRangeTotal(res.header("Content-Range"))
            if (crTotal > 0L) totalEntityLength = crTotal
        }

        currentChunkExpectedBytes = (endPos - currentPos + 1L).coerceAtLeast(1L)
        currentChunkReadBytes = 0L
        activeResponse = res
        activeStream = res.body?.byteStream()
        return activeStream != null
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        delegateSource?.let { return it.read(buffer, offset, length) }
        if (length == 0) return 0
        if (bytesRemaining == 0L || reachedTrueEof) return C.RESULT_END_OF_INPUT

        val spec = currentDataSpec ?: return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            min(length.toLong(), bytesRemaining).toInt()
        } else {
            length
        }

        while (true) {
            val stream = activeStream ?: return C.RESULT_END_OF_INPUT
            val read = try {
                stream.read(buffer, offset, toRead)
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    spec,
                    HttpDataSource.HttpDataSourceException.TYPE_READ,
                )
            }

            if (read != -1) {
                currentPos += read
                currentChunkReadBytes += read
                if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                    bytesRemaining -= read
                }
                bytesTransferred(read)
                return read
            }

            if (currentChunkReadBytes == 0L || currentChunkReadBytes < currentChunkExpectedBytes) {
                reachedTrueEof = true
                return C.RESULT_END_OF_INPUT
            }
            if (!openNextChunk(spec, isInitial = false)) {
                return C.RESULT_END_OF_INPUT
            }
        }
    }

    override fun getUri(): Uri? = delegateSource?.uri ?: currentDataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegateSource?.responseHeaders ?: responseHeaders

    private fun closeCurrentStreamOnly() {
        runCatching { activeStream?.close() }
        runCatching { activeResponse?.close() }
        activeStream = null
        activeResponse = null
    }

    override fun close() {
        delegateSource?.let {
            runCatching { it.close() }
            delegateSource = null
            currentDataSpec = null
            opened = false
            return
        }
        closeCurrentStreamOnly()
        currentDataSpec = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
