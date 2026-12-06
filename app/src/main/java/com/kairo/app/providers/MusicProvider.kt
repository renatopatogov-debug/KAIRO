package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.SapisidAuth
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.HifiDiagnosticResult
import com.kairo.app.model.MusicAlbumSummary
import com.kairo.app.model.MusicArtistDetail
import com.kairo.app.model.MusicArtistSummary
import com.kairo.app.model.MusicSearchBundle
import com.kairo.app.model.MusicSearchFilter
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.PodcastEpisode
import com.kairo.app.model.PodcastShow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import java.net.URLEncoder
import java.util.Base64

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

object SpotifyPlaylistParser {
    private val TARGET_REGEX = Regex("(playlist|album)[/:]([A-Za-z0-9]{10,40})")
    private val NEXT_DATA_REGEX = Regex(
        "<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    data class TrackSeed(
        val title: String,
        val artist: String,
        val durationMs: Long = 0L,
    )

    fun isSpotifyInput(input: String): Boolean {
        val lower = input.trim().lowercase()
        return lower.contains("open.spotify.com/") ||
            lower.contains("spotify.link/") ||
            lower.contains("spoti.fi/") ||
            lower.startsWith("spotify:playlist:") ||
            lower.startsWith("spotify:album:")
    }

    fun isShortUrl(input: String): Boolean {
        val lower = input.trim().lowercase()
        return lower.contains("spotify.link/") || lower.contains("spoti.fi/")
    }

    fun extractTarget(input: String): Pair<String, String>? {
        val m = TARGET_REGEX.find(input.trim()) ?: return null
        return m.groupValues[1].lowercase() to m.groupValues[2]
    }

    fun formatDurationMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        if (totalSec <= 0L) return "03:30"
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return "%02d:%02d".format(mins, secs)
    }

    fun parseEmbedHtml(html: String): Pair<String?, List<TrackSeed>> {
        val nextJson = NEXT_DATA_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return null to emptyList()
        val root = runCatching { KairoJson.parseToJsonElement(nextJson).jsonObject }.getOrNull()
            ?: return null to emptyList()
        val entity = (((((root["props"] as? JsonObject)
            ?.get("pageProps") as? JsonObject)
            ?.get("state") as? JsonObject)
            ?.get("data") as? JsonObject)
            ?.get("entity") as? JsonObject) ?: return null to emptyList()

        val name = entity["title"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: entity["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }

        val seeds = (entity["trackList"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { t ->
                val title = t["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val artist = t["subtitle"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val dur = t["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                TrackSeed(title = title, artist = artist, durationMs = dur)
            } ?: emptyList()

        return name to seeds
    }
}

data class HifiTrackMatch(
    val id: String,
    val title: String,
    val artist: String,
    val suffix: String = "flac",
    val bitRateKbps: Int = 900,
    val directStreamUrl: String? = null,
)

sealed class TidalDecodedManifest {
    data class DirectAudioUrl(
        val url: String,
        val mimeType: String,
        val codec: String,
        val bitrateKbps: Int,
    ) : TidalDecodedManifest()

    data class DashXmlMpd(
        val mpdXml: String,
        val codec: String,
        val bitrateKbps: Int,
    ) : TidalDecodedManifest()
}

/**
 * Pure JVM helper for Tidal `hifi-api` (DASH XML MPD & BTS Base64 manifests),
 * `tracks.monochrome.st`, and OpenSubsonic (`sachinsenal0x64/hifi`) servers.
 */
object HifiMusicHelper {
    val DEFAULT_PUBLIC_HIFI_HOSTS = listOf(
        "https://tracks.monochrome.st",
    )

    fun isSubsonicEndpoint(endpoint: String): Boolean {
        val lower = endpoint.trim().lowercase()
        return lower.contains("/rest") || lower.contains("u=")
    }

    fun buildSearchUrls(endpoint: String, encodedQuery: String): List<String> {
        val base = endpoint.trim().trimEnd('/').substringBefore('?')
        return if (base.contains("tracks.monochrome.st", ignoreCase = true)) {
            listOf(
                "$base/search/tracks?q=$encodedQuery&limit=6",
                "$base/search?q=$encodedQuery",
                "$base/search/?s=$encodedQuery",
            )
        } else {
            listOf(
                "$base/search/?s=$encodedQuery",
                "$base/search/tracks?q=$encodedQuery&limit=6",
                "$base/search?q=$encodedQuery",
            )
        }
    }

    private fun baseAndParams(endpoint: String): Pair<String, String> {
        val trimmed = endpoint.trim()
        val qIdx = trimmed.indexOf('?')
        val pathPart = (if (qIdx >= 0) trimmed.substring(0, qIdx) else trimmed).trimEnd('/')
        val cleanBase = pathPart.removeSuffix("/rest/search3.view").removeSuffix("/rest")
        val existingQuery = if (qIdx >= 0) trimmed.substring(qIdx + 1) else ""
        return cleanBase to existingQuery
    }

    fun buildSubsonicSearchUrl(endpoint: String, query: String): String {
        val (base, existingQuery) = baseAndParams(endpoint)
        val encQ = URLEncoder.encode(query.trim(), "UTF-8")
        val authPart = if (existingQuery.isNotBlank()) "$existingQuery&" else ""
        return "$base/rest/search3.view?${authPart}v=1.16.1&c=KAIRO&f=json&query=$encQ"
    }

    fun buildSubsonicStreamUrl(endpoint: String, songId: String): String {
        val (base, existingQuery) = baseAndParams(endpoint)
        val encId = URLEncoder.encode(songId.trim(), "UTF-8")
        val authPart = if (existingQuery.isNotBlank()) "$existingQuery&" else ""
        return "$base/rest/stream.view?${authPart}v=1.16.1&c=KAIRO&id=$encId&format=raw"
    }

    fun parseSubsonicSongs(rawJson: String): List<HifiTrackMatch> {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val sr = ((root["subsonic-response"] as? JsonObject)
            ?.get("searchResult3") as? JsonObject) ?: return emptyList()
        val songs = (sr["song"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return emptyList()
        return songs.mapNotNull { s ->
            val id = s["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = s["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val artist = s["artist"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val suffix = s["suffix"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "flac"
            val br = s["bitRate"]?.jsonPrimitive?.intOrNull ?: if (suffix == "flac") 1411 else 320
            HifiTrackMatch(id = id, title = title, artist = artist, suffix = suffix, bitRateKbps = br)
        }
    }

    fun parseHifiRestSongs(rawJson: String): List<HifiTrackMatch> {
        val el = runCatching { KairoJson.parseToJsonElement(rawJson) }.getOrNull() ?: return emptyList()
        val arr = when (el) {
            is JsonArray -> el
            is JsonObject -> {
                val dataObj = el["data"] as? JsonObject
                val tracksObj = (dataObj?.get("tracks") as? JsonObject) ?: (el["tracks"] as? JsonObject)
                (tracksObj?.get("items") as? JsonArray)
                    ?: (dataObj?.get("items") as? JsonArray)
                    ?: (el["items"] as? JsonArray)
                    ?: (el["tracks"] as? JsonArray)
                    ?: (el["results"] as? JsonArray)
                    ?: (el["data"] as? JsonArray)
                    ?: return emptyList()
            }
            else -> return emptyList()
        }
        return arr.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            if (o["playable"]?.jsonPrimitive?.booleanOrNull == false) return@mapNotNull null
            val id = o["trackId"]?.jsonPrimitive?.contentOrNull
                ?: o["id"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: o["name"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: return@mapNotNull null
            val artist = o["artist"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: ((o["artist"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull?.trim())
                ?: ((o["artistNames"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull?.trim())
                ?: ((o["artists"] as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?.let { a -> a["name"]?.jsonPrimitive?.contentOrNull?.trim() ?: a["displayName"]?.jsonPrimitive?.contentOrNull?.trim() }
                ?: ""
            val direct = o["OriginalTrackUrl"]?.jsonPrimitive?.contentOrNull
                ?: o["streamUrl"]?.jsonPrimitive?.contentOrNull
                ?: o["url"]?.jsonPrimitive?.contentOrNull
            val quality = o["audioQuality"]?.jsonPrimitive?.contentOrNull?.lowercase()
                ?: o["suffix"]?.jsonPrimitive?.contentOrNull?.lowercase()
                ?: "flac"
            val br = o["bitRate"]?.jsonPrimitive?.intOrNull ?: 1411
            HifiTrackMatch(id = id, title = title, artist = artist, suffix = quality, bitRateKbps = br, directStreamUrl = direct)
        }
    }

    fun decodeBase64ManifestText(rawManifest: String): String {
        val cleaned = rawManifest.trim()
        if (cleaned.startsWith("<") || cleaned.startsWith("{")) return cleaned
        val decodedBytes = runCatching { Base64.getDecoder().decode(cleaned) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(cleaned) }.getOrNull()
            ?: return cleaned
        return String(decodedBytes, Charsets.UTF_8).trim()
    }

    /**
     * Decodes Tidal `hifi-api` `/track/?id=...` JSON into either a direct BTS FLAC URL
     * or an MPEG-DASH `<MPD>` manifest ready for Media3 DashMediaSource.
     */
    fun decodeTrackResponse(rawJson: String): TidalDecodedManifest? {
        val el = runCatching { KairoJson.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        val targetObj: JsonObject = when (el) {
            is JsonArray -> el.mapNotNull { it as? JsonObject }.firstOrNull { o ->
                o.containsKey("manifest") || o.containsKey("OriginalTrackUrl") || o.containsKey("url")
            } ?: return null
            is JsonObject -> {
                val inner = el["data"]
                when (inner) {
                    is JsonObject -> inner
                    is JsonArray -> inner.mapNotNull { it as? JsonObject }.firstOrNull { o ->
                        o.containsKey("manifest") || o.containsKey("OriginalTrackUrl") || o.containsKey("url")
                    } ?: el
                    else -> el
                }
            }
            else -> return null
        }

        val bitDepth = targetObj["bitDepth"]?.jsonPrimitive?.intOrNull ?: 16
        val sampleRate = targetObj["sampleRate"]?.jsonPrimitive?.intOrNull ?: 44_100
        val aq = targetObj["audioQuality"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val inferredBitrate = when {
            bitDepth >= 24 || aq.equals("HI_RES_LOSSLESS", ignoreCase = true) ->
                if (sampleRate >= 96_000) 2304 else 1411
            else -> 1411
        }
        val codecLabel = if (bitDepth >= 24) "FLAC 24B" else "FLAC"

        val directUrl = targetObj["OriginalTrackUrl"]?.jsonPrimitive?.contentOrNull
            ?: targetObj["streamUrl"]?.jsonPrimitive?.contentOrNull
            ?: targetObj["url"]?.jsonPrimitive?.contentOrNull
        if (!directUrl.isNullOrBlank()) {
            return TidalDecodedManifest.DirectAudioUrl(
                url = directUrl,
                mimeType = "audio/flac",
                codec = codecLabel,
                bitrateKbps = inferredBitrate,
            )
        }

        val rawManifest = targetObj["manifest"]?.jsonPrimitive?.contentOrNull ?: return null
        val manifestMime = targetObj["manifestMimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val decoded = decodeBase64ManifestText(rawManifest)
        if (decoded.isBlank()) return null

        if (manifestMime.contains("dash+xml", ignoreCase = true) || decoded.trimStart().startsWith("<")) {
            return TidalDecodedManifest.DashXmlMpd(
                mpdXml = decoded,
                codec = codecLabel,
                bitrateKbps = inferredBitrate,
            )
        }

        if (decoded.trimStart().startsWith("{")) {
            val btsObj = runCatching { KairoJson.parseToJsonElement(decoded).jsonObject }.getOrNull() ?: return null
            val btsUrl = (btsObj["urls"] as? JsonArray)
                ?.firstOrNull()?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: return null
            val btsMime = btsObj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "audio/flac"
            val btsCodec = btsObj["codecs"]?.jsonPrimitive?.contentOrNull?.uppercase()?.take(8)
                ?.let { if (it == "FLAC") codecLabel else it }
                ?: codecLabel
            return TidalDecodedManifest.DirectAudioUrl(
                url = btsUrl,
                mimeType = btsMime,
                codec = btsCodec,
                bitrateKbps = inferredBitrate,
            )
        }
        return null
    }

    fun pickBestMatch(targetTitle: String, targetArtist: String, candidates: List<HifiTrackMatch>): HifiTrackMatch? {
        if (candidates.isEmpty()) return null
        val scored = candidates.mapNotNull { c ->
            val titleSim = TitleMatcher.similarity(targetTitle, c.title)
            val artistSim = if (targetArtist.isBlank() || c.artist.isBlank()) {
                0.5
            } else {
                TitleMatcher.similarity(targetArtist, c.artist)
            }
            val score = titleSim * 0.72 + artistSim * 0.28
            if (score >= 0.45) c to score else null
        }
        return scored.maxByOrNull { it.second }?.first
    }
}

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
        private const val YTM_ARTISTS_PARAMS = "EgWKAQIgAWoMEAMQBBAJEAoQBRAV"
        private const val YTM_ALBUMS_PARAMS = "EgWKAQIYAWoMEAMQBBAJEAoQBRAV"
        const val YTM_PODCAST_SHOWS_PARAMS = "EgWKAQJQAWoKEAkQChAFEAMQBA=="
        const val YTM_PODCAST_EPISODES_PARAMS = "EgWKAQJIAWoKEAkQChAFEAMQBA=="
        private const val LRCLIB_API = "https://lrclib.net/api"
        private const val PUBLIC_HIFI_COOLDOWN_MS = 90_000L
    }

    private val publicHifiCooldownUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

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

    suspend fun searchMusicRich(
        query: String,
        filter: MusicSearchFilter = MusicSearchFilter.ALL,
        customMusicEndpoint: String,
        customYtEndpoint: String,
    ): MusicSearchBundle = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope MusicSearchBundle()
        val songsJob = async {
            if (filter == MusicSearchFilter.ALL || filter == MusicSearchFilter.SONGS) {
                runCatching { searchMusic(q, customMusicEndpoint, customYtEndpoint) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        val artistsJob = async {
            if (filter == MusicSearchFilter.ALL || filter == MusicSearchFilter.ARTISTS) {
                runCatching { searchYtMusicArtists(q) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        val albumsJob = async {
            if (filter == MusicSearchFilter.ALL || filter == MusicSearchFilter.ALBUMS) {
                runCatching { searchYtMusicAlbums(q) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        MusicSearchBundle(
            tracks = songsJob.await(),
            artists = artistsJob.await(),
            albums = albumsJob.await(),
        )
    }

    private suspend fun searchYtMusicArtists(query: String): List<MusicArtistSummary> {
        val root = postWebRemix(
            "search",
            buildJsonObject {
                put("query", query)
                put("params", YTM_ARTISTS_PARAMS)
            },
        ) ?: return emptyList()
        return YtmCatalogParser.parseArtists(root)
    }

    private suspend fun searchYtMusicAlbums(query: String): List<MusicAlbumSummary> {
        val root = postWebRemix(
            "search",
            buildJsonObject {
                put("query", query)
                put("params", YTM_ALBUMS_PARAMS)
            },
        ) ?: return emptyList()
        return YtmCatalogParser.parseAlbums(root)
    }

    suspend fun fetchArtistDetail(
        artistIdOrName: String,
        fallbackName: String = "",
        fallbackThumb: String? = null,
    ): MusicArtistDetail? {
        val clean = artistIdOrName.trim()
        if (clean.isBlank()) return null
        val resolvedId = if (clean.startsWith("UC") && clean.length >= 20) {
            clean
        } else {
            searchYtMusicArtists(clean).firstOrNull()?.browseId ?: return null
        }
        return http.cached("ytm:artist_v1:$resolvedId", 15 * 60_000L) {
            val root = ytmBrowse(resolvedId) ?: return@cached null
            val baseName = fallbackName.ifBlank { if (clean.startsWith("UC")) "Artista" else clean }
            YtmCatalogParser.parseArtistBrowse(resolvedId, root, baseName, fallbackThumb) { r, out, fbArtist ->
                collectMusicItems(r, out, fbArtist)
            }
        }
    }

    suspend fun testHifiConnection(endpointInput: String): HifiDiagnosticResult {
        val target = endpointInput.trim().takeIf { isUsableCustomEndpoint(it) }
            ?: HifiMusicHelper.DEFAULT_PUBLIC_HIFI_HOSTS.first()
        val label = target.removePrefix("https://").removePrefix("http://").substringBefore("/")
        val startMs = System.currentTimeMillis()

        if (HifiMusicHelper.isSubsonicEndpoint(target)) {
            val res = runCatching {
                fetchViaHifiServerUncached(target, "One More Time", "Daft Punk", preferSingleFileBts = true, timeoutMs = 4_500L)
            }
            val elapsed = System.currentTimeMillis() - startMs
            val stream = res.getOrNull()
            return if (stream != null) {
                HifiDiagnosticResult(
                    ok = true,
                    endpointLabel = label,
                    codec = stream.codecBadge,
                    latencyMs = elapsed,
                    message = "Subsonic OK · ${stream.codecBadge} (${elapsed} ms)",
                )
            } else {
                HifiDiagnosticResult(
                    ok = false,
                    endpointLabel = label,
                    latencyMs = elapsed,
                    message = "Subsonic sem resposta FLAC válida (${elapsed} ms). Verifique URL e usuário/token.",
                )
            }
        }

        val base = target.trimEnd('/').substringBefore('?')
        val encQ = URLEncoder.encode("Daft Punk", "UTF-8")
        var searchRaw: String? = null
        for (searchUrl in HifiMusicHelper.buildSearchUrls(base, encQ)) {
            searchRaw = runCatching { http.getTextDirect(searchUrl, timeoutMs = 4_500L) }.getOrNull()
            if (!searchRaw.isNullOrBlank()) break
        }
        val elapsedSearch = System.currentTimeMillis() - startMs
        if (searchRaw.isNullOrBlank()) {
            return HifiDiagnosticResult(
                ok = false,
                endpointLabel = label,
                latencyMs = elapsedSearch,
                message = "Servidor $label não respondeu na busca (${elapsedSearch} ms).",
            )
        }
        val songs = HifiMusicHelper.parseHifiRestSongs(searchRaw)
        val first = songs.firstOrNull()
            ?: return HifiDiagnosticResult(
                ok = false,
                endpointLabel = label,
                latencyMs = elapsedSearch,
                message = "Busca em $label não retornou faixas compatíveis.",
            )

        val stream = runCatching {
            resolveMatchedHifiTrack(base, first, preferSingleFileBts = false, timeoutMs = 5_500L)
        }.getOrNull()
        val totalMs = System.currentTimeMillis() - startMs
        return if (stream != null) {
            publicHifiCooldownUntilMs.remove(target)
            HifiDiagnosticResult(
                ok = true,
                endpointLabel = label,
                codec = stream.codecBadge,
                latencyMs = totalMs,
                message = "HiFi ativo em $label · ${stream.codecBadge} (${totalMs} ms)",
            )
        } else {
            HifiDiagnosticResult(
                ok = false,
                endpointLabel = label,
                latencyMs = totalMs,
                message = "Busca OK em $label, mas streaming/manifesto FLAC falhou/expirou (${totalMs} ms).",
            )
        }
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

    private fun collectMusicItems(
        el: JsonElement,
        out: MutableList<MusicTrack>,
        fallbackArtist: String? = null,
    ) {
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
                    val col1Runs = ((cols.getOrNull(1)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)
                        ?.get("text") as? JsonObject)
                        ?.get("runs") as? JsonArray
                    val artistBrowseId = col1Runs?.firstNotNullOfOrNull { runEl ->
                        val be = ((runEl as? JsonObject)?.get("navigationEndpoint") as? JsonObject)
                            ?.get("browseEndpoint") as? JsonObject
                        val bid = be?.get("browseId")?.jsonPrimitive?.contentOrNull
                        val pageType = ((be?.get("browseEndpointContextSupportedConfigs") as? JsonObject)
                            ?.get("browseEndpointContextMusicConfig") as? JsonObject)
                            ?.get("pageType")?.jsonPrimitive?.contentOrNull
                        if (bid != null && (pageType == "MUSIC_PAGE_TYPE_ARTIST" || bid.startsWith("UC"))) bid else null
                    }
                    val parts = meta.split("•").map { it.trim() }.filter { it.isNotEmpty() }
                    val rawArtist = parts.firstOrNull()?.takeIf { !it.contains("Tocou", ignoreCase = true) && !it.contains("plays", ignoreCase = true) }
                    val artist = rawArtist ?: fallbackArtist?.takeIf { it.isNotBlank() } ?: "YT Music"
                    val album = if (parts.size >= 3) parts[1] else null
                    val fixedCols = (item["fixedColumns"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
                    val fixedDuration = fixedCols.firstNotNullOfOrNull { fc ->
                        val runs = ((fc["musicResponsiveListItemFixedColumnRenderer"] as? JsonObject)
                            ?.get("text") as? JsonObject)
                            ?.get("runs") as? JsonArray
                        runs?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                            ?.joinToString("")?.trim()?.takeIf { it.contains(":") }
                    }
                    val duration = fixedDuration ?: parts.lastOrNull()?.takeIf { it.contains(":") } ?: "03:30"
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
                                artistBrowseId = artistBrowseId,
                                album = album,
                                durationText = duration,
                                artworkUrl = thumb,
                                source = "ytmusic",
                            ),
                        )
                    }
                    return
                }
                el.values.forEach { collectMusicItems(it, out, fallbackArtist) }
            }
            is JsonArray -> el.forEach { collectMusicItems(it, out, fallbackArtist) }
            else -> Unit
        }
    }

    suspend fun resolveAudioStream(
        trackId: String,
        customMusicEndpoint: String,
        customYtEndpoint: String = "",
        quality: AudioQuality = AudioQuality.HIFI,
        trackTitle: String = "",
        trackArtist: String = "",
        preferSingleFileBts: Boolean = false,
    ): ResolvedAudioStream? {
        // 1. HiFi automático (instância configurada ou fallback público com proteção de cooldown)
        var hifiFallbackNote: String? = null
        if (quality == AudioQuality.HIFI && trackTitle.isNotBlank()) {
            if (isUsableCustomEndpoint(customMusicEndpoint)) {
                val hifi = runCatching {
                    resolveViaHifiServer(
                        endpoint = customMusicEndpoint,
                        trackTitle = trackTitle,
                        trackArtist = trackArtist,
                        preferSingleFileBts = preferSingleFileBts,
                        timeoutMs = 4_500L,
                    )
                }.getOrNull()
                if (hifi != null) return hifi
                hifiFallbackNote = "Servidor HiFi configurado offline · Fallback YT"
            } else {
                val now = System.currentTimeMillis()
                for (publicHost in HifiMusicHelper.DEFAULT_PUBLIC_HIFI_HOSTS) {
                    val cooldown = publicHifiCooldownUntilMs[publicHost] ?: 0L
                    if (now < cooldown) continue
                    val hifi = runCatching {
                        resolveViaHifiServer(
                            endpoint = publicHost,
                            trackTitle = trackTitle,
                            trackArtist = trackArtist,
                            preferSingleFileBts = preferSingleFileBts,
                            timeoutMs = 5_500L,
                        )
                    }.getOrNull()
                    if (hifi != null) return hifi
                    publicHifiCooldownUntilMs[publicHost] = now + PUBLIC_HIFI_COOLDOWN_MS
                }
                hifiFallbackNote = "HiFi público indisponível · Configure URL nos Ajustes"
            }
        }

        // 2. Optional self-hosted Metrolist/Vivi/FastAPI track endpoint
        if (isUsableCustomEndpoint(customMusicEndpoint) && !HifiMusicHelper.isSubsonicEndpoint(customMusicEndpoint)) {
            val base = customMusicEndpoint.trim().trimEnd('/').substringBefore('?')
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

        val ytQuality = if (quality == AudioQuality.HIFI) AudioQuality.HIGH else quality
        val ytStream = youtube.resolveAudioStream(trackId, customYtEndpoint, ytQuality) ?: return null
        return if (hifiFallbackNote != null) {
            ytStream.copy(
                sourceLabel = "KAIRO AUDIO · YT FALLBACK",
                hifiFallbackNote = hifiFallbackNote,
            )
        } else {
            ytStream
        }
    }

    private suspend fun resolveViaHifiServer(
        endpoint: String,
        trackTitle: String,
        trackArtist: String,
        preferSingleFileBts: Boolean,
        timeoutMs: Long,
    ): ResolvedAudioStream? {
        val cacheKey = "hifi:v1:${endpoint.trim().lowercase()}:${trackTitle.lowercase()}:${trackArtist.lowercase()}:$preferSingleFileBts"
        http.cache.get<ResolvedAudioStream>(cacheKey)?.let { return it }
        val resolved = fetchViaHifiServerUncached(endpoint, trackTitle, trackArtist, preferSingleFileBts, timeoutMs)
        if (resolved != null) {
            http.cache.put(cacheKey, resolved, 15 * 60_000L)
        }
        return resolved
    }

    private suspend fun fetchViaHifiServerUncached(
        endpoint: String,
        trackTitle: String,
        trackArtist: String,
        preferSingleFileBts: Boolean,
        timeoutMs: Long,
    ): ResolvedAudioStream? {
        val query = "$trackTitle $trackArtist".trim()
        if (query.isBlank()) return null

        if (HifiMusicHelper.isSubsonicEndpoint(endpoint)) {
            val searchUrl = HifiMusicHelper.buildSubsonicSearchUrl(endpoint, query)
            val raw = runCatching { http.getTextDirect(searchUrl, timeoutMs = timeoutMs) }.getOrNull() ?: return null
            val songs = HifiMusicHelper.parseSubsonicSongs(raw)
            val best = HifiMusicHelper.pickBestMatch(trackTitle, trackArtist, songs) ?: return null
            val streamUrl = HifiMusicHelper.buildSubsonicStreamUrl(endpoint, best.id)
            val codec = if (best.suffix.contains("flac", ignoreCase = true)) "FLAC" else best.suffix.uppercase().take(6)
            return ResolvedAudioStream(
                url = streamUrl,
                codec = codec,
                bitrateKbps = best.bitRateKbps,
                mimeType = if (codec == "FLAC") "audio/flac" else "audio/mp4",
                sourceLabel = "KAIRO AUDIO · HIFI",
            )
        }

        val base = endpoint.trim().trimEnd('/').substringBefore('?')
        val encQ = URLEncoder.encode(query, "UTF-8")
        var raw: String? = null
        for (searchUrl in HifiMusicHelper.buildSearchUrls(base, encQ)) {
            raw = runCatching { http.getTextDirect(searchUrl, timeoutMs = timeoutMs) }.getOrNull()
            if (!raw.isNullOrBlank()) break
        }
        if (raw.isNullOrBlank()) return null

        val songs = HifiMusicHelper.parseHifiRestSongs(raw)
        val best = HifiMusicHelper.pickBestMatch(trackTitle, trackArtist, songs) ?: return null
        return resolveMatchedHifiTrack(base, best, preferSingleFileBts, timeoutMs)
    }

    private suspend fun probeHifiStreamReachable(url: String, timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
        val probeClient = http.directOkHttp.newBuilder()
            .connectTimeout(timeoutMs.coerceAtMost(4_500L), java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.coerceAtLeast(5_000L), java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val headOk = runCatching {
            val headReq = Request.Builder().url(url).head().build()
            probeClient.newCall(headReq).execute().use { res ->
                res.isSuccessful || res.code == 206
            }
        }.getOrDefault(false)
        if (headOk) return@withContext true

        runCatching {
            val rangeReq = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-15")
                .get()
                .build()
            probeClient.newCall(rangeReq).execute().use { res ->
                res.isSuccessful || res.code == 206
            }
        }.getOrDefault(false)
    }

    private suspend fun resolveMatchedHifiTrack(
        base: String,
        best: HifiTrackMatch,
        preferSingleFileBts: Boolean,
        timeoutMs: Long,
    ): ResolvedAudioStream? {
        // Case A: Direct REST stream URL (or tracks.monochrome.st `/track/<id>` verified via HEAD/Range)
        val directCandidate = best.directStreamUrl
            ?: if (base.contains("tracks.monochrome.st", ignoreCase = true)) "$base/track/${best.id}" else null
        if (!directCandidate.isNullOrBlank()) {
            val reachable = if (base.contains("tracks.monochrome.st", ignoreCase = true)) {
                probeHifiStreamReachable(directCandidate, timeoutMs)
            } else {
                true
            }
            if (reachable) {
                val codec = if (best.suffix.contains("flac", ignoreCase = true) || best.suffix == "lossless") {
                    "FLAC"
                } else {
                    best.suffix.uppercase().take(6).ifBlank { "FLAC" }
                }
                return ResolvedAudioStream(
                    url = directCandidate,
                    codec = codec,
                    bitrateKbps = best.bitRateKbps,
                    mimeType = if (codec.startsWith("FLAC")) "audio/flac" else "audio/mp4",
                    sourceLabel = "KAIRO AUDIO · HIFI",
                )
            }
        }

        // Case B: binimum/hifi-api `/track/?id=<id>&quality=...` returning Base64 `manifest` (DASH MPD or BTS JSON)
        val reqQualities = if (preferSingleFileBts) listOf("LOSSLESS") else listOf("HI_RES_LOSSLESS", "LOSSLESS")
        for (qParam in reqQualities) {
            val trRaw = runCatching {
                http.getTextDirect("$base/track/?id=${best.id}&quality=$qParam", timeoutMs = timeoutMs)
            }.getOrNull() ?: continue
            when (val manifest = HifiMusicHelper.decodeTrackResponse(trRaw)) {
                is TidalDecodedManifest.DirectAudioUrl -> {
                    return ResolvedAudioStream(
                        url = manifest.url,
                        codec = manifest.codec,
                        bitrateKbps = manifest.bitrateKbps,
                        mimeType = manifest.mimeType,
                        sourceLabel = "KAIRO AUDIO · HIFI",
                    )
                }
                is TidalDecodedManifest.DashXmlMpd -> {
                    if (!preferSingleFileBts) {
                        return ResolvedAudioStream(
                            url = "",
                            codec = manifest.codec,
                            bitrateKbps = manifest.bitrateKbps,
                            mimeType = "application/dash+xml",
                            sourceLabel = "KAIRO AUDIO · HIFI DASH",
                            inlineDashMpdXml = manifest.mpdXml,
                        )
                    }
                }
                null -> Unit
            }
        }
        return null
    }

    suspend fun resolveAudioStreamUrl(
        trackId: String,
        customMusicEndpoint: String,
        customYtEndpoint: String = "",
        quality: AudioQuality = AudioQuality.HIFI,
        trackTitle: String = "",
        trackArtist: String = "",
    ): String? {
        return resolveAudioStream(trackId, customMusicEndpoint, customYtEndpoint, quality, trackTitle, trackArtist)?.url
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
     * Busca título + faixas de playlists do YT Music, YouTube ou Spotify público (por link/URI).
     * Playlists do Spotify são lidas via página Embed pública (sem API key/Premium) e casadas no YT Music.
     */
    suspend fun fetchPlaylistTracks(
        browseIdOrUrl: String,
        cookieHeader: String? = null,
        fallbackArtist: String? = null,
    ): Pair<String?, List<MusicTrack>> {
        if (SpotifyPlaylistParser.isSpotifyInput(browseIdOrUrl)) {
            return importSpotifyPlaylist(browseIdOrUrl)
        }

        val browseId = MusicPlaylistParser.extractPlaylistBrowseId(browseIdOrUrl)
            ?: browseIdOrUrl.trim().takeIf { it.startsWith("VL") || it.startsWith("FE") || it.startsWith("MPRE") || it.startsWith("OLAK") }
            ?: return null to emptyList()

        val root = ytmBrowse(browseId, cookieHeader) ?: return null to emptyList()
        val title = extractHeaderTitle(root)
        val out = ArrayList<MusicTrack>()
        collectMusicItems(root, out, fallbackArtist)
        return title to out.distinctBy { it.id }.take(120)
    }

    private suspend fun importSpotifyPlaylist(rawUrl: String): Pair<String?, List<MusicTrack>> = coroutineScope {
        var resolvedUrl = rawUrl.trim()
        if (SpotifyPlaylistParser.isShortUrl(resolvedUrl)) {
            val redirected = runCatching {
                withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url(resolvedUrl)
                        .header("User-Agent", KairoHttpClient.BROWSER_UA)
                        .get()
                        .build()
                    http.directOkHttp.newCall(req).execute().use { res -> res.request.url.toString() }
                }
            }.getOrNull()
            if (!redirected.isNullOrBlank()) resolvedUrl = redirected
        }

        val (targetType, targetId) = SpotifyPlaylistParser.extractTarget(resolvedUrl)
            ?: return@coroutineScope null to emptyList()
        val embedHtml = runCatching {
            http.getTextDirect(
                "https://open.spotify.com/embed/$targetType/$targetId",
                headers = mapOf("User-Agent" to KairoHttpClient.BROWSER_UA),
                timeoutMs = 10_000L,
            )
        }.getOrNull() ?: return@coroutineScope null to emptyList()

        val (plTitle, seeds) = SpotifyPlaylistParser.parseEmbedHtml(embedHtml)
        if (seeds.isEmpty()) return@coroutineScope plTitle to emptyList()

        val sem = Semaphore(6)
        val matched = seeds.take(35).mapIndexed { index, seed ->
            async {
                sem.withPermit {
                    val q = "${seed.title} ${seed.artist}".trim()
                    val candidate = runCatching { searchYtMusicInnerTube(q).firstOrNull() }.getOrNull()
                    index to candidate?.let { c ->
                        if (c.durationText == "03:30" && seed.durationMs > 0L) {
                            c.copy(durationText = SpotifyPlaylistParser.formatDurationMs(seed.durationMs))
                        } else {
                            c
                        }
                    }
                }
            }
        }.awaitAll()
            .sortedBy { it.first }
            .mapNotNull { it.second }
            .distinctBy { it.id }

        plTitle to matched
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

/**
 * Pure JVM parser for YouTube Music Artists, Albums, and Artist Detail browse payloads.
 */
object YtmCatalogParser {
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

    fun parseArtists(root: JsonObject): List<MusicArtistSummary> {
        return collectNamed(root, "musicResponsiveListItemRenderer").mapNotNull { r ->
            val be = r.obj("navigationEndpoint").obj("browseEndpoint")
            val bid = be.str("browseId") ?: return@mapNotNull null
            val pageType = be.obj("browseEndpointContextSupportedConfigs")
                .obj("browseEndpointContextMusicConfig").str("pageType")
            if (pageType != null && pageType != "MUSIC_PAGE_TYPE_ARTIST") return@mapNotNull null
            val cols = r.arr("flexColumns").orEmpty().map {
                it.obj("musicResponsiveListItemFlexColumnRenderer").obj("text").runsText()
            }
            val name = cols.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            MusicArtistSummary(
                browseId = bid,
                name = name,
                subtitle = cols.getOrNull(1).orEmpty().ifBlank { "Artista" },
                thumbnailUrl = r.obj("thumbnail").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb(),
            )
        }.distinctBy { it.browseId }.take(15)
    }

    fun parseAlbums(root: JsonObject): List<MusicAlbumSummary> {
        return collectNamed(root, "musicResponsiveListItemRenderer").mapNotNull { r ->
            val be = r.obj("navigationEndpoint").obj("browseEndpoint")
            val bid = be.str("browseId") ?: return@mapNotNull null
            val pageType = be.obj("browseEndpointContextSupportedConfigs")
                .obj("browseEndpointContextMusicConfig").str("pageType")
            if (pageType != null && pageType != "MUSIC_PAGE_TYPE_ALBUM" && !bid.startsWith("MPRE")) {
                return@mapNotNull null
            }
            val cols = r.arr("flexColumns").orEmpty().map {
                it.obj("musicResponsiveListItemFlexColumnRenderer").obj("text").runsText()
            }
            val title = cols.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val metaRuns = r.arr("flexColumns")?.getOrNull(1)
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")?.arr("runs").orEmpty()
            val artistId = metaRuns.firstNotNullOfOrNull { runEl ->
                val runBe = runEl.obj("navigationEndpoint").obj("browseEndpoint")
                val id = runBe.str("browseId")
                if (id != null && id.startsWith("UC")) id else null
            }
            val parts = cols.getOrNull(1).orEmpty().split("•").map { it.trim() }.filter { it.isNotEmpty() }
            val filteredParts = parts.filterNot {
                it.equals("Álbum", ignoreCase = true) ||
                    it.equals("Album", ignoreCase = true) ||
                    it.equals("EP", ignoreCase = true) ||
                    it.equals("Single", ignoreCase = true)
            }
            val year = filteredParts.lastOrNull()?.takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty()
            val artist = filteredParts.firstOrNull { it != year }.orEmpty()
            MusicAlbumSummary(
                browseId = bid,
                title = title,
                artist = artist,
                artistBrowseId = artistId,
                yearText = year,
                thumbnailUrl = r.obj("thumbnail").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb(),
            )
        }.distinctBy { it.browseId }.take(15)
    }

    fun parseArtistBrowse(
        browseId: String,
        root: JsonObject,
        fallbackName: String,
        fallbackThumb: String?,
        collectTracks: (JsonElement, MutableList<MusicTrack>, String?) -> Unit,
    ): MusicArtistDetail {
        val hdr = collectNamed(root, "musicImmersiveHeaderRenderer").firstOrNull()
            ?: collectNamed(root, "musicVisualHeaderRenderer").firstOrNull()
            ?: collectNamed(root, "musicResponsiveHeaderRenderer").firstOrNull()
        val name = hdr?.obj("title").runsText().ifBlank { fallbackName }
        val desc = hdr?.obj("description").runsText().takeIf { it.isNotBlank() }
        val sub = hdr?.obj("subscriptionButton")?.obj("subscribeButtonRenderer")
            ?.obj("subscriberCountText").runsText()
            ?.takeIf { it.isNotBlank() }
            ?: "Artista · YT Music"
        val avatar = hdr?.obj("thumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.bestThumb()
            ?: hdr?.obj("foregroundThumbnail")?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.bestThumb()
            ?: fallbackThumb

        val topTracks = ArrayList<MusicTrack>()
        collectTracks(root, topTracks, name)

        val albums = collectNamed(root, "musicTwoRowItemRenderer").mapNotNull { r ->
            val be = r.obj("navigationEndpoint").obj("browseEndpoint")
            val bid = be.str("browseId") ?: return@mapNotNull null
            val pageType = be.obj("browseEndpointContextSupportedConfigs")
                .obj("browseEndpointContextMusicConfig").str("pageType")
            if (pageType != "MUSIC_PAGE_TYPE_ALBUM" && !bid.startsWith("MPRE")) return@mapNotNull null
            val aTitle = r.obj("title").runsText().ifBlank { return@mapNotNull null }
            val aSub = r.obj("subtitle").runsText()
            MusicAlbumSummary(
                browseId = bid,
                title = aTitle,
                artist = name,
                artistBrowseId = browseId,
                yearText = aSub,
                thumbnailUrl = r.obj("thumbnailRenderer").obj("musicThumbnailRenderer").obj("thumbnail").bestThumb(),
            )
        }.distinctBy { it.browseId }.take(20)

        return MusicArtistDetail(
            browseId = browseId,
            name = name,
            subtitle = sub,
            description = desc,
            avatarUrl = avatar,
            topTracks = topTracks.distinctBy { it.id }.take(20),
            albums = albums,
        )
    }
}
