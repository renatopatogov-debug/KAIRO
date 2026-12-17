package com.kairo.app.providers

import com.kairo.app.core.KairoJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.text.Normalizer
import kotlin.math.abs

/**
 * Reserva de áudio pelo SoundCloud (API pública `api-v2`, a mesma do site e do yt-dlp).
 *
 * Só entra quando YouTube, JioSaavn e servidores próprios falham. O casamento é estrito:
 * duração dentro de ±[DURATION_TOLERANCE_SEC] s, faixa completa (não prévia de 30 s),
 * título e artista parecidos e nada de remix/cover/sped up que o pedido não tenha.
 */
object SoundCloudFallback {
    const val API_BASE = "https://api-v2.soundcloud.com"
    const val SOURCE_LABEL = "KAIRO AUDIO · SOUNDCLOUD"
    const val DURATION_TOLERANCE_SEC = 6L

    /** URL assinada da playlist HLS vale ~5 min; os trechos, ~2 h. */
    const val STREAM_CACHE_MS = 4 * 60_000L

    data class Pick(
        val transcodingUrl: String,
        val trackAuthorization: String?,
        val mimeType: String,
        val isHls: Boolean,
        val bitrateKbps: Int,
        val codec: String,
        val title: String,
    )

    private val CLIENT_ID_REGEX = Regex("""client_id\s*[:=]\s*["']([A-Za-z0-9]{32})["']""")
    private val SCRIPT_URL_REGEX = Regex("""https://a-v2\.sndcdn\.com/assets/[^"'\s]+\.js""")
    private val BLOCKED_VARIANTS = listOf(
        "remix", "cover", "sped up", "speed up", "slowed", "reverb", "nightcore", "8d", "karaoke",
        "instrumental", "acoustic", "acustic", "piano", "lofi", "lo-fi", "mashup", "bootleg", "techno",
        "bass boost", "ao vivo", "live", "edit", "flip", "tiktok", "versao", "version",
    )

    fun scriptUrls(homeHtml: String): List<String> =
        SCRIPT_URL_REGEX.findAll(homeHtml).map { it.value }.distinct().toList()

    fun extractClientId(js: String): String? = CLIENT_ID_REGEX.find(js)?.groupValues?.get(1)

    fun searchUrl(clientId: String, encodedQuery: String): String =
        "$API_BASE/search/tracks?q=$encodedQuery&client_id=$clientId&limit=20"

    fun streamRequestUrl(pick: Pick, clientId: String): String {
        val sep = if (pick.transcodingUrl.contains('?')) '&' else '?'
        val auth = pick.trackAuthorization?.let { "&track_authorization=$it" }.orEmpty()
        return "${pick.transcodingUrl}${sep}client_id=$clientId$auth"
    }

    fun parseStreamUrl(rawJson: String): String? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        return root["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") }
    }

    /** Melhor faixa completa que corresponde ao pedido, ou null. Exige duração conhecida. */
    fun pickBestTrack(rawJson: String, title: String, artist: String, durationSec: Long): Pick? {
        if (durationSec <= 0L) return null
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val tracks = (root["collection"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
        val wantTitle = normalize(JioSaavnHelper.cleanTrackTitle(title, artist))
        val wantArtist = normalize(JioSaavnHelper.cleanTrackArtist(artist))
        if (wantTitle.isEmpty()) return null

        return tracks.mapNotNull { t ->
            val policy = t["policy"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (policy != "ALLOW" && policy != "MONETIZE") return@mapNotNull null
            if (t["streamable"]?.jsonPrimitive?.booleanOrNull == false) return@mapNotNull null
            val durMs = t["duration"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val fullMs = t["full_duration"]?.jsonPrimitive?.longOrNull ?: durMs
            if (abs(fullMs - durMs) > 2_000L) return@mapNotNull null // prévia cortada
            if (abs(durMs / 1000L - durationSec) > DURATION_TOLERANCE_SEC) return@mapNotNull null

            val rawTitle = t["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val candTitle = normalize(rawTitle)
            if (BLOCKED_VARIANTS.any { v -> candTitle.containsWord(v) && !wantTitle.containsWord(v) }) return@mapNotNull null
            val titleSim = if (candTitle.contains(wantTitle)) 1.0 else TitleMatcher.similarity(wantTitle, candTitle)
            if (titleSim < 0.6) return@mapNotNull null

            val user = (t["user"] as? JsonObject)?.get("username")?.jsonPrimitive?.contentOrNull.orEmpty()
            val pubArtist = (t["publisher_metadata"] as? JsonObject)?.get("artist")?.jsonPrimitive?.contentOrNull.orEmpty()
            val artistHay = normalize("$rawTitle $user $pubArtist")
            val artistOk = wantArtist.isEmpty() || artistHay.contains(wantArtist) ||
                wantArtist.split(' ').firstOrNull { it.length >= 3 }?.let { artistHay.containsWord(it) } == true
            if (!artistOk) return@mapNotNull null

            val pick = bestTranscoding(t, rawTitle) ?: return@mapNotNull null
            val score = titleSim + (if (normalize(pubArtist).contains(wantArtist) && wantArtist.isNotEmpty()) 0.2 else 0.0) +
                pick.bitrateKbps / 10_000.0
            pick to score
        }.maxByOrNull { it.second }?.first
    }

    /** Preferência: HLS AAC 160k → MP3 progressivo 128k → HLS AAC 96k. Opus/ogg fica de fora. */
    private fun bestTranscoding(track: JsonObject, title: String): Pick? {
        val trAuth = track["track_authorization"]?.jsonPrimitive?.contentOrNull
        val transcodings = ((track["media"] as? JsonObject)?.get("transcodings") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }.orEmpty()
        return transcodings.mapNotNull { tc ->
            if (tc["snipped"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val url = tc["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val format = tc["format"] as? JsonObject ?: return@mapNotNull null
            val protocol = format["protocol"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val mime = format["mime_type"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
            val preset = tc["preset"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
            val (rank, pick) = when {
                protocol == "hls" && mime.contains("mp4a") && preset.contains("160") ->
                    3 to Pick(url, trAuth, "application/x-mpegURL", true, 160, "AAC", title)
                protocol == "progressive" && mime.contains("mpeg") ->
                    2 to Pick(url, trAuth, "audio/mpeg", false, 128, "MP3", title)
                protocol == "hls" && mime.contains("mp4a") ->
                    1 to Pick(url, trAuth, "application/x-mpegURL", true, 96, "AAC", title)
                else -> return@mapNotNull null
            }
            rank to pick
        }.maxByOrNull { it.first }?.second
    }

    private fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
            .replace(Regex("""[^a-z0-9 ]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun String.containsWord(word: String): Boolean =
        Regex("""(^| )${Regex.escape(word)}( |$)""").containsMatchIn(this)
}
