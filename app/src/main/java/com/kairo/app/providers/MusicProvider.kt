package com.kairo.app.providers

import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoDiagnosticLog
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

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
    val durationSec: Long = 0L,
)

data class DeezerTrackMeta(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val isrc: String? = null,
    val coverUrl: String? = null,
)

data class AddonManifestInfo(
    val id: String,
    val name: String,
    val checkValidLossless: Boolean,
    val hasSearch: Boolean,
    val hasStream: Boolean,
    val defaultParams: Map<String, String>,
)

object DeezerMetaHelper {
    fun parseSearchBestMatch(
        rawJson: String,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Long = 0L,
    ): DeezerTrackMeta? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonArray ?: return null
        val cleanTargetTitle = JioSaavnHelper.cleanTrackTitle(targetTitle, targetArtist)
        val cleanTargetArtist = JioSaavnHelper.cleanTrackArtist(targetArtist)

        var best: DeezerTrackMeta? = null
        var bestScore = -1.0
        for (el in data) {
            val o = el as? JsonObject ?: continue
            val id = o["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val candTitle = o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val artistObj = o["artist"] as? JsonObject
            val candArtist = artistObj?.get("name")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val dur = o["duration"]?.jsonPrimitive?.longOrNull ?: 0L

            if (targetDurationSec > 0L && dur > 0L && abs(dur - targetDurationSec) > 12L) continue
            val tSim = maxOf(
                TitleMatcher.similarity(targetTitle, candTitle),
                TitleMatcher.similarity(cleanTargetTitle, candTitle),
            )
            if (tSim < 0.62) continue
            val aSim = if (cleanTargetArtist.isBlank() || candArtist.isBlank()) {
                0.5
            } else {
                TitleMatcher.similarity(cleanTargetArtist, candArtist)
            }
            if (cleanTargetArtist.isNotBlank() && aSim < 0.40) continue
            val durBonus = if (targetDurationSec > 0L && dur > 0L && abs(dur - targetDurationSec) <= 3L) 0.15 else 0.0
            val score = tSim * 0.65 + aSim * 0.35 + durBonus
            if (score > bestScore) {
                bestScore = score
                val albumObj = o["album"] as? JsonObject
                val cover = albumObj?.get("cover_xl")?.jsonPrimitive?.contentOrNull
                    ?: albumObj?.get("cover_big")?.jsonPrimitive?.contentOrNull
                best = DeezerTrackMeta(
                    id = id,
                    title = candTitle,
                    artist = candArtist,
                    durationSec = dur,
                    isrc = o["isrc"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
                    coverUrl = cover,
                )
            }
        }
        return best
    }

    fun parseTrackIsrc(rawJson: String): String? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        return obj["isrc"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length in 8..20 }
    }
}

object JioSaavnHelper {
    private const val DES_KEY = "38346591"
    private val BRACKET_NOISE = Regex(
        """\s*[(\[][^\])]*\b(?:official|video|audio|lyric|lyrics|mv|hd|4k|visualizer|ao\s*vivo|live|clipe)\b[^\])]*[\])]""",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_NOISE = Regex(
        """\s*\b(?:official\s+music\s+video|official\s+video|official\s+audio|music\s+video|lyric\s+video|clipe\s+oficial|v[íi]deo\s+oficial)\b.*$""",
        RegexOption.IGNORE_CASE,
    )
    private val FEAT_SUFFIX = Regex("""\s*\b(?:feat\.?|ft\.?|featuring)\b.*$""", RegexOption.IGNORE_CASE)
    private val SUFFIX_QUALITY_REGEX = Regex("""_(48|96|160|320)\.(mp4|aac|mp3)(?=[?#]|$)""", RegexOption.IGNORE_CASE)
    private val BLOCKED_VARIANTS = listOf("techno", "nightcore", "slowed", "reverb", "sped up", "8d", "remix", "cover", "instrumental", "karaoke", "ambient")

    fun cleanTrackArtist(artist: String): String {
        val noTopic = artist.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
        val noFeat = noTopic.replace(FEAT_SUFFIX, "")
        val primary = noFeat.substringBefore(',').substringBefore('&').trim()
        return primary.replace(Regex("""\s+"""), " ").ifBlank { artist.trim() }
    }

    fun cleanTrackTitle(title: String, artist: String): String {
        var out = title.replace(BRACKET_NOISE, "").replace(STANDALONE_NOISE, "").replace(FEAT_SUFFIX, "")
        val cleanArt = cleanTrackArtist(artist)
        if (cleanArt.isNotBlank() && out.contains(" - ")) {
            val parts = out.split(" - ")
            if (parts.size >= 2 && (parts.first().trim().equals(cleanArt, true) || parts.first().trim().contains(cleanArt, true))) {
                out = parts.drop(1).joinToString(" - ")
            }
        }
        return out.replace(Regex("""\s+"""), " ").trim().ifBlank { title.trim() }
    }

    fun decryptMediaUrl(encryptedUrl: String): String {
        val cleaned = encryptedUrl.trim()
        if (cleaned.isEmpty()) return ""
        return runCatching {
            val keySpec = SecretKeySpec(DES_KEY.toByteArray(Charsets.UTF_8), "DES")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            val decoded = Base64.getDecoder().decode(cleaned)
            String(cipher.doFinal(decoded), Charsets.UTF_8).trim()
        }.getOrDefault("")
    }

    fun to320KbpsUrl(decryptedUrl: String): String {
        if (decryptedUrl.isBlank()) return ""
        return if (SUFFIX_QUALITY_REGEX.containsMatchIn(decryptedUrl)) {
            decryptedUrl.replace(SUFFIX_QUALITY_REGEX) { m -> "_320.${m.groupValues[2]}" }
        } else {
            decryptedUrl.replace("_96.", "_320.").replace("_160.", "_320.")
        }
    }

    private fun hasVariantMismatch(targetTitle: String, candidateTitle: String): Boolean {
        val tLower = targetTitle.lowercase()
        val cLower = candidateTitle.lowercase()
        return BLOCKED_VARIANTS.any { variant -> cLower.contains(variant) && !tLower.contains(variant) }
    }

    fun parseSearchCandidateIds(
        rawJson: String,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Long = 0L,
    ): List<String> {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        val cleanTitle = cleanTrackTitle(targetTitle, targetArtist)
        val cleanArtist = cleanTrackArtist(targetArtist)

        return results.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val song = o["song"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val primaryArtists = o["primary_artists"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val more = o["more_info"] as? JsonObject
            val candDur = more?.get("duration")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            if (song.isEmpty() || hasVariantMismatch(cleanTitle, song)) return@mapNotNull null
            if (targetDurationSec > 0L && candDur > 0L && abs(candDur - targetDurationSec) > 5L) return@mapNotNull null

            val tSim = TitleMatcher.similarity(cleanTitle, cleanTrackTitle(song, primaryArtists))
            if (tSim < 0.65) return@mapNotNull null
            val aSim = if (cleanArtist.isBlank() || primaryArtists.isBlank()) 0.5 else TitleMatcher.similarity(cleanArtist, primaryArtists)
            if (cleanArtist.isNotBlank() && aSim < 0.45) return@mapNotNull null
            id to (tSim * 0.68 + aSim * 0.32)
        }.sortedByDescending { it.second }.map { it.first }.take(3)
    }

    fun parseSongDetail320(
        rawJson: String,
        songId: String,
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Long = 0L,
    ): ResolvedAudioStream? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val o = (root[songId] as? JsonObject)
            ?: ((root["songs"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?: return null

        val has320 = o["320kbps"]?.jsonPrimitive?.contentOrNull?.equals("true", ignoreCase = true) == true ||
            o["320kbps"]?.jsonPrimitive?.booleanOrNull == true
        if (!has320) return null

        val songTitle = o["song"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val artists = o["primary_artists"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: o["singers"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val candDur = o["duration"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val cleanTitle = cleanTrackTitle(targetTitle, targetArtist)
        val cleanArtist = cleanTrackArtist(targetArtist)

        if (songTitle.isEmpty() || hasVariantMismatch(cleanTitle, songTitle)) return null
        if (targetDurationSec > 0L && candDur > 0L && abs(candDur - targetDurationSec) > 5L) return null
        if (TitleMatcher.similarity(cleanTitle, cleanTrackTitle(songTitle, artists)) < 0.68) return null
        if (cleanArtist.isNotBlank() && artists.isNotBlank() && TitleMatcher.similarity(cleanArtist, artists) < 0.48) return null

        val encUrl = o["encrypted_media_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val decrypted = decryptMediaUrl(encUrl)
        val url320 = to320KbpsUrl(decrypted)
        if (!url320.startsWith("http")) return null

        return ResolvedAudioStream(
            url = url320,
            codec = "AAC",
            bitrateKbps = 320,
            mimeType = "audio/mp4",
            sourceLabel = "KAIRO AUDIO · SAAVN 320K",
            sampleRateHz = 44_100,
        )
    }
}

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
    /**
     * Hosts HiFi públicos usados sem Add-on configurado. Vazio desde dez/2026: o Monochrome
     * (`tracks.monochrome.st`) passou a exigir sessão (`401 SESSION_REQUIRED`) para tocar e só
     * atrasava o início das faixas. Para HiFi, configure um Add-on/servidor nos Ajustes.
     */
    val DEFAULT_PUBLIC_HIFI_HOSTS: List<String> = emptyList()

    fun isSubsonicEndpoint(endpoint: String): Boolean {
        val lower = endpoint.trim().lowercase()
        return lower.contains("/rest") || lower.contains("u=")
    }

    /** Verifies whether the downloaded prefix starts with the binary `fLaC` magic header. */
    fun isFlacSignature(prefix: ByteArray): Boolean =
        prefix.size >= 4 &&
            prefix[0] == 0x66.toByte() &&
            prefix[1] == 0x4C.toByte() &&
            prefix[2] == 0x61.toByte() &&
            prefix[3] == 0x43.toByte()

    /** Parses an Opentune/BitChord add-on `/manifest.json`. */
    fun parseAddonManifest(rawJson: String): AddonManifestInfo? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { id }
        val resources = (obj["resources"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.lowercase() }
            .orEmpty()
        if (resources.isNotEmpty() && !resources.contains("stream")) return null
        val checkValidLossless = obj["checkValidLossless"]?.jsonPrimitive?.let { p ->
            p.booleanOrNull ?: (p.intOrNull == 1)
        } ?: false

        val defaults = LinkedHashMap<String, String>()
        (obj["settings"] as? JsonArray)?.forEach { sEl ->
            val sObj = sEl as? JsonObject ?: return@forEach
            val key = sObj["key"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            if (key == "quality") {
                val options = (sObj["options"] as? JsonArray)?.mapNotNull {
                    (it as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull
                }.orEmpty()
                val preferred = options.firstOrNull { it.contains("hi", true) || it.equals("best", true) }
                    ?: options.firstOrNull { it.contains("lossless", true) || it.contains("flac", true) }
                    ?: sObj["default"]?.jsonPrimitive?.contentOrNull
                if (!preferred.isNullOrBlank()) defaults[key] = preferred
            } else {
                sObj["default"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { defaults[key] = it }
            }
        }
        return AddonManifestInfo(
            id = id,
            name = name,
            checkValidLossless = checkValidLossless,
            hasSearch = resources.isEmpty() || resources.contains("search"),
            hasStream = resources.isEmpty() || resources.contains("stream"),
            defaultParams = defaults,
        )
    }

    fun buildAddonSearchUrl(
        base: String,
        query: String,
        manifest: AddonManifestInfo,
        isrc: String? = null,
    ): String {
        val cleanBase = base.trim().trimEnd('/').substringBefore('?')
        val params = LinkedHashMap(manifest.defaultParams)
        params["q"] = query
        if (!isrc.isNullOrBlank()) params["isrc"] = isrc
        val qs = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$cleanBase/search?$qs"
    }

    fun buildAddonStreamUrl(base: String, trackId: String, manifest: AddonManifestInfo): String {
        val cleanBase = base.trim().trimEnd('/').substringBefore('?')
        val encId = URLEncoder.encode(trackId, "UTF-8").replace("+", "%20")
        val qs = manifest.defaultParams.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return if (qs.isBlank()) "$cleanBase/stream/$encId" else "$cleanBase/stream/$encId?$qs"
    }

    fun parseAddonStreamJson(rawJson: String): TidalDecodedManifest.DirectAudioUrl? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val target = (root["data"] as? JsonObject) ?: root
        val streamUrl = target["url"]?.jsonPrimitive?.contentOrNull
            ?: target["streamUrl"]?.jsonPrimitive?.contentOrNull
            ?: target["OriginalTrackUrl"]?.jsonPrimitive?.contentOrNull
            ?: return null
        if (!streamUrl.startsWith("http")) return null
        val mime = target["mimeType"]?.jsonPrimitive?.contentOrNull
            ?: target["contentType"]?.jsonPrimitive?.contentOrNull
            ?: if (streamUrl.contains(".flac", ignoreCase = true)) "audio/flac" else "audio/mp4"
        val bitDepth = target["bitDepth"]?.jsonPrimitive?.intOrNull ?: 16
        val sampleRate = target["sampleRate"]?.jsonPrimitive?.intOrNull ?: 44_100
        val qualityStr = target["audioQuality"]?.jsonPrimitive?.contentOrNull
            ?: target["format"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val isFlac = mime.contains("flac", ignoreCase = true) || qualityStr.contains("flac", ignoreCase = true) ||
            qualityStr.contains("lossless", ignoreCase = true)
        val codec = when {
            isFlac && bitDepth >= 24 -> "FLAC 24B"
            isFlac -> "FLAC"
            mime.contains("opus", ignoreCase = true) -> "OPUS"
            else -> "AAC"
        }
        val bitrate = target["bitrateKbps"]?.jsonPrimitive?.intOrNull
            ?: target["bitRate"]?.jsonPrimitive?.intOrNull
            ?: when {
                isFlac && bitDepth >= 24 && sampleRate >= 96_000 -> 2304
                isFlac -> 1411
                else -> 320
            }
        return TidalDecodedManifest.DirectAudioUrl(
            url = streamUrl,
            mimeType = mime,
            codec = codec,
            bitrateKbps = bitrate,
        )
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
            val dur = normalizeDurationSec(o["duration"]?.jsonPrimitive?.longOrNull ?: 0L)
            HifiTrackMatch(id = id, title = title, artist = artist, suffix = quality, bitRateKbps = br, directStreamUrl = direct, durationSec = dur)
        }
    }

    /**
     * Alguns servidores (ex.: Monochrome/Tidal) devolvem `duration` em milissegundos.
     * Nenhuma faixa passa de 10 h, então valores acima disso são tratados como ms.
     */
    fun normalizeDurationSec(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw > MAX_TRACK_SECONDS -> raw / 1000L
        else -> raw
    }

    private const val MAX_TRACK_SECONDS = 36_000L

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

    fun pickBestMatch(
        targetTitle: String,
        targetArtist: String,
        candidates: List<HifiTrackMatch>,
        targetDurationSec: Long = 0L,
    ): HifiTrackMatch? {
        if (candidates.isEmpty()) return null
        val scored = candidates.mapNotNull { c ->
            if (targetDurationSec > 0L && c.durationSec > 0L && abs(c.durationSec - targetDurationSec) > 12L) {
                return@mapNotNull null
            }
            val titleSim = TitleMatcher.similarity(targetTitle, c.title)
            val artistSim = if (targetArtist.isBlank() || c.artist.isBlank()) {
                0.5
            } else {
                TitleMatcher.similarity(targetArtist, c.artist)
            }
            val durBonus = if (targetDurationSec > 0L && c.durationSec > 0L && abs(c.durationSec - targetDurationSec) <= 3L) 0.1 else 0.0
            val score = titleSim * 0.72 + artistSim * 0.28 + durBonus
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
    private val tidal: TidalAuthManager? = null,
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
            ?: HifiMusicHelper.DEFAULT_PUBLIC_HIFI_HOSTS.firstOrNull()
            ?: return HifiDiagnosticResult(
                ok = false,
                endpointLabel = "Nenhum servidor",
                message = "Nenhum servidor HiFi público disponível. Configure um Add-on HiFi (Opentune/BitChord, OpenSubsonic ou hifi-api) neste campo.",
            )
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
        val addonManifest = runCatching {
            val mRaw = http.getJsonDirect("$base/manifest.json", timeoutMs = 3_000L)
            HifiMusicHelper.parseAddonManifest(mRaw)
        }.getOrNull()
        if (addonManifest != null) {
            val res = runCatching {
                resolveViaAddonManifest(
                    base = base,
                    manifest = addonManifest,
                    trackTitle = "Blinding Lights",
                    trackArtist = "The Weeknd",
                    durationSec = 200L,
                    isrc = null,
                    timeoutMs = 5_000L,
                )
            }.getOrNull()
            val totalMs = System.currentTimeMillis() - startMs
            return if (res != null) {
                HifiDiagnosticResult(
                    ok = true,
                    endpointLabel = addonManifest.name,
                    codec = res.codecBadge,
                    latencyMs = totalMs,
                    message = "Add-on ${addonManifest.name} OK · ${res.codecBadge} (${totalMs} ms)",
                )
            } else {
                HifiDiagnosticResult(
                    ok = false,
                    endpointLabel = addonManifest.name,
                    latencyMs = totalMs,
                    message = "Add-on ${addonManifest.name} detectado, mas /stream falhou (${totalMs} ms).",
                )
            }
        }

        val encQ = URLEncoder.encode("Daft Punk", "UTF-8")
        var searchRaw: String? = null
        for (searchUrl in HifiMusicHelper.buildSearchUrls(base, encQ)) {
            searchRaw = runCatching { http.getJsonDirect(searchUrl, timeoutMs = 4_500L) }.getOrNull()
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
        val raw = http.getJsonDirect("$baseUrl/search?q=$enc", timeoutMs = 1_800L)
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
        durationSec: Long = 0L,
        jiosaavn320Enabled: Boolean = true,
    ): ResolvedAudioStream? {
        val epKey = customMusicEndpoint.trim().lowercase()
        val ytEpKey = customYtEndpoint.trim().lowercase()
        val streamCacheKey = "audio:stream:v1:$trackId:${quality.name}:$preferSingleFileBts:$jiosaavn320Enabled:$epKey:$ytEpKey"
        http.cache.get<ResolvedAudioStream>(streamCacheKey)?.let { return it }

        val resolved = resolveAudioStreamUncached(
            trackId = trackId,
            customMusicEndpoint = customMusicEndpoint,
            customYtEndpoint = customYtEndpoint,
            quality = quality,
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            preferSingleFileBts = preferSingleFileBts,
            durationSec = durationSec,
            jiosaavn320Enabled = jiosaavn320Enabled,
        )
        if (resolved != null) {
            val ttl = if (
                resolved.sourceLabel == SoundCloudFallback.SOURCE_LABEL ||
                resolved.sourceLabel.startsWith(TidalDirectHelper.SOURCE_LABEL)
            ) {
                SoundCloudFallback.STREAM_CACHE_MS
            } else {
                15 * 60_000L
            }
            http.cache.put(streamCacheKey, resolved, ttl)
        }
        return resolved
    }

    private suspend fun resolveAudioStreamUncached(
        trackId: String,
        customMusicEndpoint: String,
        customYtEndpoint: String,
        quality: AudioQuality,
        trackTitle: String,
        trackArtist: String,
        preferSingleFileBts: Boolean,
        durationSec: Long,
        jiosaavn320Enabled: Boolean,
    ): ResolvedAudioStream? = coroutineScope {
        val cleanTitle = if (trackTitle.isNotBlank()) JioSaavnHelper.cleanTrackTitle(trackTitle, trackArtist) else ""
        val cleanArtist = if (trackArtist.isNotBlank()) JioSaavnHelper.cleanTrackArtist(trackArtist) else ""
        val needsSaavn = jiosaavn320Enabled &&
            (quality == AudioQuality.HIFI || quality == AudioQuality.HIGH) &&
            cleanTitle.isNotBlank()
        val needsHifi = quality == AudioQuality.HIFI && cleanTitle.isNotBlank()

        // Start YouTube InnerTube resolution speculatively in parallel so fallback does not wait sequentially
        val ytQuality = if (quality == AudioQuality.HIFI) AudioQuality.HIGH else quality
        val ytDeferred = async {
            runCatching { youtube.resolveAudioStream(trackId, customYtEndpoint, ytQuality) }.getOrNull()
        }

        val deezerMeta = if (cleanTitle.isNotBlank() && (needsHifi || needsSaavn)) {
            withTimeoutOrNull(750L) {
                runCatching { fetchDeezerMeta(cleanTitle, cleanArtist, durationSec) }.getOrNull()
            }
        } else {
            val cachedKey = "dz:meta:${cleanTitle.lowercase()}:${cleanArtist.lowercase()}:$durationSec"
            if (cleanTitle.isNotBlank()) http.cache.get<DeezerTrackMeta>(cachedKey) else null
        }
        val matchTitle = deezerMeta?.title?.ifBlank { cleanTitle } ?: cleanTitle
        val matchArtist = deezerMeta?.artist?.ifBlank { cleanArtist } ?: cleanArtist
        val matchDuration = deezerMeta?.durationSec?.takeIf { it > 0L } ?: durationSec

        val hasCustomMusic = isUsableCustomEndpoint(customMusicEndpoint)
        // Speculatively start JioSaavn alongside public HiFi race to cut fallback waterfall latency
        val saavnDeferred = if (needsSaavn && !hasCustomMusic && matchTitle.isNotBlank()) {
            async {
                runCatching {
                    resolveViaJioSaavn320(matchTitle, matchArtist, matchDuration)
                }.getOrNull()
            }
        } else {
            null
        }

        // 1. HiFi automático (Add-on Opentune/BitChord, OpenSubsonic, hifi-api ou fallback público em paralelo)
        var hifiFallbackNote: String? = null
        if (quality == AudioQuality.HIFI && matchTitle.isNotBlank()) {
            if (hasCustomMusic) {
                val hifi = runCatching {
                    resolveViaHifiServer(
                        endpoint = customMusicEndpoint,
                        trackTitle = matchTitle,
                        trackArtist = matchArtist,
                        preferSingleFileBts = preferSingleFileBts,
                        durationSec = matchDuration,
                        isrc = deezerMeta?.isrc,
                        timeoutMs = 3_500L,
                    )
                }.getOrNull()
                if (hifi != null) {
                    saavnDeferred?.cancel()
                    ytDeferred.cancel()
                    return@coroutineScope hifi.copy(isrc = deezerMeta?.isrc)
                }
                hifiFallbackNote = "Add-on HiFi sem match/offline · Fallback"
            } else {
                val now = System.currentTimeMillis()
                val activeHosts = HifiMusicHelper.DEFAULT_PUBLIC_HIFI_HOSTS.filter { host ->
                    now >= (publicHifiCooldownUntilMs[host] ?: 0L)
                }
                val hifi = if (activeHosts.isNotEmpty()) {
                    withTimeoutOrNull(2_400L) {
                        coroutineScope {
                            val channel = Channel<ResolvedAudioStream?>(activeHosts.size)
                            val jobs = activeHosts.map { publicHost ->
                                launch {
                                    val res = try {
                                        resolveViaHifiServer(
                                            endpoint = publicHost,
                                            trackTitle = matchTitle,
                                            trackArtist = matchArtist,
                                            preferSingleFileBts = preferSingleFileBts,
                                            durationSec = matchDuration,
                                            isrc = deezerMeta?.isrc,
                                            timeoutMs = 2_200L,
                                        )
                                    } catch (c: CancellationException) {
                                        // Outro host venceu a corrida ou o tempo acabou: não é falha deste host.
                                        throw c
                                    } catch (e: Exception) {
                                        null
                                    }
                                    if (res == null) {
                                        publicHifiCooldownUntilMs[publicHost] = now + PUBLIC_HIFI_COOLDOWN_MS
                                    }
                                    channel.trySend(res)
                                }
                            }
                            var winner: ResolvedAudioStream? = null
                            for (i in activeHosts.indices) {
                                val candidate = channel.receive()
                                if (candidate != null) {
                                    winner = candidate
                                    break
                                }
                            }
                            jobs.forEach { it.cancel() }
                            channel.close()
                            winner
                        }
                    }
                } else {
                    null
                }
                if (hifi != null) {
                    saavnDeferred?.cancel()
                    ytDeferred.cancel()
                    return@coroutineScope hifi.copy(isrc = deezerMeta?.isrc)
                }
                hifiFallbackNote = "Sem servidor HiFi · Configure um Add-on nos Ajustes"
            }
        }

        // 2. Optional 320 kbps AAC upgrade via JioSaavn direto (strict title + artist + duration match)
        if (needsSaavn && matchTitle.isNotBlank()) {
            val saavn = saavnDeferred?.await() ?: runCatching {
                resolveViaJioSaavn320(matchTitle, matchArtist, matchDuration)
            }.getOrNull()
            if (saavn != null) {
                ytDeferred.cancel()
                return@coroutineScope saavn.copy(
                    isrc = deezerMeta?.isrc,
                    hifiFallbackNote = if (quality == AudioQuality.HIFI && hifiFallbackNote != null) {
                        "HiFi indisponível · Usando Saavn 320k"
                    } else null,
                )
            }
        } else {
            saavnDeferred?.cancel()
        }

        // 3. Optional self-hosted Metrolist/Vivi/FastAPI track endpoint
        if (hasCustomMusic && !HifiMusicHelper.isSubsonicEndpoint(customMusicEndpoint)) {
            val base = customMusicEndpoint.trim().trimEnd('/').substringBefore('?')
            val customUrl = runCatching {
                val raw = http.getJsonDirect("$base/stream/$trackId", timeoutMs = 1_800L)
                val obj = KairoJson.parseToJsonElement(raw).jsonObject
                obj["streamUrl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["audioUrl"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (!customUrl.isNullOrBlank()) {
                ytDeferred.cancel()
                return@coroutineScope ResolvedAudioStream(
                    url = customUrl,
                    codec = "CUSTOM",
                    bitrateKbps = 0,
                    sourceLabel = "KAIRO AUDIO · SERVER",
                    isrc = deezerMeta?.isrc,
                )
            }
        }

        val ytStream = ytDeferred.await()
        if (ytStream == null) {
            val reserve = resolveViaSoundCloud(matchTitle, matchArtist, matchDuration)
                ?.copy(isrc = deezerMeta?.isrc)
            if (reserve != null) return@coroutineScope reserve
            // RESERVA FINAL (fallback only): TIDAL direto, só com a conta do usuário conectada nos Ajustes.
            val tidalReserve = tidal?.let {
                TidalDirectHelper.resolvePlaybackStream(
                    auth = it,
                    http = http,
                    title = matchTitle,
                    artist = matchArtist,
                    durationSec = matchDuration,
                    preferLossless = quality == AudioQuality.HIFI,
                )
            }?.copy(isrc = deezerMeta?.isrc)
            if (tidalReserve != null) return@coroutineScope tidalReserve
            return@coroutineScope null
        }
        if (hifiFallbackNote != null) {
            ytStream.copy(
                sourceLabel = "KAIRO AUDIO · YT FALLBACK",
                hifiFallbackNote = hifiFallbackNote,
                isrc = deezerMeta?.isrc,
            )
        } else {
            ytStream.copy(isrc = deezerMeta?.isrc)
        }
    }

    private suspend fun fetchDeezerMeta(
        title: String,
        artist: String,
        durationSec: Long,
    ): DeezerTrackMeta? {
        val cacheKey = "dz:meta:${title.lowercase()}:${artist.lowercase()}:$durationSec"
        return http.cached(cacheKey, 24 * 60 * 60_000L) {
            withTimeoutOrNull(1_800L) {
                val q = URLEncoder.encode("$title $artist".trim(), "UTF-8")
                val raw = http.getJsonDirect("https://api.deezer.com/search?q=$q&limit=5", timeoutMs = 1_500L)
                val best = DeezerMetaHelper.parseSearchBestMatch(raw, title, artist, durationSec)
                    ?: return@withTimeoutOrNull null
                if (!best.isrc.isNullOrBlank()) return@withTimeoutOrNull best
                val trackRaw = runCatching {
                    http.getJsonDirect("https://api.deezer.com/track/${best.id}", timeoutMs = 1_200L)
                }.getOrNull()
                val isrc = trackRaw?.let { DeezerMetaHelper.parseTrackIsrc(it) }
                best.copy(isrc = isrc)
            }
        }
    }

    private suspend fun resolveViaJioSaavn320(
        title: String,
        artist: String,
        durationSec: Long,
    ): ResolvedAudioStream? {
        val cacheKey = "saavn:320:${title.lowercase()}:${artist.lowercase()}:$durationSec"
        http.cache.get<ResolvedAudioStream>(cacheKey)?.let { return it }
        val resolved = withTimeoutOrNull(2_800L) {
            val q = URLEncoder.encode("$title $artist".trim(), "UTF-8")
            val searchRaw = http.getTextDirect(
                "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&cc=in&includeMetaTags=1&q=$q",
                timeoutMs = 1_800L,
            )
            val candIds = JioSaavnHelper.parseSearchCandidateIds(searchRaw, title, artist, durationSec)
            for (sid in candIds) {
                val detailRaw = runCatching {
                    http.getTextDirect(
                        "https://www.jiosaavn.com/api.php?__call=song.getDetails&_format=json&_marker=0&cc=in&pids=$sid",
                        timeoutMs = 1_500L,
                    )
                }.getOrNull() ?: continue
                val stream = JioSaavnHelper.parseSongDetail320(detailRaw, sid, title, artist, durationSec) ?: continue
                if (probeHifiStreamReachable(stream.url, 1_800L, requireFlacHeader = false)) {
                    return@withTimeoutOrNull stream
                }
            }
            null
        }
        if (resolved != null) {
            http.cache.put(cacheKey, resolved, 15 * 60_000L)
        }
        return resolved
    }

    private suspend fun resolveViaHifiServer(
        endpoint: String,
        trackTitle: String,
        trackArtist: String,
        preferSingleFileBts: Boolean,
        durationSec: Long,
        isrc: String?,
        timeoutMs: Long,
    ): ResolvedAudioStream? {
        val cacheKey = "hifi:v2:${endpoint.trim().lowercase()}:${trackTitle.lowercase()}:${trackArtist.lowercase()}:$preferSingleFileBts"
        http.cache.get<ResolvedAudioStream>(cacheKey)?.let { return it }
        val resolved = fetchViaHifiServerUncached(endpoint, trackTitle, trackArtist, preferSingleFileBts, timeoutMs, durationSec, isrc)
        if (resolved != null) {
            http.cache.put(cacheKey, resolved, 15 * 60_000L)
        }
        return resolved
    }

    private suspend fun resolveViaAddonManifest(
        base: String,
        manifest: AddonManifestInfo,
        trackTitle: String,
        trackArtist: String,
        durationSec: Long,
        isrc: String?,
        timeoutMs: Long,
    ): ResolvedAudioStream? {
        if (!manifest.hasSearch || !manifest.hasStream) return null
        val query = "$trackTitle $trackArtist".trim()
        val searchUrl = HifiMusicHelper.buildAddonSearchUrl(base, query, manifest, isrc)
        val raw = runCatching { http.getJsonDirect(searchUrl, timeoutMs = timeoutMs) }.getOrNull() ?: return null
        val songs = HifiMusicHelper.parseHifiRestSongs(raw)
        val best = HifiMusicHelper.pickBestMatch(trackTitle, trackArtist, songs, durationSec) ?: return null
        val streamUrl = HifiMusicHelper.buildAddonStreamUrl(base, best.id, manifest)
        val streamRaw = runCatching { http.getJsonDirect(streamUrl, timeoutMs = timeoutMs) }.getOrNull() ?: return null
        val decoded = HifiMusicHelper.parseAddonStreamJson(streamRaw) ?: return null
        val wantFlacCheck = manifest.checkValidLossless || decoded.codec.startsWith("FLAC")
        if (!probeHifiStreamReachable(decoded.url, timeoutMs, requireFlacHeader = wantFlacCheck)) return null
        return ResolvedAudioStream(
            url = decoded.url,
            codec = decoded.codec,
            bitrateKbps = decoded.bitrateKbps,
            mimeType = decoded.mimeType,
            sourceLabel = "KAIRO AUDIO · ADD-ON",
            sampleRateHz = if (decoded.bitrateKbps > 1500) 96_000 else 44_100,
        )
    }

    private suspend fun fetchViaHifiServerUncached(
        endpoint: String,
        trackTitle: String,
        trackArtist: String,
        preferSingleFileBts: Boolean,
        timeoutMs: Long,
        durationSec: Long = 0L,
        isrc: String? = null,
    ): ResolvedAudioStream? {
        val query = "$trackTitle $trackArtist".trim()
        if (query.isBlank()) return null

        if (HifiMusicHelper.isSubsonicEndpoint(endpoint)) {
            val searchUrl = HifiMusicHelper.buildSubsonicSearchUrl(endpoint, query)
            val raw = runCatching { http.getTextDirect(searchUrl, timeoutMs = timeoutMs) }.getOrNull() ?: return null
            val songs = HifiMusicHelper.parseSubsonicSongs(raw)
            val best = HifiMusicHelper.pickBestMatch(trackTitle, trackArtist, songs, durationSec) ?: return null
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
        val manifest = runCatching {
            val mKey = "hifi:manifest:$base"
            http.cached(mKey, 15 * 60_000L) {
                val mRaw = http.getTextDirect("$base/manifest.json", timeoutMs = 2_500L)
                HifiMusicHelper.parseAddonManifest(mRaw)
            }
        }.getOrNull()
        if (manifest != null) {
            return resolveViaAddonManifest(base, manifest, trackTitle, trackArtist, durationSec, isrc, timeoutMs)
        }

        val encQ = URLEncoder.encode(query, "UTF-8")
        var raw: String? = null
        for (searchUrl in HifiMusicHelper.buildSearchUrls(base, encQ)) {
            raw = runCatching { http.getTextDirect(searchUrl, timeoutMs = timeoutMs) }.getOrNull()
            if (!raw.isNullOrBlank()) break
        }
        if (raw.isNullOrBlank()) return null

        val songs = HifiMusicHelper.parseHifiRestSongs(raw)
        val best = HifiMusicHelper.pickBestMatch(trackTitle, trackArtist, songs, durationSec) ?: return null
        return resolveMatchedHifiTrack(base, best, preferSingleFileBts, timeoutMs)
    }

    private suspend fun probeHifiStreamReachable(
        url: String,
        timeoutMs: Long,
        requireFlacHeader: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val probeClient = http.directOkHttp.newBuilder()
            .connectTimeout(timeoutMs.coerceAtMost(4_500L), java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.coerceAtLeast(5_000L), java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        if (!requireFlacHeader) {
            val headOk = runCatching {
                val headReq = Request.Builder().url(url).head().build()
                probeClient.newCall(headReq).execute().use { res ->
                    res.isSuccessful || res.code == 206
                }
            }.getOrDefault(false)
            if (headOk) return@withContext true
        }

        runCatching {
            val rangeReq = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-15")
                .get()
                .build()
            probeClient.newCall(rangeReq).execute().use { res ->
                if (!res.isSuccessful && res.code != 206) return@use false
                if (!requireFlacHeader) return@use true
                val bytes = res.body?.byteStream()?.use { inp ->
                    val buf = ByteArray(16)
                    val n = inp.read(buf)
                    if (n > 0) buf.copyOf(n) else ByteArray(0)
                } ?: ByteArray(0)
                HifiMusicHelper.isFlacSignature(bytes)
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

    @Volatile
    private var soundCloudClientId: String? = null
    @Volatile
    private var soundCloudClientIdAtMs = 0L

    /** `client_id` público que o próprio site do SoundCloud embute no JS (renovado a cada 12 h ou ao expirar). */
    private suspend fun soundCloudClientId(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        soundCloudClientId?.takeIf { !forceRefresh && now - soundCloudClientIdAtMs < 12 * 60 * 60_000L }?.let { return it }
        val home = runCatching { http.getTextDirect("https://soundcloud.com/", timeoutMs = 4_000L) }.getOrNull() ?: return null
        // O client_id costuma estar nos últimos bundles.
        for (js in SoundCloudFallback.scriptUrls(home).asReversed().take(8)) {
            val body = runCatching { http.getTextDirect(js, timeoutMs = 4_000L) }.getOrNull() ?: continue
            val id = SoundCloudFallback.extractClientId(body) ?: continue
            soundCloudClientId = id
            soundCloudClientIdAtMs = now
            return id
        }
        return null
    }

    /** Última reserva de áudio: SoundCloud, com casamento estrito (ver [SoundCloudFallback]). */
    private suspend fun resolveViaSoundCloud(title: String, artist: String, durationSec: Long): ResolvedAudioStream? {
        if (title.isBlank() || durationSec <= 0L) return null
        return try {
            resolveViaSoundCloudOrThrow(title, artist, durationSec)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            KairoDiagnosticLog.record("MUSIC", "SoundCloud (reserva) falhou", e)
            null
        }
    }

    private suspend fun resolveViaSoundCloudOrThrow(title: String, artist: String, durationSec: Long): ResolvedAudioStream? {
        return withTimeoutOrNull(9_000L) {
            val q = URLEncoder.encode("$title $artist".trim(), "UTF-8").replace("+", "%20")
            var clientId = soundCloudClientId() ?: return@withTimeoutOrNull null
            val searchRaw = try {
                http.getTextDirect(SoundCloudFallback.searchUrl(clientId, q), timeoutMs = 4_000L)
            } catch (e: HttpException) {
                if (e.code != 401 && e.code != 403) throw e
                clientId = soundCloudClientId(forceRefresh = true) ?: return@withTimeoutOrNull null
                http.getTextDirect(SoundCloudFallback.searchUrl(clientId, q), timeoutMs = 4_000L)
            }
            val pick = SoundCloudFallback.pickBestTrack(searchRaw, title, artist, durationSec) ?: return@withTimeoutOrNull null
            val streamRaw = http.getTextDirect(SoundCloudFallback.streamRequestUrl(pick, clientId), timeoutMs = 4_000L)
            val url = SoundCloudFallback.parseStreamUrl(streamRaw) ?: return@withTimeoutOrNull null
            KairoDiagnosticLog.record("MUSIC", "Áudio via SoundCloud (reserva) · ${pick.codec} ${pick.bitrateKbps}k")
            ResolvedAudioStream(
                url = url,
                codec = pick.codec,
                bitrateKbps = pick.bitrateKbps,
                mimeType = pick.mimeType,
                sourceLabel = SoundCloudFallback.SOURCE_LABEL,
                hifiFallbackNote = "YouTube indisponível · usando SoundCloud",
            )
        }
    }

    /** Diagnóstico: a reserva do SoundCloud encontra uma faixa conhecida? */
    suspend fun probeSoundCloud(): Pair<Boolean, String> {
        val r = resolveViaSoundCloud("Bohemian Rhapsody", "Queen", 355L)
        return if (r != null) true to "Faixa completa encontrada · ${r.codec} ${r.bitrateKbps}k" else false to "Sem faixa completa ou API indisponível"
    }

    /** Diagnóstico: o catálogo da JioSaavn (2ª fonte de áudio no modo padrão) responde e encontra faixas? */
    suspend fun probeJioSaavn(): Pair<Boolean, String> {
        val raw = http.getTextDirect(
            "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&cc=in&includeMetaTags=1&q=bohemian%20rhapsody%20queen",
            timeoutMs = 6_000L,
        )
        val ids = JioSaavnHelper.parseSearchCandidateIds(raw, "Bohemian Rhapsody", "Queen")
        return if (ids.isEmpty()) false to "Busca sem resultados" else true to "Busca OK · ${ids.size} candidatos"
    }

    fun invalidateAudioCache(trackId: String) {
        http.cache.removeByPrefix("audio:stream:v1:$trackId:")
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
