package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.VideoStreamCandidate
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

data class YouTubeSearchResult(
    val videos: List<YouTubeVideo>,
    val channels: List<FollowedChannel>,
)

object YouTubeParser {
    private val VIDEO_ID_REGEX = Regex(
        "(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{11})",
    )
    private val RAW_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val CHANNEL_ID_REGEX = Regex("channel/(UC[A-Za-z0-9_-]{22})")
    private val RAW_CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")
    private val HANDLE_REGEX = Regex("(?:youtube\\.com/|@)([A-Za-z0-9_.-]{3,})")
    private val ATOM_ENTRY_REGEX = Regex("<entry>([\\s\\S]*?)</entry>")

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
}

class YouTubeProvider(private val http: KairoHttpClient) {

    companion object {
        private const val YT_API = "https://www.youtube.com/youtubei/v1"
        private val FALLBACK_PIPED = listOf(
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
        )
        private val FALLBACK_INVIDIOUS = listOf(
            "https://invidious.nerdvpn.de",
            "https://inv.nadeko.net",
        )
    }

    private fun innertubeWebContext(): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB")
            put("clientVersion", "2.20241120.01.00")
            put("hl", "pt")
            put("gl", "BR")
        })
    }

    private fun innertubeAndroidVrContext(): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "ANDROID_VR")
            put("clientVersion", "1.60.19")
            put("deviceMake", "Oculus")
            put("deviceModel", "Quest 3")
            put("osName", "Android")
            put("osVersion", "12L")
            put("androidSdkVersion", 32)
            put("hl", "pt")
            put("gl", "BR")
        })
    }

    private fun innertubeIosContext(): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "IOS")
            put("clientVersion", "19.45.4")
            put("deviceMake", "Apple")
            put("deviceModel", "iPhone16,2")
            put("osName", "iPhone")
            put("osVersion", "18.1.0.22B83")
            put("hl", "pt")
            put("gl", "BR")
        })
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
                val piped = runCatching { searchPiped(q, customEndpoint) }.getOrNull()
                if (piped != null && (piped.videos.isNotEmpty() || piped.channels.isNotEmpty())) {
                    return piped
                }
                searchInvidious(q, customEndpoint)
            }
        }
    }

    private suspend fun searchInnerTube(query: String): YouTubeSearchResult {
        val body = buildJsonObject {
            put("context", innertubeWebContext())
            put("query", query)
        }.toString()
        val raw = http.postJson(
            "$YT_API/search?prettyPrint=false",
            body,
            headers = mapOf("Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/"),
            timeoutMs = 7_500L,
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
        val bases = (listOf(customEndpoint.trimEnd('/')) + FALLBACK_PIPED)
            .filter { it.startsWith("http") }
            .distinct()
        val enc = URLEncoder.encode(query, "UTF-8")
        for (base in bases) {
            val raw = runCatching { http.getText("$base/search?q=$enc&filter=all", timeoutMs = 6_000L) }.getOrNull()
                ?: continue
            val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
            val items = obj["items"] as? JsonArray ?: continue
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
            if (videos.isNotEmpty() || channels.isNotEmpty()) {
                return YouTubeSearchResult(videos, channels)
            }
        }
        return YouTubeSearchResult(emptyList(), emptyList())
    }

    private suspend fun searchInvidious(query: String, customEndpoint: String): YouTubeSearchResult {
        val bases = (listOf(customEndpoint.trimEnd('/')) + FALLBACK_INVIDIOUS)
            .filter { it.startsWith("http") }
            .distinct()
        val enc = URLEncoder.encode(query, "UTF-8")
        for (base in bases) {
            val raw = runCatching { http.getText("$base/api/v1/search?q=$enc", timeoutMs = 6_000L) }.getOrNull()
                ?: continue
            val arr = runCatching { KairoJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: continue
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
            if (videos.isNotEmpty() || channels.isNotEmpty()) {
                return YouTubeSearchResult(videos, channels)
            }
        }
        return YouTubeSearchResult(emptyList(), emptyList())
    }

    /* ==================== Channel Feeds (Zero-Algorithm RSS) ==================== */

    suspend fun fetchChannelFeed(channelId: String): List<YouTubeVideo> {
        if (!channelId.startsWith("UC")) return emptyList()
        return http.cached("yt:rss:$channelId", 10 * 60_000L) {
            val xml = runCatching {
                http.getText("https://www.youtube.com/feeds/videos.xml?channel_id=$channelId", timeoutMs = 6_500L)
            }.getOrNull() ?: return@cached emptyList()
            YouTubeParser.parseChannelAtomXml(xml, channelId).second
        } ?: emptyList()
    }

    suspend fun resolveChannel(input: String, customEndpoint: String): FollowedChannel? {
        val directId = YouTubeParser.extractChannelId(input)
        if (directId != null) {
            val xml = runCatching {
                http.getText("https://www.youtube.com/feeds/videos.xml?channel_id=$directId", timeoutMs = 6_000L)
            }.getOrNull()
            val name = xml?.let { YouTubeParser.parseChannelAtomXml(it, directId).first } ?: directId
            return FollowedChannel(channelId = directId, name = name)
        }
        val res = search(input, customEndpoint)
        return res.channels.firstOrNull()
    }

    /* ==================== Stream Resolution ==================== */

    suspend fun resolveVideoStreams(
        videoId: String,
        customEndpoint: String,
        mode: YouTubeProviderMode = YouTubeProviderMode.AUTO,
    ): List<VideoStreamCandidate> {
        val cleanId = YouTubeParser.extractVideoId(videoId) ?: return emptyList()
        return http.cached("yt:streams:$cleanId:${mode.name}", 20 * 60_000L) {
            val out = ArrayList<VideoStreamCandidate>()
            if (mode == YouTubeProviderMode.AUTO || mode == YouTubeProviderMode.INNERTUBE) {
                out.addAll(resolveViaInnerTube(cleanId, innertubeAndroidVrContext(), "InnerTube VR"))
                if (out.isEmpty()) {
                    out.addAll(resolveViaInnerTube(cleanId, innertubeIosContext(), "InnerTube iOS"))
                }
            }
            if (out.isEmpty() || mode == YouTubeProviderMode.PIPED) {
                out.addAll(resolveViaPiped(cleanId, customEndpoint))
            }
            if (out.isEmpty() || mode == YouTubeProviderMode.INVIDIOUS) {
                out.addAll(resolveViaInvidious(cleanId, customEndpoint))
            }
            out.distinctBy { "${it.url}|${it.audioUrl}" }
        } ?: emptyList()
    }

    private suspend fun resolveViaInnerTube(
        videoId: String,
        contextObj: JsonObject,
        providerLabel: String,
    ): List<VideoStreamCandidate> {
        val body = buildJsonObject {
            put("context", contextObj)
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString()
        val raw = runCatching {
            http.postJson(
                "$YT_API/player?prettyPrint=false",
                body,
                headers = mapOf("Origin" to "https://www.youtube.com"),
                timeoutMs = 7_500L,
            )
        }.getOrNull() ?: return emptyList()

        val root = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val streaming = root["streamingData"] as? JsonObject ?: return emptyList()
        val out = ArrayList<VideoStreamCandidate>()

        streaming["hlsManifestUrl"]?.jsonPrimitive?.contentOrNull?.let { hls ->
            out.add(VideoStreamCandidate("HLS Auto", providerLabel, hls, isHls = true))
        }

        val adaptive = (streaming["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val bestAudio = adaptive
            .filter {
                val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                mime.startsWith("audio/mp4") && it["url"] != null
            }
            .maxByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L }
            ?.get("url")?.jsonPrimitive?.contentOrNull

        if (bestAudio != null) {
            adaptive
                .filter {
                    val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    mime.startsWith("video/mp4") && it["url"] != null
                }
                .sortedByDescending { it["height"]?.jsonPrimitive?.intOrNull ?: 0 }
                .take(3)
                .forEach { v ->
                    val h = v["height"]?.jsonPrimitive?.intOrNull ?: 720
                    val url = v["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    out.add(
                        VideoStreamCandidate(
                            label = "${h}p MP4",
                            provider = providerLabel,
                            url = url,
                            audioUrl = bestAudio,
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
                out.add(VideoStreamCandidate(q, providerLabel, url, isHls = false))
            }

        return out
    }

    private suspend fun resolveViaPiped(videoId: String, customEndpoint: String): List<VideoStreamCandidate> {
        val bases = (listOf(customEndpoint.trimEnd('/')) + FALLBACK_PIPED)
            .filter { it.startsWith("http") }
            .distinct()
        for (base in bases) {
            val raw = runCatching { http.getText("$base/streams/$videoId", timeoutMs = 6_500L) }.getOrNull()
                ?: continue
            val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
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
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    private suspend fun resolveViaInvidious(videoId: String, customEndpoint: String): List<VideoStreamCandidate> {
        val bases = (listOf(customEndpoint.trimEnd('/')) + FALLBACK_INVIDIOUS)
            .filter { it.startsWith("http") }
            .distinct()
        for (base in bases) {
            val raw = runCatching { http.getText("$base/api/v1/videos/$videoId", timeoutMs = 6_500L) }.getOrNull()
                ?: continue
            val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
            val out = ArrayList<VideoStreamCandidate>()
            obj["hlsUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { hls ->
                out.add(VideoStreamCandidate("HLS Auto", "Invidious", hls, isHls = true))
            }
            (obj["formatStreams"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.forEach { f ->
                val url = f["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val q = f["qualityLabel"]?.jsonPrimitive?.contentOrNull ?: "MP4"
                out.add(VideoStreamCandidate(q, "Invidious", url, isHls = false))
            }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    suspend fun resolveAudioOnlyUrl(videoId: String, customEndpoint: String): String? {
        val cleanId = YouTubeParser.extractVideoId(videoId) ?: return null
        return http.cached("yt:audio:$cleanId", 20 * 60_000L) {
            for (ctx in listOf(innertubeAndroidVrContext(), innertubeIosContext())) {
                val body = buildJsonObject {
                    put("context", ctx)
                    put("videoId", cleanId)
                    put("contentCheckOk", true)
                }.toString()
                val raw = runCatching { http.postJson("$YT_API/player?prettyPrint=false", body, timeoutMs = 7_000L) }.getOrNull()
                    ?: continue
                val streaming = runCatching {
                    KairoJson.parseToJsonElement(raw).jsonObject["streamingData"] as? JsonObject
                }.getOrNull() ?: continue
                val adaptive = (streaming["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                val bestAudio = adaptive
                    .filter {
                        val mime = it["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        mime.startsWith("audio/") && it["url"] != null
                    }
                    .sortedByDescending {
                        val isMp4 = it["mimeType"]?.jsonPrimitive?.contentOrNull?.contains("mp4") == true
                        (if (isMp4) 1_000_000L else 0L) + (it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L)
                    }
                    .firstOrNull()?.get("url")?.jsonPrimitive?.contentOrNull
                if (!bestAudio.isNullOrBlank()) return@cached bestAudio
            }

            // Fallback Piped audioStreams
            val bases = (listOf(customEndpoint.trimEnd('/')) + FALLBACK_PIPED).filter { it.startsWith("http") }.distinct()
            for (base in bases) {
                val raw = runCatching { http.getText("$base/streams/$cleanId", timeoutMs = 6_000L) }.getOrNull() ?: continue
                val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                val best = (obj["audioStreams"] as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.filter { it["url"] != null }
                    ?.maxByOrNull { it["bitrate"]?.jsonPrimitive?.longOrNull ?: 0L }
                    ?.get("url")?.jsonPrimitive?.contentOrNull
                if (!best.isNullOrBlank()) return@cached best
            }
            null
        }
    }
}
