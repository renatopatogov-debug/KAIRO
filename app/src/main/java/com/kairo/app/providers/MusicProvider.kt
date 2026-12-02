package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.model.MusicTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder

class MusicProvider(
    private val http: KairoHttpClient,
    private val youtube: YouTubeProvider,
) {
    companion object {
        private const val YTM_API = "https://music.youtube.com/youtubei/v1"
        private const val YTM_SONGS_PARAMS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
    }

    private fun webRemixContext(): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB_REMIX")
            put("clientVersion", "1.20241118.01.00")
            put("hl", "pt")
            put("gl", "BR")
        })
    }

    suspend fun searchMusic(
        query: String,
        customMusicEndpoint: String,
        customYtEndpoint: String,
    ): List<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()

        // 1. Optional Custom Backend (Metrolist / Vivi / FastAPI self-hosted)
        val base = customMusicEndpoint.trim().trimEnd('/')
        if (base.startsWith("http")) {
            val custom = runCatching { searchCustomBackend(q, base) }.getOrDefault(emptyList())
            if (custom.isNotEmpty()) return custom
        }

        // 2. Built-in YT Music InnerTube WEB_REMIX
        val ytm = runCatching { searchYtMusicInnerTube(q) }.getOrDefault(emptyList())
        if (ytm.isNotEmpty()) return ytm

        // 3. Fallback via YouTube Search mapped to MusicTrack
        return youtube.search("$q audio", customYtEndpoint).videos.map { v ->
            MusicTrack(
                id = v.videoId,
                title = v.title,
                artist = v.channel,
                durationText = v.durationText.ifBlank { "00:00" },
                durationSec = v.durationSec,
                artworkUrl = v.thumbnailUrl,
                source = "youtube",
            )
        }
    }

    private suspend fun searchCustomBackend(query: String, baseUrl: String): List<MusicTrack> {
        val enc = URLEncoder.encode(query, "UTF-8")
        // Fast timeout (2.0s) so offline/missing localhost never stalls UI
        val raw = http.getText("$baseUrl/search?q=$enc", timeoutMs = 2_000L)
        val root = KairoJson.parseToJsonElement(raw)
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["tracks"] as? JsonArray)
                ?: (root["items"] as? JsonArray)
                ?: (root["results"] as? JsonArray)
                ?: (root["data"] as? JsonArray)
                ?: return emptyList()
            else -> return emptyList()
        }
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull
                ?: o["videoId"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val artist = o["artist"]?.jsonPrimitive?.contentOrNull
                ?: o["artists"]?.jsonPrimitive?.contentOrNull
                ?: "Artista"
            MusicTrack(
                id = id,
                title = title,
                artist = artist,
                album = o["album"]?.jsonPrimitive?.contentOrNull,
                durationText = o["duration"]?.jsonPrimitive?.contentOrNull ?: "03:00",
                artworkUrl = o["artworkUrl"]?.jsonPrimitive?.contentOrNull
                    ?: o["thumbnail"]?.jsonPrimitive?.contentOrNull,
                streamUrl = o["streamUrl"]?.jsonPrimitive?.contentOrNull
                    ?: o["url"]?.jsonPrimitive?.contentOrNull,
                source = "custom",
            )
        }
    }

    private suspend fun searchYtMusicInnerTube(query: String): List<MusicTrack> {
        val body = buildJsonObject {
            put("context", webRemixContext())
            put("query", query)
            put("params", YTM_SONGS_PARAMS)
        }.toString()

        val raw = http.postJson(
            "$YTM_API/search?prettyPrint=false",
            body,
            headers = mapOf(
                "Origin" to "https://music.youtube.com",
                "Referer" to "https://music.youtube.com/",
            ),
            timeoutMs = 7_500L,
        )
        val root = KairoJson.parseToJsonElement(raw).jsonObject
        val out = ArrayList<MusicTrack>()
        collectMusicItems(root, out)
        return out.distinctBy { it.id }.take(25)
    }

    private fun readFlexText(col: JsonObject?): String? {
        val runs = ((col?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)
            ?.get("text") as? JsonObject)
            ?.get("runs") as? JsonArray ?: return null
        return runs.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .takeIf { it.isNotBlank() }
    }

    private fun collectMusicItems(el: JsonElement, out: MutableList<MusicTrack>) {
        when (el) {
            is JsonObject -> {
                (el["musicResponsiveListItemRenderer"] as? JsonObject)?.let { item ->
                    val videoId = ((item["playlistItemData"] as? JsonObject)
                        ?.get("videoId")?.jsonPrimitive?.contentOrNull)
                        ?: ((item["overlay"] as? JsonObject)
                            ?.get("musicItemThumbnailOverlayRenderer") as? JsonObject)
                            ?.let { ov ->
                                ((ov["content"] as? JsonObject)
                                    ?.get("musicPlayButtonRenderer") as? JsonObject)
                                    ?.get("playNavigationEndpoint")?.let { p ->
                                        ((p as? JsonObject)?.get("watchEndpoint") as? JsonObject)
                                            ?.get("videoId")?.jsonPrimitive?.contentOrNull
                                    }
                            }
                    val cols = (item["flexColumns"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                    val title = readFlexText(cols.getOrNull(0))
                    val meta = readFlexText(cols.getOrNull(1)).orEmpty()
                    val parts = meta.split("•").map { it.trim() }.filter { it.isNotEmpty() }
                    val artist = parts.firstOrNull() ?: "YT Music"
                    val duration = parts.lastOrNull()?.takeIf { it.contains(":") } ?: "03:30"
                    val thumb = (((item["thumbnail"] as? JsonObject)
                        ?.get("musicThumbnailRenderer") as? JsonObject)
                        ?.get("thumbnail") as? JsonObject)
                        ?.get("thumbnails")?.let { (it as? JsonArray)?.lastOrNull() }
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                        ?: videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

                    if (!videoId.isNullOrBlank() && !title.isNullOrBlank()) {
                        out.add(
                            MusicTrack(
                                id = videoId,
                                title = title,
                                artist = artist,
                                durationText = duration,
                                artworkUrl = thumb,
                                source = "ytmusic",
                            ),
                        )
                    }
                    return
                }
                el.values.forEach { collectMusicItems(it, out) }
            }
            is JsonArray -> el.forEach { collectMusicItems(it, out) }
            else -> Unit
        }
    }

    suspend fun resolveAudioStreamUrl(
        trackId: String,
        customMusicEndpoint: String,
        customYtEndpoint: String = "https://pipedapi.kavin.rocks",
    ): String? {
        val base = customMusicEndpoint.trim().trimEnd('/')
        if (base.startsWith("http")) {
            val customUrl = runCatching {
                val raw = http.getText("$base/stream/$trackId", timeoutMs = 2_000L)
                val obj = KairoJson.parseToJsonElement(raw).jsonObject
                obj["streamUrl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["audioUrl"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (!customUrl.isNullOrBlank()) return customUrl
        }
        return youtube.resolveAudioOnlyUrl(trackId, customYtEndpoint)
    }
}
