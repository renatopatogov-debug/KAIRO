package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.SapisidAuth
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.PodcastEpisode
import com.kairo.app.model.PodcastShow
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder

data class LyricLine(
    val timeMs: Long,
    val text: String,
)

data class CloudMusicPlaylist(
    val id: String,
    val browseId: String,
    val title: String,
    val subtitle: String = "YT MUSIC",
    val artworkUrl: String? = null,
    val isAccountPlaylist: Boolean = true,
)

object MusicPlaylistParser {
    private val LIST_PARAM_REGEX = Regex("[?&]list=([A-Za-z0-9_-]+)")
    private val RAW_LIST_ID_REGEX = Regex(
        "^(?:VL)?(?:(?:LM|LL|WL|SE)|(?:PL|OLAK|RDCLAK|RDAMPL|FL|UU)[A-Za-z0-9_-]+)$",
    )

    fun extractPlaylistBrowseId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val fromUrl = LIST_PARAM_REGEX.find(trimmed)?.groupValues?.get(1)
        val rawId = fromUrl ?: trimmed.takeIf { RAW_LIST_ID_REGEX.matches(it) } ?: return null
        return if (rawId.startsWith("VL")) rawId else "VL$rawId"
    }
}

object LrcParser {
    private val LINE_REGEX = Regex("^\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]\\s*(.*)$")

    fun parseSyncedLrc(raw: String?): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<LyricLine>()
        for (line in raw.lineSequence()) {
            val m = LINE_REGEX.matchEntire(line.trim()) ?: continue
            val min = m.groupValues[1].toLongOrNull() ?: continue
            val sec = m.groupValues[2].toLongOrNull() ?: continue
            val fracStr = m.groupValues[3]
            val ms = when (fracStr.length) {
                0 -> 0L
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                else -> (fracStr.take(3).toLongOrNull() ?: 0L)
            }
            val text = m.groupValues[4].trim()
            if (text.isNotEmpty()) {
                out.add(LyricLine(timeMs = min * 60_000L + sec * 1000L + ms, text = text))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    fun parsePlainLyrics(raw: String?): List<LyricLine> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { LyricLine(timeMs = -1L, text = it) }
            .toList()
    }

    fun activeLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty() || lines.first().timeMs < 0L) return -1
        var active = 0
        for (i in lines.indices) {
            if (positionMs >= lines[i].timeMs) {
                active = i
            } else {
                break
            }
        }
        return active
    }
}

class MusicProvider(
    private val http: KairoHttpClient,
    private val youtube: YouTubeProvider,
) {
    companion object {
        private const val YTM_API = "https://music.youtube.com/youtubei/v1"
        private const val YTM_CLIENT_VERSION = "1.20250310.01.00"
        private const val YTM_SONGS_PARAMS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
        const val YTM_PODCAST_SHOWS_PARAMS = "EgWKAQJQAWoKEAkQChAFEAMQBA=="
        const val YTM_PODCAST_EPISODES_PARAMS = "EgWKAQJIAWoKEAkQChAFEAMQBA=="
        private const val LRCLIB_API = "https://lrclib.net/api"
    }

    private fun webRemixContext(visitorData: String?): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB_REMIX")
            put("clientVersion", YTM_CLIENT_VERSION)
            put("hl", "pt")
            put("gl", "BR")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
        })
    }

    private fun isUsableCustomEndpoint(endpoint: String): Boolean {
        val base = endpoint.trim().trimEnd('/')
        if (!base.startsWith("http")) return false
        // Skip dead legacy placeholder if user hasn't configured a real server
        if (base == "http://localhost:8000/api/music") return false
        return true
    }

    suspend fun searchMusic(
        query: String,
        customMusicEndpoint: String,
        customYtEndpoint: String,
    ): List<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()

        // 1. Optional Custom Backend (Metrolist / Vivi / FastAPI self-hosted)
        if (isUsableCustomEndpoint(customMusicEndpoint)) {
            val base = customMusicEndpoint.trim().trimEnd('/')
            val custom = runCatching { searchCustomBackend(q, base) }.getOrDefault(emptyList())
            if (custom.isNotEmpty()) return custom
        }

        // 2. Built-in YT Music InnerTube WEB_REMIX (Direct, zero DoH/proxy)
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
        val raw = http.getTextDirect("$baseUrl/search?q=$enc", timeoutMs = 1_800L)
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
        val visitor = youtube.getVisitorData()
        val body = buildJsonObject {
            put("context", webRemixContext(visitor))
            put("query", query)
            put("params", YTM_SONGS_PARAMS)
        }.toString()

        val hdrs = LinkedHashMap<String, String>().apply {
            put("User-Agent", KairoHttpClient.BROWSER_UA)
            put("Origin", "https://music.youtube.com")
            put("Referer", "https://music.youtube.com/")
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
            if (!visitor.isNullOrBlank()) put("X-Goog-Visitor-Id", visitor)
        }

        val raw = http.postJsonDirect(
            "$YTM_API/search?prettyPrint=false",
            body,
            headers = hdrs,
            timeoutMs = 7_000L,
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

    private fun upgradeThumbResolution(url: String?): String? {
        if (url.isNullOrBlank()) return url
        // Upgrade googleusercontent thumbnails from tiny 60x60/120x120 to crisp 544x544 square album art
        return url.replace(Regex("=w\\d+-h\\d+[^&]*"), "=w544-h544-l90-rj")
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
                    val album = if (parts.size >= 3) parts[1] else null
                    val duration = parts.lastOrNull()?.takeIf { it.contains(":") } ?: "03:30"
                    val rawThumb = (((item["thumbnail"] as? JsonObject)
                        ?.get("musicThumbnailRenderer") as? JsonObject)
                        ?.get("thumbnail") as? JsonObject)
                        ?.get("thumbnails")?.let { (it as? JsonArray)?.lastOrNull() }
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                    val thumb = upgradeThumbResolution(rawThumb)
                        ?: videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

                    if (!videoId.isNullOrBlank() && !title.isNullOrBlank()) {
                        out.add(
                            MusicTrack(
                                id = videoId,
                                title = title,
                                artist = artist,
                                album = album,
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

    suspend fun resolveAudioStream(
        trackId: String,
        customMusicEndpoint: String,
        customYtEndpoint: String = "",
        quality: AudioQuality = AudioQuality.HIGH,
    ): ResolvedAudioStream? {
        if (isUsableCustomEndpoint(customMusicEndpoint)) {
            val base = customMusicEndpoint.trim().trimEnd('/')
            val customUrl = runCatching {
                val raw = http.getTextDirect("$base/stream/$trackId", timeoutMs = 1_800L)
                val obj = KairoJson.parseToJsonElement(raw).jsonObject
                obj["streamUrl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["audioUrl"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (!customUrl.isNullOrBlank()) {
                return ResolvedAudioStream(
                    url = customUrl,
                    codec = "CUSTOM",
                    bitrateKbps = 0,
                    sourceLabel = "KAIRO AUDIO · SERVER",
                )
            }
        }
        return youtube.resolveAudioStream(trackId, customYtEndpoint, quality)
    }

    suspend fun resolveAudioStreamUrl(
        trackId: String,
        customMusicEndpoint: String,
        customYtEndpoint: String = "",
        quality: AudioQuality = AudioQuality.HIGH,
    ): String? {
        return resolveAudioStream(trackId, customMusicEndpoint, customYtEndpoint, quality)?.url
    }

    fun invalidateAudioCache(trackId: String) {
        youtube.invalidateAudioCache(trackId)
    }

    /* ==================== Conta Google & Importação de Playlists (YT Music WEB_REMIX) ==================== */

    private suspend fun ytmBrowse(browseId: String, cookieHeader: String? = null): JsonObject? {
        val visitor = youtube.getVisitorData()
        val body = buildJsonObject {
            put("context", webRemixContext(visitor))
            put("browseId", browseId)
        }.toString()

        val hdrs = LinkedHashMap<String, String>().apply {
            if (!cookieHeader.isNullOrBlank() && SapisidAuth.hasValidGoogleSession(cookieHeader)) {
                putAll(SapisidAuth.buildAuthHeaders(cookieHeader, "https://music.youtube.com"))
            } else {
                put("Origin", "https://music.youtube.com")
                put("Referer", "https://music.youtube.com/")
            }
            put("User-Agent", KairoHttpClient.BROWSER_UA)
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
            if (!visitor.isNullOrBlank()) put("X-Goog-Visitor-Id", visitor)
        }

        val raw = runCatching {
            http.postJsonDirect(
                "$YTM_API/browse?prettyPrint=false",
                body,
                headers = hdrs,
                timeoutMs = 8_000L,
            )
        }.getOrNull() ?: return null
        return runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    suspend fun fetchAccountPlaylists(cookieHeader: String): List<CloudMusicPlaylist> {
        if (!SapisidAuth.hasValidGoogleSession(cookieHeader)) return emptyList()
        val root = ytmBrowse("FEmusic_liked_playlists", cookieHeader) ?: return emptyList()
        val out = ArrayList<CloudMusicPlaylist>()
        collectCloudPlaylists(root, out)
        return out.distinctBy { it.browseId }.take(30)
    }

    suspend fun fetchAccountLikedSongs(cookieHeader: String): List<MusicTrack> {
        if (!SapisidAuth.hasValidGoogleSession(cookieHeader)) return emptyList()
        return fetchPlaylistTracks("VLLM", cookieHeader).second
    }

    /**
     * Busca título + faixas de qualquer playlist do YT Music / YouTube (por URL ou browseId).
     * Funciona autenticado (playlists privadas/curtidas) e também sem login para playlists públicas!
     */
    suspend fun fetchPlaylistTracks(
        browseIdOrUrl: String,
        cookieHeader: String? = null,
    ): Pair<String?, List<MusicTrack>> {
        val browseId = MusicPlaylistParser.extractPlaylistBrowseId(browseIdOrUrl)
            ?: browseIdOrUrl.trim().takeIf { it.startsWith("VL") || it.startsWith("FE") }
            ?: return null to emptyList()

        val root = ytmBrowse(browseId, cookieHeader) ?: return null to emptyList()
        val title = extractHeaderTitle(root)
        val out = ArrayList<MusicTrack>()
        collectMusicItems(root, out)
        return title to out.distinctBy { it.id }.take(120)
    }

    private fun extractHeaderTitle(el: JsonElement): String? {
        return when (el) {
            is JsonObject -> {
                val hdr = (el["musicDetailHeaderRenderer"] as? JsonObject)
                    ?: (el["musicResponsiveHeaderRenderer"] as? JsonObject)
                    ?: (el["musicEditablePlaylistDetailHeaderRenderer"] as? JsonObject)
                        ?.get("header")?.let { (it as? JsonObject)?.get("musicResponsiveHeaderRenderer") as? JsonObject }
                if (hdr != null) {
                    val runs = (hdr["title"] as? JsonObject)?.get("runs") as? JsonArray
                    val t = runs?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                        ?.joinToString("")?.trim()
                    if (!t.isNullOrBlank()) return t
                }
                for (v in el.values) {
                    extractHeaderTitle(v)?.let { return it }
                }
                null
            }
            is JsonArray -> {
                for (v in el) {
                    extractHeaderTitle(v)?.let { return it }
                }
                null
            }
            else -> null
        }
    }

    private fun collectCloudPlaylists(el: JsonElement, out: MutableList<CloudMusicPlaylist>) {
        when (el) {
            is JsonObject -> {
                (el["musicTwoRowItemRenderer"] as? JsonObject)?.let { item ->
                    val browseId = ((item["navigationEndpoint"] as? JsonObject)
                        ?.get("browseEndpoint") as? JsonObject)
                        ?.get("browseId")?.jsonPrimitive?.contentOrNull
                    val titleRuns = (item["title"] as? JsonObject)?.get("runs") as? JsonArray
                    val title = titleRuns?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                        ?.joinToString("")?.trim()
                    val subRuns = (item["subtitle"] as? JsonObject)?.get("runs") as? JsonArray
                    val sub = subRuns?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                        ?.joinToString("")?.trim().orEmpty()
                    val rawThumb = (((item["thumbnailRenderer"] as? JsonObject)
                        ?.get("musicThumbnailRenderer") as? JsonObject)
                        ?.get("thumbnail") as? JsonObject)
                        ?.get("thumbnails")?.let { (it as? JsonArray)?.lastOrNull() }
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                    val thumb = upgradeThumbResolution(rawThumb)

                    if (!browseId.isNullOrBlank() &&
                        !title.isNullOrBlank() &&
                        (browseId.startsWith("VL") || browseId == "FEmusic_liked_videos") &&
                        browseId != "VLSE"
                    ) {
                        out.add(
                            CloudMusicPlaylist(
                                id = "ytm_$browseId",
                                browseId = browseId,
                                title = title,
                                subtitle = sub.ifBlank { "YT MUSIC" },
                                artworkUrl = thumb,
                                isAccountPlaylist = true,
                            ),
                        )
                    }
                    return
                }
                el.values.forEach { collectCloudPlaylists(it, out) }
            }
            is JsonArray -> el.forEach { collectCloudPlaylists(it, out) }
            else -> Unit
        }
    }

    /**
     * Busca letras sincronizadas (formato LRC) via LRCLIB (aberto, ~360ms, sem API key).
     * Limpa ruídos comuns do YouTube como "(Official Video)", "(Audio)", "[Lyrics]".
     */
    suspend fun fetchSyncedLyrics(title: String, artist: String): List<LyricLine> {
        val cleanTitle = title
            .replace(Regex("\\s*[(\\[](?:official|audio|video|lyric|lyrics|mv|hd|4k|feat\\.?[^)\\]]*|ft\\.?[^)\\]]*)[)\\]]", RegexOption.IGNORE_CASE), "")
            .trim()
        val cleanArtist = artist
            .replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "")
            .split(",", "&", "feat.", "ft.")
            .firstOrNull()?.trim().orEmpty()

        if (cleanTitle.isBlank()) return emptyList()
        val cacheKey = "lrc:${cleanArtist.lowercase()}:${cleanTitle.lowercase()}"
        return http.cached(cacheKey, 24 * 3600_000L) {
            val encTitle = URLEncoder.encode(cleanTitle, "UTF-8")
            val encArtist = URLEncoder.encode(cleanArtist, "UTF-8")
            // 1. Exact match via /api/get
            val directRaw = runCatching {
                http.getTextDirect(
                    "$LRCLIB_API/get?artist_name=$encArtist&track_name=$encTitle",
                    headers = mapOf("User-Agent" to KairoHttpClient.KAIRO_UA),
                    timeoutMs = 4_500L,
                )
            }.getOrNull()
            if (!directRaw.isNullOrBlank()) {
                val parsed = parseLrclibObject(directRaw)
                if (parsed.isNotEmpty()) return@cached parsed
            }
            // 2. Fallback fuzzy search via /api/search
            val searchQ = URLEncoder.encode("$cleanArtist $cleanTitle".trim(), "UTF-8")
            val searchRaw = runCatching {
                http.getTextDirect(
                    "$LRCLIB_API/search?q=$searchQ",
                    headers = mapOf("User-Agent" to KairoHttpClient.KAIRO_UA),
                    timeoutMs = 4_500L,
                )
            }.getOrNull() ?: return@cached emptyList()
            val arr = runCatching { KairoJson.parseToJsonElement(searchRaw).jsonArray }.getOrNull()
                ?: return@cached emptyList()
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                val synced = obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull
                val lines = LrcParser.parseSyncedLrc(synced)
                if (lines.isNotEmpty()) return@cached lines
            }
            val firstPlain = (arr.firstOrNull() as? JsonObject)?.get("plainLyrics")?.jsonPrimitive?.contentOrNull
            LrcParser.parsePlainLyrics(firstPlain)
        } ?: emptyList()
    }

    private fun parseLrclibObject(raw: String): List<LyricLine> {
        val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val synced = LrcParser.parseSyncedLrc(obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull)
        if (synced.isNotEmpty()) return synced
        return LrcParser.parsePlainLyrics(obj["plainLyrics"]?.jsonPrimitive?.contentOrNull)
    }

    /* ==================== Podcasts (YouTube Music WEB_REMIX, estilo Opentune) ==================== */

    private suspend fun postWebRemix(endpoint: String, extraFields: JsonObject): JsonObject? {
        val visitor = youtube.getVisitorData()
        val body = buildJsonObject {
            put("context", webRemixContext(visitor))
            extraFields.forEach { (k, v) -> put(k, v) }
        }.toString()
        val hdrs = LinkedHashMap<String, String>().apply {
            put("User-Agent", KairoHttpClient.BROWSER_UA)
            put("Origin", "https://music.youtube.com")
            put("Referer", "https://music.youtube.com/")
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", YTM_CLIENT_VERSION)
            if (!visitor.isNullOrBlank()) put("X-Goog-Visitor-Id", visitor)
        }
        val raw = runCatching {
            http.postJsonDirect("$YTM_API/$endpoint?prettyPrint=false", body, headers = hdrs, timeoutMs = 8_000L)
        }.getOrNull() ?: return null
        return runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    suspend fun fetchPodcastHome(): Pair<List<PodcastEpisode>, List<PodcastShow>> = coroutineScope {
        http.cached("ytm:podcasts:home", 20 * 60_000L) {
            val nonMusicTask = async {
                postWebRemix("browse", buildJsonObject { put("browseId", "FEmusic_non_music_audio") })
            }
            val exploreTask = async {
                postWebRemix("browse", buildJsonObject { put("browseId", "FEmusic_explore") })
            }
            val nonMusic = nonMusicTask.await()
            val explore = exploreTask.await()
            val episodes = (
                (nonMusic?.let { PodcastParser.episodesIn(it) }.orEmpty()) +
                    (explore?.let { PodcastParser.episodesIn(it) }.orEmpty())
                ).distinctBy { it.videoId }.take(30)
            val shows = (
                (nonMusic?.let { PodcastParser.showsIn(it) }.orEmpty()) +
                    (explore?.let { PodcastParser.showsIn(it) }.orEmpty())
                ).distinctBy { it.browseId }.take(20)
            episodes to shows
        } ?: (emptyList<PodcastEpisode>() to emptyList())
    }

    suspend fun searchPodcasts(query: String): Pair<List<PodcastShow>, List<PodcastEpisode>> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList<PodcastShow>() to emptyList()
        val showsTask = async {
            val root = postWebRemix(
                "search",
                buildJsonObject {
                    put("query", q)
                    put("params", YTM_PODCAST_SHOWS_PARAMS)
                },
            )
            root?.let { PodcastParser.parseShowSearch(it) }.orEmpty()
        }
        val epsTask = async {
            val root = postWebRemix(
                "search",
                buildJsonObject {
                    put("query", q)
                    put("params", YTM_PODCAST_EPISODES_PARAMS)
                },
            )
            root?.let { PodcastParser.parseEpisodeSearch(it) }.orEmpty()
        }
        showsTask.await() to epsTask.await()
    }

    suspend fun fetchPodcastShow(browseId: String, fallbackShow: PodcastShow? = null): Pair<PodcastShow, List<PodcastEpisode>> {
        val cleanId = browseId.trim()
        if (cleanId.isEmpty()) {
            return (fallbackShow ?: PodcastShow("", "Podcast")) to emptyList()
        }
        return http.cached("ytm:podcast:show:$cleanId", 15 * 60_000L) {
            val root = postWebRemix("browse", buildJsonObject { put("browseId", cleanId) })
            if (root == null) {
                (fallbackShow ?: PodcastShow(cleanId, "Podcast")) to emptyList()
            } else {
                PodcastParser.parseShow(cleanId, root, fallbackShow)
            }
        } ?: ((fallbackShow ?: PodcastShow(cleanId, "Podcast")) to emptyList())
    }
}

/**
 * Parser de Podcasts do YouTube Music (estrutura `musicMultiRowListItemRenderer`,
 * `musicTwoRowItemRenderer` e `MPSP...`, inspirado no Opentune).
 */
object PodcastParser {
    private const val SHOW_PREFIX = "MPSP"
    private const val EPISODE_TYPE = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"

    private fun JsonElement?.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
    private fun JsonElement?.arr(key: String): JsonArray? = (this as? JsonObject)?.get(key) as? JsonArray
    private fun JsonElement?.str(key: String): String? =
        ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonElement?.runsText(): String {
        val runs = this.arr("runs") ?: return ""
        return runs.mapNotNull { it.str("text") }.joinToString("").trim()
    }

    private fun JsonElement?.bestThumb(): String? {
        val raw = this?.arr("thumbnails")?.lastOrNull()?.str("url") ?: return null
        return raw.replace(Regex("=w\\d+-h\\d+[^&]*"), "=w544-h544-l90-rj")
    }

    private fun collectNamed(root: JsonElement, key: String): List<JsonObject> {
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

    fun showsIn(root: JsonElement): List<PodcastShow> =
        collectNamed(root, "musicTwoRowItemRenderer").mapNotNull { r ->
            val bid = r.obj("navigationEndpoint").obj("browseEndpoint").str("browseId")
                ?.takeIf { it.startsWith(SHOW_PREFIX) } ?: return@mapNotNull null
            val title = r.obj("title").runsText().ifBlank { return@mapNotNull null }
            PodcastShow(
                browseId = bid,
                title = title,
                author = r.obj("subtitle").runsText(),
                thumbnailUrl = r.obj("thumbnailRenderer").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb(),
            )
        }.distinctBy { it.browseId }

    fun episodesIn(root: JsonElement, fallbackShow: PodcastShow? = null): List<PodcastEpisode> =
        collectNamed(root, "musicMultiRowListItemRenderer").mapNotNull { r ->
            val watch = r.obj("onTap").obj("watchEndpoint")
                ?: r.obj("overlay").obj("musicItemThumbnailOverlayRenderer")
                    .obj("content").obj("musicPlayButtonRenderer")
                    .obj("playNavigationEndpoint").obj("watchEndpoint")
            val vid = watch.str("videoId") ?: return@mapNotNull null
            val title = r.obj("title").runsText().ifBlank { return@mapNotNull null }
            val showRun = r.obj("secondTitle").arr("runs")?.firstOrNull()
            val progress = r.obj("playbackProgress").obj("musicPlaybackProgressRenderer")
            val subtitleParts = r.obj("subtitle").arr("runs").orEmpty()
                .mapNotNull { it.str("text")?.trim() }
                .filter { it.isNotEmpty() && it != "•" }
            PodcastEpisode(
                videoId = vid,
                title = title,
                showTitle = showRun.str("text") ?: fallbackShow?.title.orEmpty(),
                showBrowseId = showRun.obj("navigationEndpoint").obj("browseEndpoint").str("browseId")
                    ?: fallbackShow?.browseId,
                thumbnailUrl = r.obj("thumbnail").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb()
                    ?: fallbackShow?.thumbnailUrl,
                durationText = progress.obj("durationText").runsText().removePrefix("•").trim(),
                published = subtitleParts.firstOrNull().orEmpty(),
            )
        }.distinctBy { it.videoId }

    fun parseShowSearch(root: JsonObject): List<PodcastShow> =
        collectNamed(root, "musicResponsiveListItemRenderer").mapNotNull { r ->
            val bid = r.obj("navigationEndpoint").obj("browseEndpoint").str("browseId")
                ?.takeIf { it.startsWith(SHOW_PREFIX) } ?: return@mapNotNull null
            val cols = r.arr("flexColumns").orEmpty().map {
                it.obj("musicResponsiveListItemFlexColumnRenderer").obj("text").runsText()
            }
            val title = cols.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PodcastShow(
                browseId = bid,
                title = title,
                author = cols.getOrNull(1).orEmpty(),
                thumbnailUrl = r.obj("thumbnail").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb(),
            )
        }.distinctBy { it.browseId }

    fun parseEpisodeSearch(root: JsonObject): List<PodcastEpisode> =
        collectNamed(root, "musicResponsiveListItemRenderer").mapNotNull { r ->
            val watch = r.obj("overlay").obj("musicItemThumbnailOverlayRenderer")
                .obj("content").obj("musicPlayButtonRenderer")
                .obj("playNavigationEndpoint").obj("watchEndpoint")
            val videoType = watch.obj("watchEndpointMusicSupportedConfigs")
                .obj("watchEndpointMusicConfig").str("musicVideoType")
            val vid = watch.str("videoId") ?: return@mapNotNull null
            if (videoType != null && videoType != EPISODE_TYPE) return@mapNotNull null
            val cols = r.arr("flexColumns").orEmpty().map {
                it.obj("musicResponsiveListItemFlexColumnRenderer").obj("text").arr("runs").orEmpty()
            }
            val title = cols.getOrNull(0).orEmpty().mapNotNull { it.str("text") }.joinToString("").trim()
            if (title.isBlank()) return@mapNotNull null
            val secondRuns = cols.getOrNull(1).orEmpty()
            val showRun = secondRuns.firstOrNull {
                it.obj("navigationEndpoint").obj("browseEndpoint").str("browseId")?.startsWith(SHOW_PREFIX) == true
            }
            val metaText = secondRuns.mapNotNull { it.str("text")?.trim() }.filter { it.isNotEmpty() && it != "•" }
            PodcastEpisode(
                videoId = vid,
                title = title,
                showTitle = showRun.str("text") ?: metaText.getOrNull(1).orEmpty(),
                showBrowseId = showRun.obj("navigationEndpoint").obj("browseEndpoint").str("browseId"),
                thumbnailUrl = r.obj("thumbnail").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb(),
                published = metaText.firstOrNull().orEmpty(),
            )
        }.distinctBy { it.videoId }

    fun parseShow(
        browseId: String,
        root: JsonObject,
        fallbackShow: PodcastShow? = null,
    ): Pair<PodcastShow, List<PodcastEpisode>> {
        val header = collectNamed(root, "musicResponsiveHeaderRenderer").firstOrNull()
        val show = PodcastShow(
            browseId = browseId,
            title = header?.obj("title").runsText().ifBlank { fallbackShow?.title ?: "Podcast" },
            author = header?.obj("straplineTextOne").runsText().ifBlank { fallbackShow?.author.orEmpty() },
            thumbnailUrl = header?.obj("thumbnail").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb()
                ?: fallbackShow?.thumbnailUrl,
            description = header?.obj("description").obj("musicDescriptionShelfRenderer")
                .obj("description").runsText().takeIf { it.isNotBlank() } ?: fallbackShow?.description,
        )
        return show to episodesIn(root, show)
    }
}
