package com.kairo.app.providers

import com.kairo.app.core.EjsInput
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.SapisidAuth
import com.kairo.app.core.YouTubeEjsSolver
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.model.YouTubeChannelDetail
import com.kairo.app.model.YouTubeProviderMode
import com.kairo.app.model.YouTubeVideo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder

/**
 * Pure JVM helper for YouTube audio bitrate & video data-saver stream selection.
 */
object YouTubeQualityPolicy {
    private val HEIGHT_REGEX = Regex("(\\d{3,4})p")

    fun selectAdaptiveAudio(formats: List<JsonObject>, quality: AudioQuality): JsonObject? {
        val usable = formats.filter {
            val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
            mime.startsWith("audio/") && !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
        }
        if (usable.isEmpty()) return null

        val cap = quality.maxBitrateBps
        if (cap == null) {
            return usable.maxByOrNull {
                val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val br = it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L
                val opusBonus = if (mime.contains("opus", ignoreCase = true) || mime.startsWith("audio/webm")) 50_000L else 0L
                br + opusBonus
            }
        }

        val withinCap = usable.filter { (it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L) in 1L..cap }
        return if (quality == AudioQuality.DATA_SAVER) {
            // Lowest playable audio bitrate, preferring OPUS when available under cap
            (withinCap.ifEmpty { usable }).minByOrNull {
                val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val br = it["bitrate"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE
                val opusDiscount = if (mime.contains("opus", ignoreCase = true) || mime.startsWith("audio/webm")) -5_000L else 0L
                br + opusDiscount
            }
        } else {
            // Balanced: highest bitrate <= cap, else lowest available
            withinCap.maxByOrNull {
                val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val br = it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L
                val opusBonus = if (mime.contains("opus", ignoreCase = true) || mime.startsWith("audio/webm")) 20_000L else 0L
                br + opusBonus
            } ?: usable.minByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE }
        }
    }

    fun selectDefaultVideoIndex(streams: List<VideoStreamCandidate>, dataSaver: Boolean): Int {
        if (!dataSaver || streams.isEmpty()) return 0
        val parsed = streams.mapIndexedNotNull { idx, s ->
            val h = HEIGHT_REGEX.find(s.label)?.groupValues?.get(1)?.toIntOrNull()
            if (h != null) idx to h else null
        }
        if (parsed.isEmpty()) return 0
        // Prefer <= 480p (largest up to 480p), otherwise smallest available resolution
        val saverMatch = parsed.filter { it.second <= 480 }.maxByOrNull { it.second }
            ?: parsed.minByOrNull { it.second }
        return saverMatch?.first ?: 0
    }
}

data class YouTubeSearchResult(
    val videos: List<YouTubeVideo>,
    val channels: List<FollowedChannel>,
)

data class ResolvedAudioStream(
    val url: String,
    val codec: String, // e.g. "OPUS", "AAC", "FLAC"
    val bitrateKbps: Int, // e.g. 160, 1411, 2304
    val mimeType: String = "audio/webm",
    val headers: Map<String, String> = emptyMap(),
    val sourceLabel: String = "KAIRO AUDIO · DIRECT",
    val inlineDashMpdXml: String? = null,
    val hifiFallbackNote: String? = null,
    val isrc: String? = null,
    val sampleRateHz: Int = 0,
) {
    val codecBadge: String
        get() = if (bitrateKbps > 0) "$codec · ${bitrateKbps}KBPS" else codec
}

object YouTubeParser {
    private val VIDEO_ID_REGEX = Regex(
        "(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{11})",
    )
    private val RAW_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val CHANNEL_ID_REGEX = Regex("channel/(UC[A-Za-z0-9_-]{22})")
    private val RAW_CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")
    private val HANDLE_REGEX = Regex("(?:youtube\\.com/|@)([A-Za-z0-9_.-]{3,})")
    private val ATOM_ENTRY_REGEX = Regex("<entry>([\\s\\S]*?)</entry>")

    /** "2026-12-18" (data crua do RSS dos canais) vira "há 3 dias"; outros textos passam direto. */
    fun friendlyPublished(text: String, today: java.time.LocalDate = java.time.LocalDate.now()): String {
        if (!ISO_DATE_REGEX.matches(text)) return text
        val date = runCatching { java.time.LocalDate.parse(text) }.getOrNull() ?: return text
        val days = java.time.temporal.ChronoUnit.DAYS.between(date, today)
        fun ago(n: Long, one: String, many: String) = "há $n ${if (n == 1L) one else many}"
        return when {
            days <= 0L -> "hoje"
            days == 1L -> "ontem"
            days < 7L -> ago(days, "dia", "dias")
            days < 30L -> ago(days / 7, "semana", "semanas")
            days < 365L -> ago((days / 30).coerceAtMost(11), "mês", "meses")
            else -> ago(days / 365, "ano", "anos")
        }
    }

    private val ISO_DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")

    fun extractVideoId(input: String): String? {
        val trimmed = input.trim()
        if (RAW_VIDEO_ID.matches(trimmed)) return trimmed
        return VIDEO_ID_REGEX.find(trimmed)?.groupValues?.get(1)
    }

    fun extractChannelId(input: String): String? {
        val trimmed = input.trim()
        if (RAW_CHANNEL_ID.matches(trimmed)) return trimmed
        return CHANNEL_ID_REGEX.find(trimmed)?.groupValues?.get(1)
    }

    fun extractHandle(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.startsWith("@")) return trimmed
        return HANDLE_REGEX.find(trimmed)?.groupValues?.get(1)?.let { "@$it" }
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return ""
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private fun decodeXml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .trim()

    private fun xmlTag(block: String, tag: String): String? {
        val m = Regex("<$tag[^>]*>([\\s\\S]*?)</$tag>").find(block) ?: return null
        return decodeXml(m.groupValues[1])
    }

    fun parseChannelAtomXml(xml: String, fallbackChannelId: String = ""): Pair<String?, List<YouTubeVideo>> {
        val header = xml.substringBefore("<entry>")
        val channelName = xmlTag(header, "name") ?: xmlTag(header, "title")
        val channelId = xmlTag(header, "yt:channelId") ?: fallbackChannelId

        val videos = ATOM_ENTRY_REGEX.findAll(xml).mapNotNull { m ->
            val entry = m.groupValues[1]
            val vid = xmlTag(entry, "yt:videoId") ?: return@mapNotNull null
            val title = xmlTag(entry, "title") ?: return@mapNotNull null
            val author = xmlTag(entry, "name") ?: channelName ?: "YouTube"
            val published = xmlTag(entry, "published")?.take(10).orEmpty()
            YouTubeVideo(
                videoId = vid,
                title = title,
                channel = author,
                channelId = channelId.takeIf { it.isNotBlank() },
                thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                publishedText = published,
            )
        }.toList()

        return channelName to videos
    }

    /**
     * Parses YouTube Web InnerTube `/browse` channel response (`lockupViewModel`,
     * `videoRenderer`, `channelMetadataRenderer`, `pageHeaderViewModel`).
     */
    fun parseChannelBrowseJson(root: JsonObject, fallback: FollowedChannel): YouTubeChannelDetail {
        val channelMeta = findFirstObj(root, "channelMetadataRenderer")
        val pageHeader = findFirstObj(root, "pageHeaderViewModel")
        val title = channelMeta?.get("title")?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: fallback.name
        val description = channelMeta?.get("description")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val avatar = ((channelMeta?.get("avatar") as? JsonObject)?.get("thumbnails") as? JsonArray)
            ?.lastOrNull()?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            ?: fallback.avatarUrl
        val banner = findAllObjs(root, "imageBannerViewModel")
            .firstOrNull()
            ?.let { (it["image"] as? JsonObject)?.get("sources") as? JsonArray }
            ?.lastOrNull()
            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }

        val headerParts = ArrayList<String>()
        val metaRows = (((pageHeader?.get("metadata") as? JsonObject)
            ?.get("contentMetadataViewModel") as? JsonObject)
            ?.get("metadataRows") as? JsonArray)
        metaRows?.forEach { row ->
            val parts = (row as? JsonObject)?.get("metadataParts") as? JsonArray
            parts?.forEach { p ->
                val txt = (((p as? JsonObject)?.get("text") as? JsonObject)?.get("content") as? kotlinx.serialization.json.JsonPrimitive)
                    ?.contentOrNull?.trim()
                if (!txt.isNullOrBlank()) headerParts.add(txt)
            }
        }
        val handle = headerParts.firstOrNull { it.startsWith("@") } ?: fallback.handle
        val subscriberText = headerParts.filterNot { it.startsWith("@") }.joinToString(" · ")

        val videos = ArrayList<YouTubeVideo>()
        for (lv in findAllObjs(root, "lockupViewModel")) {
            val vid = lv["contentId"]?.jsonPrimitive?.contentOrNull ?: continue
            val meta = lv["metadata"] as? JsonObject ?: continue
            val lockupMeta = meta["lockupMetadataViewModel"] as? JsonObject ?: continue
            val vTitle = (lockupMeta["title"] as? JsonObject)?.get("content")?.jsonPrimitive?.contentOrNull?.trim()
                ?: continue
            val vMetaParts = (((lockupMeta["metadata"] as? JsonObject)
                ?.get("contentMetadataViewModel") as? JsonObject)
                ?.get("metadataRows") as? JsonArray)
                ?.flatMap { row ->
                    ((row as? JsonObject)?.get("metadataParts") as? JsonArray)
                        ?.mapNotNull { p ->
                            (((p as? JsonObject)?.get("text") as? JsonObject)?.get("content")?.jsonPrimitive?.contentOrNull?.trim())
                        }.orEmpty()
                }.orEmpty()
            val pubText = vMetaParts.joinToString(" · ")
            val thumbVm = (lv["contentImage"] as? JsonObject)?.get("thumbnailViewModel") as? JsonObject
            val thumbUrl = (thumbVm?.get("image") as? JsonObject)?.get("sources")?.let { arr ->
                (arr as? JsonArray)?.lastOrNull()?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            } ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
            val durText = (thumbVm?.get("overlays") as? JsonArray)
                ?.flatMap { ov ->
                    (((ov as? JsonObject)?.get("thumbnailBottomOverlayViewModel") as? JsonObject)
                        ?.get("badges") as? JsonArray).orEmpty()
                }
                ?.firstNotNullOfOrNull { b ->
                    ((b as? JsonObject)?.get("thumbnailBadgeViewModel") as? JsonObject)
                        ?.get("text")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.contains(":") }
                }.orEmpty()

            videos.add(
                YouTubeVideo(
                    videoId = vid,
                    title = vTitle,
                    channel = title,
                    channelId = fallback.channelId,
                    durationText = durText,
                    thumbnailUrl = thumbUrl,
                    publishedText = pubText,
                ),
            )
        }

        // Legacy fallback if InnerTube returns videoRenderer / gridVideoRenderer
        if (videos.isEmpty()) {
            for (k in listOf("gridVideoRenderer", "videoRenderer")) {
                for (r in findAllObjs(root, k)) {
                    val vid = r["videoId"]?.jsonPrimitive?.contentOrNull ?: continue
                    val vTitle = readObjRunsText(r["title"] as? JsonObject) ?: continue
                    val durText = readObjRunsText(r["lengthText"] as? JsonObject).orEmpty()
                    val pubText = listOfNotNull(
                        readObjRunsText(r["shortViewCountText"] as? JsonObject),
                        readObjRunsText(r["publishedTimeText"] as? JsonObject),
                    ).joinToString(" · ")
                    videos.add(
                        YouTubeVideo(
                            videoId = vid,
                            title = vTitle,
                            channel = title,
                            channelId = fallback.channelId,
                            durationText = durText,
                            thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                            publishedText = pubText,
                        ),
                    )
                }
            }
        }

        return YouTubeChannelDetail(
            channel = fallback.copy(name = title, handle = handle, avatarUrl = avatar),
            bannerUrl = banner,
            subscriberText = subscriberText,
            description = description,
            videos = videos.distinctBy { it.videoId }.take(40),
        )
    }

    private fun readObjRunsText(obj: JsonObject?): String? {
        obj ?: return null
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        val runs = obj["runs"] as? JsonArray ?: return null
        return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("").takeIf { it.isNotBlank() }
    }

    private fun findFirstObj(root: JsonElement, key: String): JsonObject? = findAllObjs(root, key).firstOrNull()

    private fun findAllObjs(root: JsonElement, key: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    (el[key] as? JsonObject)?.let(out::add)
                    el.values.forEach(::walk)
                }
                is JsonArray -> el.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return out
    }
}

/**
 * Direct InnerTube client modeled on NewPipeExtractor / Metrolist / Vivi architecture:
 * - Always uses `http.postJsonDirect` / `http.getTextDirect` (Android system DNS, zero DoH/Cloudflare/proxy)
 *   so `googlevideo.com` URLs match the device IP and never fail with HTTP 403.
 * - Primary playback profile: `VISIONOS` (1.04) with `X-Goog-Api-Format-Version: 2`, `t`, `cpn`, and
 *   live `visitorData` (returns unblocked HLS Auto + 1080p/720p H.264 + OPUS 160kbps / AAC 128kbps).
 * - Secondary fallback: `ANDROID` (20.10.38) progressive/adaptive, followed by `IOS`, `ANDROID_VR`, and Piped.
 */
class YouTubeProvider(
    private val http: KairoHttpClient,
    private val ejsSolver: YouTubeEjsSolver? = null,
) {

    companion object {
        private const val YT_WEB_API = "https://www.youtube.com/youtubei/v1"
        private const val YT_MOBILE_API = "https://youtubei.googleapis.com/youtubei/v1"

        /** Vídeo musical de grande gravadora, usado só no teste de saúde das fontes. */
        const val HEALTH_PROBE_VIDEO_ID = "kJQP7kiw5Fk"

        const val VISIONOS_CLIENT_VERSION = "1.04"
        const val VISIONOS_USER_AGENT =
            "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; BR)"

        const val ANDROID_CLIENT_VERSION = "20.10.38"
        const val ANDROID_USER_AGENT =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"

        const val IOS_CLIENT_VERSION = "20.10.4"
        const val IOS_USER_AGENT =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        private const val VR_CLIENT_VERSION = "1.61.48"
        const val VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

        private const val MWEB_CLIENT_VERSION = "2.20250213.01.00"
        const val MWEB_USER_AGENT = YouTubeEjsSolver.MWEB_USER_AGENT

        private const val WEB_CLIENT_VERSION = "2.20250310.01.00"
        private const val NONCE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    }

    private fun randomToken(len: Int): String = buildString(len) {
        repeat(len) { append(NONCE_ALPHABET.random()) }
    }

    private data class InnerTubeProfile(
        val label: String,
        val userAgent: String,
        val clientNameHeader: String,
        val clientVersion: String,
        val extraHeaders: Map<String, String> = emptyMap(),
        val includeCpn: Boolean = false,
        val buildEndpoint: (videoId: String) -> String,
        val buildContext: (visitorData: String?) -> JsonObject,
    )

    private val visionOsProfile = InnerTubeProfile(
        label = "YouTube Direct",
        userAgent = VISIONOS_USER_AGENT,
        clientNameHeader = "101",
        clientVersion = VISIONOS_CLIENT_VERSION,
        extraHeaders = mapOf("X-Goog-Api-Format-Version" to "2"),
        includeCpn = true,
        buildEndpoint = { vid -> "$YT_MOBILE_API/player?prettyPrint=false&t=${randomToken(12)}&id=$vid" },
        buildContext = { visitor ->
            buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "VISIONOS")
                    put("clientVersion", VISIONOS_CLIENT_VERSION)
                    put("clientScreen", "WATCH")
                    put("platform", "MOBILE")
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice17,1")
                    put("osName", "visionOS")
                    put("osVersion", "26.6.0.23O770")
                    put("hl", "pt")
                    put("gl", "BR")
                    if (!visitor.isNullOrBlank()) put("visitorData", visitor)
                })
            }
        },
    )

    private val androidProfile = InnerTubeProfile(
        label = "Android Fallback",
        userAgent = ANDROID_USER_AGENT,
        clientNameHeader = "3",
        clientVersion = ANDROID_CLIENT_VERSION,
        buildEndpoint = { "$YT_MOBILE_API/player?prettyPrint=false" },
        buildContext = { visitor ->
            buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "ANDROID")
                    put("clientVersion", ANDROID_CLIENT_VERSION)
                    put("osName", "Android")
                    put("osVersion", "14")
                    put("androidSdkVersion", 34)
                    put("hl", "pt")
                    put("gl", "BR")
                    if (!visitor.isNullOrBlank()) put("visitorData", visitor)
                })
            }
        },
    )

    private val iosProfile = InnerTubeProfile(
        label = "InnerTube iOS",
        userAgent = IOS_USER_AGENT,
        clientNameHeader = "5",
        clientVersion = IOS_CLIENT_VERSION,
        buildEndpoint = { "$YT_MOBILE_API/player?prettyPrint=false" },
        buildContext = { visitor ->
            buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "IOS")
                    put("clientVersion", IOS_CLIENT_VERSION)
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.2.22D82")
                    put("hl", "pt")
                    put("gl", "BR")
                    if (!visitor.isNullOrBlank()) put("visitorData", visitor)
                })
            }
        },
    )

    private val androidVrProfile = InnerTubeProfile(
        label = "InnerTube VR",
        userAgent = VR_USER_AGENT,
        clientNameHeader = "28",
        clientVersion = VR_CLIENT_VERSION,
        buildEndpoint = { "$YT_MOBILE_API/player?prettyPrint=false" },
        buildContext = { visitor ->
            buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", VR_CLIENT_VERSION)
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("androidSdkVersion", 32)
                    put("hl", "pt")
                    put("gl", "BR")
                    if (!visitor.isNullOrBlank()) put("visitorData", visitor)
                })
            }
        },
    )

    private fun innertubeWebContext(visitorData: String?): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB")
            put("clientVersion", WEB_CLIENT_VERSION)
            put("hl", "pt")
            put("gl", "BR")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
        })
    }

    /**
     * Obtém e armazena em cache (6h) um `visitorData` real do Google InnerTube.
     */
    suspend fun getVisitorData(forVisionOs: Boolean = false): String? {
        val cacheKey = if (forVisionOs) "yt:visitor_visionos" else "yt:visitor_data"
        val profile = if (forVisionOs) visionOsProfile else iosProfile
        val url = if (forVisionOs) "$YT_WEB_API/visitor_id?prettyPrint=false" else "$YT_MOBILE_API/visitor_id?prettyPrint=false"
        return http.cached(cacheKey, 6 * 3600_000L) {
            runCatching {
                val payload = buildJsonObject {
                    put("context", profile.buildContext(null))
                }.toString()
                val raw = http.postJsonDirect(
                    url,
                    payload,
                    headers = mapOf(
                        "User-Agent" to profile.userAgent,
                        "X-YouTube-Client-Name" to profile.clientNameHeader,
                        "X-YouTube-Client-Version" to profile.clientVersion,
                    ),
                    timeoutMs = 5_000L,
                )
                val root = KairoJson.parseToJsonElement(raw).jsonObject
                (root["responseContext"] as? JsonObject)
                    ?.get("visitorData")?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }
    }

    fun invalidateAudioCache(videoId: String) {
        val cleanId = YouTubeParser.extractVideoId(videoId) ?: videoId
        AudioQuality.entries.forEach { q ->
            http.cache.remove("yt:audio_v4:${q.name}:$cleanId")
        }
        http.cache.remove("yt:streams_v3:$cleanId")
        http.cache.remove("yt:visitor_visionos")
        http.cache.remove("yt:visitor_data")
    }

    private fun hasCustomEndpoint(endpoint: String): Boolean {
        val trimmed = endpoint.trim().trimEnd('/')
        if (!trimmed.startsWith("http")) return false
        // Ignore dead legacy defaults so AUTO never stalls 6s+
        if (trimmed.contains("pipedapi.kavin.rocks")) return false
        return true
    }

    /* ==================== Search ==================== */

    suspend fun search(
        query: String,
        customEndpoint: String,
        mode: YouTubeProviderMode = YouTubeProviderMode.AUTO,
    ): YouTubeSearchResult {
        val q = query.trim()
        if (q.isEmpty()) return YouTubeSearchResult(emptyList(), emptyList())

        return when (mode) {
            YouTubeProviderMode.PIPED -> searchPiped(q, customEndpoint)
            YouTubeProviderMode.INVIDIOUS -> searchInvidious(q, customEndpoint)
            YouTubeProviderMode.INNERTUBE -> searchInnerTube(q)
            YouTubeProviderMode.AUTO -> {
                val it = runCatching { searchInnerTube(q) }.getOrNull()
                if (it != null && (it.videos.isNotEmpty() || it.channels.isNotEmpty())) {
                    return it
                }
                if (hasCustomEndpoint(customEndpoint)) {
                    val piped = runCatching { searchPiped(q, customEndpoint) }.getOrNull()
                    if (piped != null && (piped.videos.isNotEmpty() || piped.channels.isNotEmpty())) {
                        return piped
                    }
                    return searchInvidious(q, customEndpoint)
                }
                YouTubeSearchResult(emptyList(), emptyList())
            }
        }
    }

    private suspend fun searchInnerTube(query: String): YouTubeSearchResult {
        val visitor = getVisitorData()
        val body = buildJsonObject {
            put("context", innertubeWebContext(visitor))
            put("query", query)
        }.toString()
        val hdrs = LinkedHashMap<String, String>().apply {
            put("User-Agent", KairoHttpClient.BROWSER_UA)
            put("Origin", "https://www.youtube.com")
            put("Referer", "https://www.youtube.com/")
            put("X-YouTube-Client-Name", "1")
            put("X-YouTube-Client-Version", WEB_CLIENT_VERSION)
            if (!visitor.isNullOrBlank()) put("X-Goog-Visitor-Id", visitor)
        }
        val raw = http.postJsonDirect(
            "$YT_WEB_API/search?prettyPrint=false",
            body,
            headers = hdrs,
            timeoutMs = 7_000L,
        )
        val root = KairoJson.parseToJsonElement(raw).jsonObject
        val videos = ArrayList<YouTubeVideo>()
        val channels = ArrayList<FollowedChannel>()
        collectSearchRenderers(root, videos, channels)
        return YouTubeSearchResult(
            videos = videos.distinctBy { it.videoId }.take(25),
            channels = channels.distinctBy { it.channelId }.take(8),
        )
    }

    private fun readRunsText(obj: JsonObject?): String? {
        if (obj == null) return null
        obj["simpleText"]?.jsonPrimitive?.contentOrNull?.let { return it }
        val runs = obj["runs"] as? JsonArray ?: return null
        return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .takeIf { it.isNotBlank() }
    }

    private fun collectSearchRenderers(
        el: JsonElement,
        videos: MutableList<YouTubeVideo>,
        channels: MutableList<FollowedChannel>,
    ) {
        when (el) {
            is JsonObject -> {
                (el["videoRenderer"] as? JsonObject)?.let { vr ->
                    val vid = vr["videoId"]?.jsonPrimitive?.contentOrNull
                    val title = readRunsText(vr["title"] as? JsonObject)
                    val channel = readRunsText(vr["ownerText"] as? JsonObject)
                        ?: readRunsText(vr["longBylineText"] as? JsonObject)
                        ?: "YouTube"
                    val chId = ((((vr["ownerText"] as? JsonObject)?.get("runs") as? JsonArray)
                        ?.firstOrNull() as? JsonObject)
                        ?.get("navigationEndpoint") as? JsonObject)
                        ?.get("browseEndpoint")?.let { (it as? JsonObject)?.get("browseId")?.jsonPrimitive?.contentOrNull }
                    val durText = readRunsText(vr["lengthText"] as? JsonObject).orEmpty()
                    val pubText = readRunsText(vr["publishedTimeText"] as? JsonObject).orEmpty()
                    if (!vid.isNullOrBlank() && !title.isNullOrBlank()) {
                        videos.add(
                            YouTubeVideo(
                                videoId = vid,
                                title = title,
                                channel = channel,
                                channelId = chId,
                                durationText = durText,
                                thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                                publishedText = pubText,
                            ),
                        )
                    }
                    return
                }
                (el["channelRenderer"] as? JsonObject)?.let { cr ->
                    val cid = cr["channelId"]?.jsonPrimitive?.contentOrNull
                    val name = readRunsText(cr["title"] as? JsonObject)
                    val avatar = ((cr["thumbnail"] as? JsonObject)?.get("thumbnails") as? JsonArray)
                        ?.lastOrNull()
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                        ?.let { if (it.startsWith("//")) "https:$it" else it }
                    val handle = ((cr["navigationEndpoint"] as? JsonObject)
                        ?.get("commandMetadata") as? JsonObject)
                        ?.get("webCommandMetadata")?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                    if (!cid.isNullOrBlank() && !name.isNullOrBlank()) {
                        channels.add(
                            FollowedChannel(
                                channelId = cid,
                                name = name,
                                handle = handle?.trimStart('/'),
                                avatarUrl = avatar,
                            ),
                        )
                    }
                    return
                }
                el.values.forEach { collectSearchRenderers(it, videos, channels) }
            }
            is JsonArray -> el.forEach { collectSearchRenderers(it, videos, channels) }
            else -> Unit
        }
    }

    private suspend fun searchPiped(query: String, customEndpoint: String): YouTubeSearchResult {
        val base = customEndpoint.trim().trimEnd('/')
        if (!base.startsWith("http")) return YouTubeSearchResult(emptyList(), emptyList())
        val enc = URLEncoder.encode(query, "UTF-8")
        val raw = runCatching { http.getTextDirect("$base/search?q=$enc&filter=all", timeoutMs = 4_500L) }.getOrNull()
            ?: return YouTubeSearchResult(emptyList(), emptyList())
        val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return YouTubeSearchResult(emptyList(), emptyList())
        val items = obj["items"] as? JsonArray ?: return YouTubeSearchResult(emptyList(), emptyList())
        val videos = ArrayList<YouTubeVideo>()
        val channels = ArrayList<FollowedChannel>()
        for (el in items) {
            val it = el as? JsonObject ?: continue
            val type = it["type"]?.jsonPrimitive?.contentOrNull
            val url = it["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (type == "stream") {
                val vid = YouTubeParser.extractVideoId(url) ?: url.removePrefix("/watch?v=").take(11)
                if (vid.length != 11) continue
                val dur = it["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                videos.add(
                    YouTubeVideo(
                        videoId = vid,
                        title = it["title"]?.jsonPrimitive?.contentOrNull ?: "Vídeo",
                        channel = it["uploaderName"]?.jsonPrimitive?.contentOrNull ?: "YouTube",
                        channelId = it["uploaderUrl"]?.jsonPrimitive?.contentOrNull?.removePrefix("/channel/"),
                        durationText = YouTubeParser.formatDuration(dur),
                        durationSec = dur,
                        thumbnailUrl = it["thumbnail"]?.jsonPrimitive?.contentOrNull
                            ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                        publishedText = it["uploadedDate"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    ),
                )
            } else if (type == "channel") {
                val cid = url.removePrefix("/channel/")
                if (cid.startsWith("UC")) {
                    channels.add(
                        FollowedChannel(
                            channelId = cid,
                            name = it["name"]?.jsonPrimitive?.contentOrNull ?: cid,
                            avatarUrl = it["thumbnail"]?.jsonPrimitive?.contentOrNull,
                        ),
                    )
                }
            }
        }
        return YouTubeSearchResult(
            videos = videos.distinctBy { it.videoId },
            channels = channels.distinctBy { it.channelId },
        )
    }

    private suspend fun searchInvidious(query: String, customEndpoint: String): YouTubeSearchResult {
        val base = customEndpoint.trim().trimEnd('/')
        if (!base.startsWith("http")) return YouTubeSearchResult(emptyList(), emptyList())
        val enc = URLEncoder.encode(query, "UTF-8")
        val raw = runCatching { http.getTextDirect("$base/api/v1/search?q=$enc", timeoutMs = 4_500L) }.getOrNull()
            ?: return YouTubeSearchResult(emptyList(), emptyList())
        val arr = runCatching { KairoJson.parseToJsonElement(raw).jsonArray }.getOrNull()
            ?: return YouTubeSearchResult(emptyList(), emptyList())
        val videos = ArrayList<YouTubeVideo>()
        val channels = ArrayList<FollowedChannel>()
        for (el in arr) {
            val it = el as? JsonObject ?: continue
            val type = it["type"]?.jsonPrimitive?.contentOrNull
            if (type == "video") {
                val vid = it["videoId"]?.jsonPrimitive?.contentOrNull ?: continue
                val dur = it["lengthSeconds"]?.jsonPrimitive?.longOrNull ?: 0L
                videos.add(
                    YouTubeVideo(
                        videoId = vid,
                        title = it["title"]?.jsonPrimitive?.contentOrNull ?: "Vídeo",
                        channel = it["author"]?.jsonPrimitive?.contentOrNull ?: "YouTube",
                        channelId = it["authorId"]?.jsonPrimitive?.contentOrNull,
                        durationText = YouTubeParser.formatDuration(dur),
                        durationSec = dur,
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                        publishedText = it["publishedText"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    ),
                )
            } else if (type == "channel") {
                val cid = it["authorId"]?.jsonPrimitive?.contentOrNull ?: continue
                channels.add(
                    FollowedChannel(
                        channelId = cid,
                        name = it["author"]?.jsonPrimitive?.contentOrNull ?: cid,
                    ),
                )
            }
        }
        return YouTubeSearchResult(
            videos = videos.distinctBy { it.videoId },
            channels = channels.distinctBy { it.channelId },
        )
    }

    /* ==================== Channel Feeds (Zero-Algorithm RSS) ==================== */

    suspend fun fetchChannelFeed(channelId: String): List<YouTubeVideo> {
        if (!channelId.startsWith("UC")) return emptyList()
        return http.cached("yt:rss:$channelId", 10 * 60_000L) {
            val xml = runCatching {
                http.getTextDirect(
                    "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId",
                    headers = mapOf("User-Agent" to KairoHttpClient.BROWSER_UA),
                    timeoutMs = 6_000L,
                )
            }.getOrNull() ?: return@cached emptyList()
            YouTubeParser.parseChannelAtomXml(xml, channelId).second
        } ?: emptyList()
    }

    suspend fun fetchChannelDetail(channel: FollowedChannel): YouTubeChannelDetail {
        val cid = channel.channelId.trim()
        if (!cid.startsWith("UC")) {
            return YouTubeChannelDetail(channel = channel)
        }
        return http.cached("yt:channel_detail_v1:$cid", 10 * 60_000L) {
            val visitor = getVisitorData()
            val body = buildJsonObject {
                put("context", innertubeWebContext(visitor))
                put("browseId", cid)
                put("params", "EgZ2aWRlb3PyBgQKAjoA") // Videos tab
            }.toString()
            val hdrs = LinkedHashMap<String, String>().apply {
                put("User-Agent", KairoHttpClient.BROWSER_UA)
                put("Origin", "https://www.youtube.com")
                put("Referer", "https://www.youtube.com/")
                put("X-YouTube-Client-Name", "1")
                put("X-YouTube-Client-Version", WEB_CLIENT_VERSION)
                if (!visitor.isNullOrBlank()) put("X-Goog-Visitor-Id", visitor)
            }
            val parsed = runCatching {
                val raw = http.postJsonDirect("$YT_WEB_API/browse?prettyPrint=false", body, headers = hdrs, timeoutMs = 8_000L)
                val root = KairoJson.parseToJsonElement(raw).jsonObject
                YouTubeParser.parseChannelBrowseJson(root, channel)
            }.getOrNull()

            if (parsed != null && parsed.videos.isNotEmpty()) {
                parsed
            } else {
                val rssVideos = fetchChannelFeed(cid)
                (parsed ?: YouTubeChannelDetail(channel = channel)).copy(
                    videos = rssVideos,
                )
            }
        } ?: YouTubeChannelDetail(channel = channel)
    }

    suspend fun resolveChannel(input: String, customEndpoint: String): FollowedChannel? {
        val directId = YouTubeParser.extractChannelId(input)
        if (directId != null) {
            val xml = runCatching {
                http.getTextDirect(
                    "https://www.youtube.com/feeds/videos.xml?channel_id=$directId",
                    headers = mapOf("User-Agent" to KairoHttpClient.BROWSER_UA),
                    timeoutMs = 5_500L,
                )
            }.getOrNull()
            val name = xml?.let { YouTubeParser.parseChannelAtomXml(it, directId).first } ?: directId
            return FollowedChannel(channelId = directId, name = name)
        }
        val res = search(input, customEndpoint)
        return res.channels.firstOrNull()
    }

    /* ==================== Conta Google (InnerTube /browse com SAPISIDHASH) ==================== */

    suspend fun fetchAccountSubscriptions(cookieHeader: String): List<YouTubeVideo> {
        return fetchAccountBrowseVideos("FEsubscriptions", cookieHeader)
    }

    suspend fun fetchAccountHistory(cookieHeader: String): List<YouTubeVideo> {
        return fetchAccountBrowseVideos("FEhistory", cookieHeader)
    }

    suspend fun fetchAccountWatchLater(cookieHeader: String): List<YouTubeVideo> {
        return fetchAccountBrowseVideos("VLWL", cookieHeader)
    }

    suspend fun fetchAccountLikedVideos(cookieHeader: String): List<YouTubeVideo> {
        return fetchAccountBrowseVideos("VLLL", cookieHeader)
    }

    suspend fun fetchAccountSubscribedChannels(cookieHeader: String): List<FollowedChannel> {
        val out = ArrayList<FollowedChannel>()
        postAuthedWebYouTube("browse", "FEchannels", cookieHeader)?.let { root ->
            collectSubscribedChannels(root, out)
        }
        if (out.isEmpty()) {
            postAuthedWebYouTube("guide", null, cookieHeader)?.let { root ->
                collectSubscribedChannels(root, out)
            }
        }
        return out.distinctBy { it.channelId }.take(120)
    }

    private suspend fun postAuthedWebYouTube(
        endpoint: String,
        browseId: String?,
        cookieHeader: String,
    ): JsonObject? {
        if (!SapisidAuth.hasValidGoogleSession(cookieHeader)) return null
        val origin = "https://www.youtube.com"
        val authHeaders = SapisidAuth.buildAuthHeaders(cookieHeader, origin)
        if (authHeaders.isEmpty()) return null

        val body = buildJsonObject {
            put("context", innertubeWebContext(getVisitorData()))
            if (!browseId.isNullOrBlank()) {
                put("browseId", browseId)
            }
        }.toString()

        val headers = LinkedHashMap<String, String>().apply {
            putAll(authHeaders)
            put("User-Agent", KairoHttpClient.BROWSER_UA)
            put("X-YouTube-Client-Name", "1")
            put("X-YouTube-Client-Version", WEB_CLIENT_VERSION)
        }

        val raw = runCatching {
            http.postJsonDirect("$YT_WEB_API/$endpoint?prettyPrint=false", body, headers = headers, timeoutMs = 8_000L)
        }.getOrNull() ?: return null

        return runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    private suspend fun fetchAccountBrowseVideos(browseId: String, cookieHeader: String): List<YouTubeVideo> {
        val root = postAuthedWebYouTube("browse", browseId, cookieHeader) ?: return emptyList()
        val out = ArrayList<YouTubeVideo>()
        collectBrowseVideos(root, out)
        return out.distinctBy { it.videoId }.take(40)
    }

    private fun collectSubscribedChannels(el: JsonElement, out: MutableList<FollowedChannel>) {
        when (el) {
            is JsonObject -> {
                val renderer = (el["channelRenderer"] as? JsonObject)
                    ?: (el["gridChannelRenderer"] as? JsonObject)
                    ?: (el["channelListItemRenderer"] as? JsonObject)
                    ?: (el["compactChannelRenderer"] as? JsonObject)
                if (renderer != null) {
                    val navBrowseId = ((renderer["navigationEndpoint"] as? JsonObject)
                        ?.get("browseEndpoint") as? JsonObject)
                        ?.get("browseId")?.jsonPrimitive?.contentOrNull
                    val cid = renderer["channelId"]?.jsonPrimitive?.contentOrNull
                        ?: navBrowseId?.takeIf { it.startsWith("UC") }
                    val name = readRunsText(renderer["title"] as? JsonObject)
                        ?: readRunsText(renderer["displayName"] as? JsonObject)
                    val avatar = ((renderer["thumbnail"] as? JsonObject)?.get("thumbnails") as? JsonArray)
                        ?.lastOrNull()
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                        ?.let { if (it.startsWith("//")) "https:$it" else it }
                    val handle = ((renderer["navigationEndpoint"] as? JsonObject)
                        ?.get("commandMetadata") as? JsonObject)
                        ?.get("webCommandMetadata")
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                        ?.trimStart('/')
                    if (!cid.isNullOrBlank() && cid.startsWith("UC") && !name.isNullOrBlank()) {
                        out.add(
                            FollowedChannel(
                                channelId = cid,
                                name = name,
                                handle = handle,
                                avatarUrl = avatar,
                            ),
                        )
                    }
                    return
                }

                (el["guideEntryRenderer"] as? JsonObject)?.let { ge ->
                    val cid = ((ge["navigationEndpoint"] as? JsonObject)
                        ?.get("browseEndpoint") as? JsonObject)
                        ?.get("browseId")?.jsonPrimitive?.contentOrNull
                    val name = readRunsText(ge["formattedTitle"] as? JsonObject)
                        ?: ge["accessibility"]?.let { acc ->
                            ((acc as? JsonObject)?.get("accessibilityData") as? JsonObject)
                                ?.get("label")?.jsonPrimitive?.contentOrNull
                        }
                    val avatar = ((ge["thumbnail"] as? JsonObject)?.get("thumbnails") as? JsonArray)
                        ?.lastOrNull()
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                        ?.let { if (it.startsWith("//")) "https:$it" else it }
                    if (!cid.isNullOrBlank() && cid.startsWith("UC") && !name.isNullOrBlank()) {
                        out.add(
                            FollowedChannel(
                                channelId = cid,
                                name = name,
                                avatarUrl = avatar,
                            ),
                        )
                    }
                    return
                }

                el.values.forEach { collectSubscribedChannels(it, out) }
            }
            is JsonArray -> el.forEach { collectSubscribedChannels(it, out) }
            else -> Unit
        }
    }

    private fun collectBrowseVideos(el: JsonElement, out: MutableList<YouTubeVideo>) {
        when (el) {
            is JsonObject -> {
                val renderer = (el["videoRenderer"] as? JsonObject)
                    ?: (el["gridVideoRenderer"] as? JsonObject)
                    ?: (el["playlistVideoRenderer"] as? JsonObject)
                if (renderer != null) {
                    val vid = renderer["videoId"]?.jsonPrimitive?.contentOrNull
                    val title = readRunsText(renderer["title"] as? JsonObject)
                    val channel = readRunsText(renderer["ownerText"] as? JsonObject)
                        ?: readRunsText(renderer["shortBylineText"] as? JsonObject)
                        ?: readRunsText(renderer["longBylineText"] as? JsonObject)
                        ?: "YouTube"
                    val durText = readRunsText(renderer["lengthText"] as? JsonObject).orEmpty()
                    val pubText = readRunsText(renderer["publishedTimeText"] as? JsonObject).orEmpty()
                    if (!vid.isNullOrBlank() && !title.isNullOrBlank()) {
                        out.add(
                            YouTubeVideo(
                                videoId = vid,
                                title = title,
                                channel = channel,
                                durationText = durText,
                                thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                                publishedText = pubText,
                            ),
                        )
                    }
                    return
                }
                el.values.forEach { collectBrowseVideos(it, out) }
            }
            is JsonArray -> el.forEach { collectBrowseVideos(it, out) }
            else -> Unit
        }
    }

    /* ==================== Stream Resolution (Direct InnerTube First) ==================== */

    /** Motivo que o YouTube deu para não entregar o vídeo (estreia futura, restrição de idade etc.). */
    private val unavailableReasons = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun unavailableReason(videoId: String): String? =
        YouTubeParser.extractVideoId(videoId)?.let { unavailableReasons[it] }

    private suspend fun requestPlayerJson(videoId: String, profile: InnerTubeProfile): JsonObject? {
        val isVisionOs = profile === visionOsProfile
        val visitor = getVisitorData(forVisionOs = isVisionOs)
        val body = buildJsonObject {
            put("context", profile.buildContext(visitor))
            put("videoId", videoId)
            if (profile.includeCpn) {
                put("cpn", randomToken(16))
            } else {
                put("playbackContext", buildJsonObject {
                    put("contentPlaybackContext", buildJsonObject {
                        put("html5Preference", "HTML5_PREF_WANTS")
                    })
                })
            }
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString()
        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", profile.userAgent)
            putAll(profile.extraHeaders)
            if (!isVisionOs) {
                put("X-YouTube-Client-Name", profile.clientNameHeader)
                put("X-YouTube-Client-Version", profile.clientVersion)
            }
            if (!visitor.isNullOrBlank()) put("X-Goog-Visitor-Id", visitor)
        }
        val raw = runCatching {
            http.postJsonDirect(profile.buildEndpoint(videoId), body, headers = headers, timeoutMs = 7_500L)
        }.getOrNull() ?: return null
        return runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    suspend fun resolveVideoStreams(
        videoId: String,
        customEndpoint: String,
        mode: YouTubeProviderMode = YouTubeProviderMode.AUTO,
    ): List<VideoStreamCandidate> {
        val cleanId = YouTubeParser.extractVideoId(videoId) ?: return emptyList()
        return http.cached("yt:streams_v3:$cleanId:${mode.name}", 20 * 60_000L) {
            val out = ArrayList<VideoStreamCandidate>()
            unavailableReasons.remove(cleanId)
            if (mode == YouTubeProviderMode.AUTO || mode == YouTubeProviderMode.INNERTUBE) {
                // VISIONOS 1.04 primary (verified unblocked HLS + H.264/OPUS/AAC),
                // ANDROID secondary (progressive MP4 fallback), then IOS / ANDROID_VR.
                for (profile in listOf(visionOsProfile, androidProfile, iosProfile, androidVrProfile)) {
                    val found = resolveViaInnerTube(cleanId, profile)
                    if (found.isNotEmpty()) {
                        out.addAll(found)
                        if (profile === visionOsProfile) break
                    }
                }
                if (out.isEmpty()) {
                    out.addAll(resolveVideoViaMwebEjs(cleanId))
                }
            }
            if ((out.isEmpty() && hasCustomEndpoint(customEndpoint)) || mode == YouTubeProviderMode.PIPED) {
                out.addAll(resolveViaPiped(cleanId, customEndpoint))
            }
            if ((out.isEmpty() && hasCustomEndpoint(customEndpoint)) || mode == YouTubeProviderMode.INVIDIOUS) {
                out.addAll(resolveViaInvidious(cleanId, customEndpoint))
            }
            // Lista vazia não vai para o cache: senão "tentar de novo" falharia por 20 minutos.
            out.distinctBy { "${it.url}|${it.audioUrl}" }.takeIf { it.isNotEmpty() }
        } ?: emptyList()
    }

    private suspend fun resolveViaInnerTube(
        videoId: String,
        profile: InnerTubeProfile,
    ): List<VideoStreamCandidate> {
        val root = requestPlayerJson(videoId, profile) ?: return emptyList()
        val playabilityStatus = (root["playabilityStatus"] as? JsonObject)
            ?.get("status")?.jsonPrimitive?.contentOrNull
        if (playabilityStatus != null && !playabilityStatus.equals("OK", ignoreCase = true)) {
            (root["playabilityStatus"] as? JsonObject)?.get("reason")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?.let { unavailableReasons[videoId] = it }
            return emptyList()
        }
        val streaming = root["streamingData"] as? JsonObject ?: return emptyList()
        val streamHeaders = mapOf("User-Agent" to profile.userAgent)
        val out = ArrayList<VideoStreamCandidate>()

        streaming["hlsManifestUrl"]?.jsonPrimitive?.contentOrNull?.let { hls ->
            out.add(VideoStreamCandidate("HLS Auto", profile.label, hls, headers = streamHeaders, isHls = true))
        }

        val adaptive = (streaming["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val bestAudio = adaptive
            .filter {
                val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                (mime.startsWith("audio/mp4") || mime.startsWith("audio/webm")) && it["url"] != null
            }
            .sortedByDescending {
                val isMp4 = it["mimeType"]?.jsonPrimitive?.contentOrNull?.startsWith("audio/mp4") == true
                (if (isMp4) 500_000L else 0L) + (it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L)
            }
            .firstOrNull()
            ?.get("url")?.jsonPrimitive?.contentOrNull

        if (bestAudio != null) {
            adaptive
                .filter {
                    val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    mime.startsWith("video/mp4") && it["url"] != null
                }
                .sortedWith(
                    compareByDescending<JsonObject> { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
                        .thenByDescending {
                            val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            when {
                                mime.contains("avc1", ignoreCase = true) -> 2
                                mime.contains("av01", ignoreCase = true) -> 0
                                else -> 1
                            }
                        },
                )
                .distinctBy { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
                // Prefer hardware-friendly <=1080p H.264 before 2160p AV1 so initial fallback never hits codec errors
                .sortedWith(
                    compareByDescending<JsonObject> {
                        val h = it["height"]?.jsonPrimitive?.intOrNull ?: 0
                        val isAv1 = it["mimeType"]?.jsonPrimitive?.contentOrNull?.contains("av01", true) == true
                        if (h <= 1080 && !isAv1) 1 else 0
                    }.thenByDescending { it["height"]?.jsonPrimitive?.intOrNull ?: 0 },
                )
                .take(4)
                .forEach { v ->
                    val h = v["height"]?.jsonPrimitive?.intOrNull ?: 720
                    val url = v["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    out.add(
                        VideoStreamCandidate(
                            label = "${h}p MP4",
                            provider = profile.label,
                            url = url,
                            audioUrl = bestAudio,
                            headers = streamHeaders,
                            isHls = false,
                        ),
                    )
                }
        }

        val progressive = (streaming["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        progressive
            .filter { it["url"] != null }
            .sortedByDescending { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
            .forEach { f ->
                val url = f["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val q = f["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "MP4"
                out.add(VideoStreamCandidate(q, profile.label, url, headers = streamHeaders, isHls = false))
            }

        return out
    }

    private suspend fun resolveViaPiped(videoId: String, customEndpoint: String): List<VideoStreamCandidate> {
        val base = customEndpoint.trim().trimEnd('/')
        if (!base.startsWith("http")) return emptyList()
        val raw = runCatching { http.getTextDirect("$base/streams/$videoId", timeoutMs = 4_500L) }.getOrNull()
            ?: return emptyList()
        val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val out = ArrayList<VideoStreamCandidate>()
        obj["hls"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { hls ->
            out.add(VideoStreamCandidate("HLS Auto", "Piped", hls, isHls = true))
        }
        val audioUrl = (obj["audioStreams"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.filter { it["url"] != null && (it["mimeType"]?.jsonPrimitive?.contentOrNull?.contains("mp4") == true) }
            ?.maxByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L }
            ?.get("url")?.jsonPrimitive?.contentOrNull

        (obj["videoStreams"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.forEach { v ->
            val url = v["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val videoOnly = v["videoOnly"]?.jsonPrimitive?.contentOrNull == "true"
            val q = v["quality"]?.jsonPrimitive?.contentOrNull ?: "Stream"
            if (!videoOnly) {
                out.add(VideoStreamCandidate(q, "Piped", url, isHls = false))
            } else if (audioUrl != null) {
                out.add(VideoStreamCandidate(q, "Piped", url, audioUrl = audioUrl, isHls = false))
            }
        }
        return out
    }

    private suspend fun resolveViaInvidious(videoId: String, customEndpoint: String): List<VideoStreamCandidate> {
        val base = customEndpoint.trim().trimEnd('/')
        if (!base.startsWith("http")) return emptyList()
        val raw = runCatching { http.getTextDirect("$base/api/v1/videos/$videoId", timeoutMs = 4_500L) }.getOrNull()
            ?: return emptyList()
        val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val out = ArrayList<VideoStreamCandidate>()
        obj["hlsUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { hls ->
            out.add(VideoStreamCandidate("HLS Auto", "Invidious", hls, isHls = true))
        }
        (obj["formatStreams"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.forEach { f ->
            val url = f["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val q = f["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "MP4"
            out.add(VideoStreamCandidate(q, "Invidious", url, isHls = false))
        }
        return out
    }

    /**
     * Resolve stream de áudio de alta qualidade (preferindo OPUS ~160kbps ou AAC ~128kbps)
     * retornando URL, codec real, bitrate e o User-Agent exato do cliente InnerTube.
     */
    /**
     * Diagnóstico: o cliente principal de áudio (VISIONOS) ainda entrega áudio direto?
     * Devolve (ok, detalhe). Quando o YouTube bloquear esse cliente, o status costuma virar LOGIN_REQUIRED.
     */
    suspend fun probePrimaryAudioClient(videoId: String = HEALTH_PROBE_VIDEO_ID): Pair<Boolean, String> {
        val root = requestPlayerJson(videoId, visionOsProfile) ?: return false to "VISIONOS sem resposta"
        val status = (root["playabilityStatus"] as? JsonObject)?.get("status")?.jsonPrimitive?.contentOrNull
        if (status != null && !status.equals("OK", ignoreCase = true)) return false to "VISIONOS bloqueado ($status)"
        val adaptive = ((root["streamingData"] as? JsonObject)?.get("adaptiveFormats") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }.orEmpty()
        val best = YouTubeQualityPolicy.selectAdaptiveAudio(adaptive, AudioQuality.HIGH)
        val url = best?.get("url")?.jsonPrimitive?.contentOrNull
        return if (url.isNullOrBlank()) false to "VISIONOS sem áudio direto" else true to "VISIONOS entregando áudio"
    }

    @Volatile
    private var lastPrimaryClientStatus: String? = null

    /** Registra no log local só quando o status do cliente principal muda (ex.: OK → LOGIN_REQUIRED). */
    private fun notePrimaryClientStatus(status: String) {
        if (lastPrimaryClientStatus == status) return
        lastPrimaryClientStatus = status
        if (!status.equals("OK", ignoreCase = true)) {
            KairoDiagnosticLog.record("MUSIC", "YouTube VISIONOS recusou áudio: $status (usando clientes reserva)")
        }
    }

    suspend fun resolveAudioStream(
        videoId: String,
        customEndpoint: String = "",
        quality: AudioQuality = AudioQuality.HIGH,
    ): ResolvedAudioStream? {
        val cleanId = YouTubeParser.extractVideoId(videoId) ?: return null
        return http.cached("yt:audio_v4:${quality.name}:$cleanId", 20 * 60_000L) {
            for (profile in listOf(visionOsProfile, androidProfile, iosProfile, androidVrProfile)) {
                val root = requestPlayerJson(cleanId, profile) ?: continue
                val playabilityStatus = (root["playabilityStatus"] as? JsonObject)
                    ?.get("status")?.jsonPrimitive?.contentOrNull
                if (profile === visionOsProfile) notePrimaryClientStatus(playabilityStatus ?: "OK")
                if (playabilityStatus != null && !playabilityStatus.equals("OK", ignoreCase = true)) {
                    continue
                }
                val streaming = root["streamingData"] as? JsonObject ?: continue
                val adaptive = (streaming["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

                // Prefer direct adaptive audio on VISIONOS (unthrottled + zero 403 via chunking),
                // while for ANDROID/IOS fallback also accept progressive itag=18 MP4 (zero 1MB cap).
                val bestAdaptive = if (profile === visionOsProfile) {
                    YouTubeQualityPolicy.selectAdaptiveAudio(adaptive, quality)
                } else {
                    null
                }

                val adaptiveUrl = bestAdaptive?.get("url")?.jsonPrimitive?.contentOrNull
                if (!adaptiveUrl.isNullOrBlank()) {
                    val mime = bestAdaptive["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val brKbps = ((bestAdaptive["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L) / 1000L).toInt()
                    val codec = when {
                        mime.contains("opus", ignoreCase = true) || mime.startsWith("audio/webm") -> "OPUS"
                        mime.startsWith("audio/mp4") -> "AAC"
                        else -> "AUDIO"
                    }
                    return@cached ResolvedAudioStream(
                        url = adaptiveUrl,
                        codec = codec,
                        bitrateKbps = brKbps,
                        mimeType = mime.substringBefore(";").ifBlank { "audio/webm" },
                        headers = mapOf("User-Agent" to profile.userAgent),
                        sourceLabel = "KAIRO AUDIO · DIRECT",
                    )
                }

                // Progressive fallback (e.g. ANDROID itag 18 MP4 — full length without PO token limit)
                val progressive = (streaming["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                val progBest = progressive
                    .filter { !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
                    .sortedBy { it["height"]?.jsonPrimitive?.intOrNull ?: 360 }
                    .firstOrNull()
                val progUrl = progBest?.get("url")?.jsonPrimitive?.contentOrNull
                if (!progUrl.isNullOrBlank()) {
                    return@cached ResolvedAudioStream(
                        url = progUrl,
                        codec = "AAC",
                        bitrateKbps = 128,
                        mimeType = "video/mp4",
                        headers = mapOf("User-Agent" to profile.userAgent),
                        sourceLabel = "KAIRO AUDIO · DIRECT",
                    )
                }
            }

            // Fallback: MWEB + PO Token + EJS (signatureCipher / n-param solver)
            resolveAudioViaMwebEjs(cleanId, quality)?.let { return@cached it }

            // Optional user-configured Piped endpoint fallback
            if (hasCustomEndpoint(customEndpoint)) {
                val base = customEndpoint.trim().trimEnd('/')
                val raw = runCatching { http.getTextDirect("$base/streams/$cleanId", timeoutMs = 4_500L) }.getOrNull()
                val obj = raw?.let { runCatching { KairoJson.parseToJsonElement(it).jsonObject }.getOrNull() }
                val pipedStreams = (obj?.get("audioStreams") as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.filter { !it["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() }
                    .orEmpty()
                val best = if (quality == AudioQuality.DATA_SAVER) {
                    pipedStreams.minByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE }
                } else {
                    val cap = quality.maxBitrateBps
                    if (cap != null) {
                        pipedStreams.filter { (it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L) in 1L..cap }
                            .maxByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L }
                            ?: pipedStreams.minByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE }
                    } else {
                        pipedStreams.maxByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L }
                    }
                }
                val url = best?.get("url")?.jsonPrimitive?.contentOrNull
                if (!url.isNullOrBlank()) {
                    val brKbps = ((best["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L) / 1000L).toInt()
                    val codec = best["codec"]?.jsonPrimitive?.contentOrNull?.uppercase()?.take(6) ?: "AUDIO"
                    return@cached ResolvedAudioStream(
                        url = url,
                        codec = codec,
                        bitrateKbps = brKbps,
                        sourceLabel = "KAIRO AUDIO · PIPED",
                    )
                }
            }
            null
        }
    }

    suspend fun resolveAudioOnlyUrl(videoId: String, customEndpoint: String = ""): String? {
        return resolveAudioStream(videoId, customEndpoint)?.url
    }

    private suspend fun requestMwebPlayerJson(
        videoId: String,
        visitorData: String?,
        poToken: String?,
        sts: Int?,
    ): JsonObject? {
        val body = buildJsonObject {
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "MWEB")
                    put("clientVersion", MWEB_CLIENT_VERSION)
                    put("platform", "MOBILE")
                    put("osName", "Android")
                    put("osVersion", "14")
                    put("hl", "pt")
                    put("gl", "BR")
                    if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                })
            })
            put("videoId", videoId)
            put("playbackContext", buildJsonObject {
                put("contentPlaybackContext", buildJsonObject {
                    put("html5Preference", "HTML5_PREF_WANTS")
                    if (sts != null) put("signatureTimestamp", sts)
                })
            })
            if (!poToken.isNullOrBlank()) {
                put("serviceIntegrityDimensions", buildJsonObject {
                    put("poToken", poToken)
                })
            }
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString()

        val headers = LinkedHashMap<String, String>().apply {
            put("User-Agent", MWEB_USER_AGENT)
            put("X-YouTube-Client-Name", "2")
            put("X-YouTube-Client-Version", MWEB_CLIENT_VERSION)
            put("Origin", "https://m.youtube.com")
            put("Referer", "https://m.youtube.com/watch?v=$videoId")
            if (!visitorData.isNullOrBlank()) put("X-Goog-Visitor-Id", visitorData)
        }
        val raw = runCatching {
            http.postJsonDirect("$YT_WEB_API/player?prettyPrint=false", body, headers = headers, timeoutMs = 8_000L)
        }.getOrNull() ?: return null
        return runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    private fun extractEjsInput(item: JsonObject): EjsInput {
        val rawUrl = item["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val cipher = item["signatureCipher"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: item["cipher"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        return EjsInput(rawUrl = rawUrl, signatureCipher = cipher)
    }

    private suspend fun resolveAudioViaMwebEjs(
        videoId: String,
        quality: AudioQuality,
    ): ResolvedAudioStream? {
        val solver = ejsSolver ?: return null
        val visitor = getVisitorData(forVisionOs = false)
        val bundle = solver.fetchPlayerBundle(videoId)
        val poToken = solver.obtainPoToken(visitor)
        val root = requestMwebPlayerJson(videoId, visitor, poToken, bundle?.sts) ?: return null
        val status = (root["playabilityStatus"] as? JsonObject)
            ?.get("status")?.jsonPrimitive?.contentOrNull
        if (status != null && !status.equals("OK", ignoreCase = true)) return null
        val streaming = root["streamingData"] as? JsonObject ?: return null

        val adaptive = (streaming["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val progressive = (streaming["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val audioCandidates = adaptive.filter {
            val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
            mime.startsWith("audio/webm") || mime.startsWith("audio/mp4")
        }
        val selectedAudio = YouTubeQualityPolicy.selectAdaptiveAudio(audioCandidates, quality)
            ?: progressive.sortedBy { it["height"]?.jsonPrimitive?.intOrNull ?: 360 }.firstOrNull()
            ?: return null

        val solvedUrl = solver.solveStreams(
            inputs = listOf(extractEjsInput(selectedAudio)),
            bundle = bundle,
            poToken = poToken,
        ).firstOrNull()?.takeIf { it.isNotBlank() } ?: return null

        val mime = selectedAudio["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val brKbps = ((selectedAudio["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L) / 1000L).toInt()
            .takeIf { it > 0 } ?: 128
        val codec = when {
            mime.contains("opus", ignoreCase = true) || mime.startsWith("audio/webm") -> "OPUS"
            mime.startsWith("audio/mp4") -> "AAC"
            else -> "AUDIO"
        }
        return ResolvedAudioStream(
            url = solvedUrl,
            codec = codec,
            bitrateKbps = brKbps,
            mimeType = mime.substringBefore(";").ifBlank { "audio/webm" },
            headers = mapOf("User-Agent" to MWEB_USER_AGENT),
            sourceLabel = "KAIRO AUDIO · MWEB+EJS",
        )
    }

    private suspend fun resolveVideoViaMwebEjs(videoId: String): List<VideoStreamCandidate> {
        val solver = ejsSolver ?: return emptyList()
        val visitor = getVisitorData(forVisionOs = false)
        val bundle = solver.fetchPlayerBundle(videoId)
        val poToken = solver.obtainPoToken(visitor)
        val root = requestMwebPlayerJson(videoId, visitor, poToken, bundle?.sts) ?: return emptyList()
        val status = (root["playabilityStatus"] as? JsonObject)
            ?.get("status")?.jsonPrimitive?.contentOrNull
        if (status != null && !status.equals("OK", ignoreCase = true)) return emptyList()
        val streaming = root["streamingData"] as? JsonObject ?: return emptyList()
        val streamHeaders = mapOf("User-Agent" to MWEB_USER_AGENT)
        val out = ArrayList<VideoStreamCandidate>()

        streaming["hlsManifestUrl"]?.jsonPrimitive?.contentOrNull?.let { hls ->
            out.add(VideoStreamCandidate("HLS Auto", "InnerTube MWEB+EJS", hls, headers = streamHeaders, isHls = true))
        }

        val adaptive = (streaming["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val progressive = (streaming["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

        val bestAudioObj = adaptive
            .filter {
                val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                mime.startsWith("audio/mp4") || mime.startsWith("audio/webm")
            }
            .maxByOrNull {
                val isMp4 = it["mimeType"]?.jsonPrimitive?.contentOrNull?.startsWith("audio/mp4") == true
                (if (isMp4) 500_000L else 0L) + (it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L)
            }

        val videoObjs = adaptive
            .filter { it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty().startsWith("video/mp4") }
            .sortedByDescending { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
            .distinctBy { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
            .take(3)

        val batchInputs = ArrayList<EjsInput>()
        if (bestAudioObj != null && videoObjs.isNotEmpty()) {
            batchInputs.add(extractEjsInput(bestAudioObj))
            videoObjs.forEach { batchInputs.add(extractEjsInput(it)) }
            val solved = solver.solveStreams(batchInputs, bundle, poToken)
            val audioUrl = solved.firstOrNull()
            if (!audioUrl.isNullOrBlank()) {
                videoObjs.forEachIndexed { idx, v ->
                    val vUrl = solved.getOrNull(idx + 1) ?: return@forEachIndexed
                    val h = v["height"]?.jsonPrimitive?.intOrNull ?: 720
                    out.add(
                        VideoStreamCandidate(
                            label = "${h}p MP4",
                            provider = "InnerTube MWEB+EJS",
                            url = vUrl,
                            audioUrl = audioUrl,
                            headers = streamHeaders,
                        ),
                    )
                }
            }
        }

        if (out.isEmpty() && progressive.isNotEmpty()) {
            val topProg = progressive.sortedByDescending { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }.take(2)
            val solved = solver.solveStreams(topProg.map(::extractEjsInput), bundle, poToken)
            topProg.forEachIndexed { idx, f ->
                val url = solved.getOrNull(idx) ?: return@forEachIndexed
                val h = f["height"]?.jsonPrimitive?.intOrNull ?: 360
                out.add(
                    VideoStreamCandidate(
                        label = "${h}p MP4",
                        provider = "InnerTube MWEB+EJS",
                        url = url,
                        headers = streamHeaders,
                    ),
                )
            }
        }
        return out
    }
}
