package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.VideoStreamCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.Request
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer

data class AnimeCategory(
    val id: String,
    val name: String,
    val slug: String,
    val count: Int,
)

data class AnimeDetailData(
    val anime: AnimeItem,
    val seasons: List<AnimeSeason>,
    val episodes: List<AnimeEpisode>,
    val recommendations: List<AnimeItem> = emptyList(),
    val selectedSeasonTid: Int? = null,
)

object AnimeCoverHelper {
    /**
     * Otakulogia occasionally returns bare directory URLs like `https://stg.gigaclass.top/images/`
     * (HTTP 403). Rejecting non-file directory paths restores AniList/TVMaze cover fallbacks.
     */
    fun sanitizePosterUrl(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        val withoutQuery = clean.substringBefore('?').substringBefore('#')
        if (withoutQuery.endsWith("/")) return null
        val lower = withoutQuery.lowercase()
        val lastSegment = withoutQuery.substringAfterLast('/')
        if (lastSegment.isBlank() || lastSegment.equals("images", ignoreCase = true) || !lastSegment.contains('.')) {
            if (!lower.contains("googleusercontent") && !lower.contains("anilist") && !lower.contains("tmdb")) {
                return null
            }
        }
        return clean
    }

    fun parseTvMazeCoverJson(rawJson: String, targetTitle: String): String? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty() || TitleMatcher.similarity(targetTitle, name) < 0.50) return null
        val img = obj["image"] as? JsonObject ?: return null
        val url = img["medium"]?.jsonPrimitive?.contentOrNull
            ?: img["original"]?.jsonPrimitive?.contentOrNull
            ?: return null
        return url.replace("^http://".toRegex(RegexOption.IGNORE_CASE), "https://")
    }
}

object AnimeFallbackParsers {
    private val VIDEO_CONFIG_REGEX = Regex("""var\s+VIDEO_CONFIG\s*=\s*(\{.*?\});""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val FdrFJe_REGEX = Regex("\"FdrFJe\"\\s*:\\s*\"([^\"]+)\"")
    private val Cfb2h_REGEX = Regex("\"cfb2h\"\\s*:\\s*\"([^\"]+)\"")
    private val BLOGGER_TOKEN_REGEX = Regex("""[?&]token=([^&]+)""")

    private val AD_CARD_REGEX = Regex(
        """<div\b[^>]*class=["'][^"']*\bitemA\b[^"']*["'][^>]*>.*?<a\b[^>]*href=["']([^"']*/anime/a/[^"']+)["'][^>]*?(?:title|alt)=["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val AD_EP_REGEX = Regex(
        """<div\b[^>]*class=["'][^"']*\bitem_ep\b[^"']*["'][^>]*>.*?<a\b[^>]*class=["'][^"']*b_flex[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val AD_TAB_REGEX = Regex(
        """<li\b[^>]*data-tab=["']([^"']+)["'][^>]*>(.*?)</li>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val IFRAME_SRC_REGEX = Regex("""<iframe\b[^>]*src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private val AOCC_ITEM_REGEX = Regex(
        """<article\b[^>]*class=["'][^"']*(?:\bitem\b|\bw_item_b\b)[^"']*["'][^>]*>(.*?)</article>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val AOCC_EP_REGEX = Regex(
        """<li>\s*<div\b[^>]*class=["'][^"']*numerando[^"']*["'][^>]*>(.*?)</div>.*?<a\b[^>]*href=["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val NINE_QUALITIES_REGEX = Regex("""var\s+qualities\s*=\s*(\[.*?\]);""", RegexOption.DOT_MATCHES_ALL)
    private val NINE_IFRAME_REGEX = Regex("""https?://[^"'\s<>]+/v/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)

    private fun itagQualityLabel(url: String): String {
        val itag = Regex("""itag=(\d+)""").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: return "MP4"
        return when (itag) {
            37 -> "1080p"
            22 -> "720p"
            18 -> "360p"
            7 -> "240p"
            else -> "MP4"
        }
    }

    private fun bloggerHeaders(): Map<String, String> = mapOf(
        "Referer" to "https://www.blogger.com/",
        "User-Agent" to KairoHttpClient.BROWSER_UA,
    )

    fun parseBloggerVideoConfig(html: String, provider: String, labelPrefix: String): List<VideoStreamCandidate> {
        val rawJson = VIDEO_CONFIG_REGEX.find(html)?.groupValues?.get(1) ?: return emptyList()
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val streams = obj["streams"] as? JsonArray ?: return emptyList()
        val out = mutableListOf<VideoStreamCandidate>()
        for (el in streams) {
            val url = (el as? JsonObject)?.get("play_url")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (url.startsWith("http")) {
                val q = itagQualityLabel(url)
                out += VideoStreamCandidate(
                    label = "$labelPrefix · $q MP4",
                    provider = provider,
                    url = url,
                    headers = bloggerHeaders(),
                    isHls = false,
                )
            }
        }
        return out.sortedByDescending { if (it.label.contains("1080")) 1080 else if (it.label.contains("720")) 720 else 360 }
    }

    fun parseBloggerBatchexecuteParams(html: String, bloggerUrl: String): Triple<String, String, String>? {
        val token = BLOGGER_TOKEN_REGEX.find(bloggerUrl)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: return null
        val sid = FdrFJe_REGEX.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: return null
        val bl = Cfb2h_REGEX.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: return null
        return Triple(token, sid, bl)
    }

    fun parseBloggerRpcStreams(rpcBody: String, provider: String, labelPrefix: String): List<VideoStreamCandidate> {
        val out = mutableListOf<VideoStreamCandidate>()
        val seen = HashSet<String>()
        val parts = Regex("""\\+/""").replace(rpcBody, "/").split("https://")
        for (i in 1 until parts.size) {
            val endIdx = parts[i].indexOf('"')
            val rawSlice = if (endIdx > 0) parts[i].substring(0, endIdx) else continue
            val clean = ("https://$rawSlice")
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("u0026", "&")
                .replace("u003d", "=")
                .replace("\\", "")
            if (clean.contains("googlevideo.com") && clean.contains("itag=") && seen.add(clean)) {
                val q = itagQualityLabel(clean)
                if (q == "1080p" || q == "720p" || q == "360p") {
                    out += VideoStreamCandidate(
                        label = "$labelPrefix · $q MP4",
                        provider = provider,
                        url = clean,
                        headers = bloggerHeaders(),
                        isHls = false,
                    )
                }
            }
        }
        return out.sortedByDescending { if (it.label.contains("1080")) 1080 else if (it.label.contains("720")) 720 else 360 }
    }

    fun parseAnimesDigitalSearch(html: String): List<Triple<String, String, Boolean>> {
        val cleanNoise = Regex("""(Assistir | Dublado Online em HD| Legendado Online em HD| Online em HD)""", RegexOption.IGNORE_CASE)
        return AD_CARD_REGEX.findAll(html).mapNotNull { m ->
            val url = m.groupValues[1].trim()
            val rawTitle = m.groupValues[2].trim()
            if (url.isEmpty() || rawTitle.isEmpty()) return@mapNotNull null
            val isDub = rawTitle.contains("dublado", ignoreCase = true)
            Triple(url, rawTitle.replace(cleanNoise, "").trim(), isDub)
        }.toList()
    }

    fun parseAnimesDigitalEpisodes(html: String): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        AD_EP_REGEX.findAll(html).forEach { m ->
            val url = m.groupValues[1].trim()
            val inner = m.groupValues[2].replace(Regex("""<[^>]+>"""), " ").trim()
            val epNum = Regex("""Epis[óo]dio\s*0*(\d+)""", RegexOption.IGNORE_CASE)
                .find(inner)?.groupValues?.get(1)?.toIntOrNull()
            if (epNum != null && !out.containsKey(epNum)) out[epNum] = url
        }
        return out
    }

    fun parseAnimesDigitalIframes(html: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val tabs = AD_TAB_REGEX.findAll(html).toList()
        if (tabs.isNotEmpty()) {
            for (t in tabs) {
                val tabId = t.groupValues[1].trim().removePrefix("#")
                val label = t.groupValues[2].replace(Regex("""<[^>]+>"""), "").trim().ifBlank { "HD" }
                val block = html.substringAfter("id=\"$tabId\"", missingDelimiterValue = "")
                    .ifBlank { html.substringAfter("id='$tabId'", missingDelimiterValue = "") }
                val src = IFRAME_SRC_REGEX.find(block.take(1500))?.groupValues?.get(1)
                if (!src.isNullOrBlank()) out += label to src
            }
        }
        if (out.isEmpty()) {
            IFRAME_SRC_REGEX.findAll(html).forEach { m ->
                val src = m.groupValues[1]
                if (!src.contains("ads.", ignoreCase = true)) out += "HD" to src
            }
        }
        return out
    }

    fun parseAnimesOnlineCcSearch(html: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (m in AOCC_ITEM_REGEX.findAll(html)) {
            val block = m.groupValues[1]
            val href = Regex("""<a\b[^>]*href=["']([^"']*/anime/[^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)?.trim() ?: continue
            val alt = Regex("""<img\b[^>]*alt=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1)?.trim()
            val h3 = Regex("""<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(block)?.groupValues?.get(1)?.replace(Regex("""<[^>]+>"""), "")?.trim()
            val title = (alt?.takeIf { it.isNotBlank() } ?: h3).orEmpty()
            if (title.isNotEmpty()) out += href to title
        }
        return out
    }

    fun parseAnimesOnlineCcEpisodes(html: String): Map<Int, String> {
        val listHtml = html.substringAfter("episodios", missingDelimiterValue = html)
        val out = LinkedHashMap<Int, String>()
        AOCC_EP_REGEX.findAll(listHtml).forEach { m ->
            val numText = m.groupValues[1].replace(Regex("""<[^>]+>"""), "").trim()
            val epNum = Regex("""(\d+)\s*$""").find(numText)?.groupValues?.get(1)?.toIntOrNull()
            val href = m.groupValues[2].trim()
            if (epNum != null && href.isNotEmpty() && !out.containsKey(epNum)) out[epNum] = href
        }
        return out
    }

    fun parseNineAnimeSearchJson(rawJson: String): List<Pair<String, String>> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["results"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val slug = o["slug"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            slug to title
        }
    }

    fun parseNineAnimeEpisodePath(html: String, epNumber: Int): String? {
        val exact = Regex("""href=["'](/watch/[^"']*-episode-0*$epNumber(?:[/?#][^"']*)?)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        if (exact != null) return exact
        return Regex("""href=["'](/watch/[^"']*-0*$epNumber)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
    }

    fun parseNineAnimeEmbedUrl(watchHtml: String): String? {
        val iframeSrc = IFRAME_SRC_REGEX.find(watchHtml)?.groupValues?.get(1)
        if (!iframeSrc.isNullOrBlank() && iframeSrc.contains("/v/")) return iframeSrc
        val vidMatch = NINE_IFRAME_REGEX.find(watchHtml)
        if (vidMatch != null) return vidMatch.value
        return Regex("""data-url=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(watchHtml)?.groupValues?.get(1)
    }

    fun parseNineAnimeQualities(embedHtml: String): List<Triple<String, String, String>> {
        val arrRaw = NINE_QUALITIES_REGEX.find(embedHtml)?.groupValues?.get(1) ?: return emptyList()
        val arr = runCatching { KairoJson.parseToJsonElement(arrRaw) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "HD" }
            val url = o["url"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val type = o["type"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() ?: "auto"
            Triple(name, url, type)
        }
    }
}

object AnimeEpisodeNumbering {
    private val EP_REGEX = Regex("(?:EP\\.?|EPIS[ÓO]DIO)\\s*0*(\\d{1,4})\\b", RegexOption.IGNORE_CASE)
    private val SHORT_E_REGEX = Regex("\\bE0*(\\d{1,4})\\b", RegexOption.IGNORE_CASE)
    private val SEASON_NUM_REGEX = Regex("(?:TEMPORADA|\\bT)\\s*0*(\\d{1,3})\\b", RegexOption.IGNORE_CASE)

    /**
     * Otakulogia frequentemente grava o total de episódios da temporada em `episodeNumber`
     * (ex.: todos os 12 episódios de T01 vêm com `episodeNumber = 12`). Extraímos o número
     * real do título (`T01 EP. 04`, `Episódio 3`) ou usamos o índice sequencial quando repetido.
     */
    fun extractEpisodeNumber(
        title: String?,
        rawNumber: Int?,
        fallbackIndex: Int,
        allRawSame: Boolean,
    ): Int {
        val text = title?.trim().orEmpty()
        if (text.isNotEmpty()) {
            EP_REGEX.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
                if (n > 0) return n
            }
            SHORT_E_REGEX.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
                if (n > 0) return n
            }
        }
        val raw = rawNumber ?: 0
        return if (allRawSame || raw <= 0) fallbackIndex else raw
    }

    fun sortSeasons(seasons: List<AnimeSeason>): List<AnimeSeason> {
        return seasons.sortedWith(
            compareBy<AnimeSeason>(
                { s -> SEASON_NUM_REGEX.find(s.name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 999 },
                { s -> if (s.audioType.equals("DUB", ignoreCase = true) || s.name.contains("Dublado", true)) 1 else 0 },
                { s -> s.name },
            ),
        )
    }
}

object SfhdParser {
    private val LARGE_INT_REGEX = Regex("\"([A-Za-z_]\\w*)\":\\s*(\\d{15,})\\b")
    private val ASS_TIME_REGEX = Regex("^(\\d+):(\\d{1,2}):(\\d{1,2})[.,](\\d{1,3})$")
    private val ASS_OVERRIDE_REGEX = Regex("\\{[^}]*\\}")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")

    /**
     * Preserva IDs de 15+ dígitos como Strings antes do JSON.parse.
     */
    fun quoteLargeIds(rawJson: String): String {
        return LARGE_INT_REGEX.replace(rawJson, "\"$1\":\"$2\"")
    }

    /**
     * Converte legendas ASS (formato anistream) para WebVTT.
     */
    fun assToVtt(ass: String): String? {
        fun toVttTime(t: String): String? {
            val m = ASS_TIME_REGEX.matchEntire(t.trim()) ?: return null
            val h = m.groupValues[1].toIntOrNull() ?: return null
            val min = m.groupValues[2].toIntOrNull() ?: return null
            val s = m.groupValues[3].toIntOrNull() ?: return null
            val cs = m.groupValues[4].padEnd(3, '0').toIntOrNull() ?: return null
            val totalMs = h * 3600_000L + min * 60_000L + s * 1000L + cs
            val hh = totalMs / 3600_000L
            val mm = (totalMs % 3600_000L) / 60_000L
            val ss = (totalMs % 60_000L) / 1000L
            val ms = totalMs % 1000L
            return "%02d:%02d:%02d.%03d".format(hh, mm, ss, ms)
        }

        val cues = ArrayList<String>()
        for (line in ass.lineSequence()) {
            if (!line.startsWith("Dialogue:")) continue
            val parts = line.removePrefix("Dialogue:").split(",", limit = 10)
            if (parts.size < 10) continue
            val start = toVttTime(parts[1]) ?: continue
            val end = toVttTime(parts[2]) ?: continue
            val text = parts[9]
                .let { ASS_OVERRIDE_REGEX.replace(it, "") }
                .replace("\\N", "\n", ignoreCase = true)
                .let { HTML_TAG_REGEX.replace(it, "") }
                .trim()
            if (text.isNotEmpty()) {
                cues.add("$start --> $end\n$text")
            }
        }
        if (cues.isEmpty()) return null
        return "WEBVTT\n\n" + cues.joinToString("\n\n") + "\n"
    }
}

object AnimesTvsHelper {
    const val API_BASE = "https://api.animestvs.org"
    const val SITE_ORIGIN = "https://animestvs.org"
    private val COMBINING = Regex("[\\p{InCombiningDiacriticalMarks}]")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val EP_NUM_REGEX = Regex("(\\d{1,4})")

    fun slugify(title: String): String {
        val nfd = Normalizer.normalize(title.trim(), Normalizer.Form.NFD)
        return COMBINING.replace(nfd, "")
            .lowercase()
            .let { NON_ALNUM.replace(it, "-") }
            .trim('-')
    }

    fun parseCatalog(rawJson: String, kind: String): List<AnimeItem> {
        val arr = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        val audioMix = if (kind.equals("dublados", ignoreCase = true)) "DUB" else "LEG"
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val title = o["titulo"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: o["title"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: return@mapNotNull null
            val slug = slugify(title)
            if (slug.isEmpty()) return@mapNotNull null
            AnimeItem(
                id = "atvs_${kind}_$slug",
                source = "animestvs",
                sfhdSeriesId = "$kind/$slug",
                title = title,
                year = o["ano"]?.jsonPrimitive?.intOrNull,
                synopsis = o["sinopse"]?.jsonPrimitive?.contentOrNull,
                posterUrl = AnimeCoverHelper.sanitizePosterUrl(o["imagem"]?.jsonPrimitive?.contentOrNull),
                audioMix = audioMix,
                genres = o["generos"]?.jsonPrimitive?.contentOrNull
                    ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
        }
    }

    fun parseEpisodes(rawJson: String, fallbackAudio: String?): List<AnimeEpisode> {
        val arr = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val videoUrl = (o["link_video"]?.jsonPrimitive?.contentOrNull
                ?: o["link"]?.jsonPrimitive?.contentOrNull)?.trim()?.takeIf { it.startsWith("http") }
                ?: return@mapIndexedNotNull null
            val epText = o["episodio"]?.jsonPrimitive?.contentOrNull?.trim()
            val num = epText?.let { EP_NUM_REGEX.findAll(it).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull() }
                ?: (idx + 1)
            val tipo = o["tipo"]?.jsonPrimitive?.contentOrNull ?: fallbackAudio
            val audio = if (tipo?.contains("dubl", ignoreCase = true) == true) "DUB" else "LEG"
            val idVal = o["id"]?.jsonPrimitive?.contentOrNull ?: "ep_$num"
            AnimeEpisode(
                id = "atvs_ep_$idVal",
                number = num,
                title = epText,
                thumbnailUrl = o["image"]?.jsonPrimitive?.contentOrNull,
                audioType = audio,
                videoUrl = videoUrl,
            )
        }.sortedBy { it.number }
    }
}

object AnimeFireHelper {
    const val API_BASE = "https://api.animefire.one"

    private fun extractAnimeTitle(titlesObj: JsonObject?): Pair<String?, String?> {
        if (titlesObj == null) return null to null
        val br = titlesObj["BR"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val en = titlesObj["EN"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val romaji = titlesObj["romaji"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return (br ?: en ?: romaji) to (en ?: romaji)
    }

    fun parseAudioMix(rawAudio: String?): String? {
        val a = rawAudio?.lowercase().orEmpty()
        val hasDub = a.contains("dublado")
        val hasLeg = a.contains("legendado")
        return when {
            hasDub && !hasLeg -> "DUB"
            hasLeg && !hasDub -> "LEG"
            hasDub && hasLeg -> "DUB/LEG"
            else -> null
        }
    }

    fun parseSearch(rawJson: String): List<AnimeItem> {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = root["data"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val (title, titleEn) = extractAnimeTitle(o["titles"] as? JsonObject)
            val cleanTitle = title ?: o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            AnimeItem(
                id = "af_$id",
                source = "animefire",
                sfhdSeriesId = id,
                title = cleanTitle,
                titleEn = titleEn,
                synopsis = o["synopsis"]?.jsonPrimitive?.contentOrNull,
                posterUrl = AnimeCoverHelper.sanitizePosterUrl(o["poster_src"]?.jsonPrimitive?.contentOrNull),
                audioMix = parseAudioMix(o["audio"]?.jsonPrimitive?.contentOrNull),
            )
        }
    }

    fun parseDetail(rawJson: String, fallbackItem: AnimeItem): AnimeDetailData {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
        val data = (root?.get("data") as? JsonObject) ?: root
            ?: return AnimeDetailData(fallbackItem, emptyList(), emptyList())
        val (title, titleEn) = extractAnimeTitle(data["titles"] as? JsonObject)
        val epsArr = data["episodes"] as? JsonArray ?: JsonArray(emptyList())
        val episodes = epsArr.mapIndexedNotNull { idx, el ->
            val e = el as? JsonObject ?: return@mapIndexedNotNull null
            val epId = e["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val num = e["number"]?.jsonPrimitive?.intOrNull ?: (idx + 1)
            AnimeEpisode(
                id = "afep_$epId",
                number = num,
                title = e["title"]?.jsonPrimitive?.contentOrNull,
                description = e["synopsis"]?.jsonPrimitive?.contentOrNull,
                thumbnailUrl = e["still_src"]?.jsonPrimitive?.contentOrNull,
                audioType = parseAudioMix(e["audio"]?.jsonPrimitive?.contentOrNull),
            )
        }.sortedBy { it.number }
        val updatedAnime = fallbackItem.copy(
            source = "animefire",
            title = title ?: fallbackItem.title,
            titleEn = titleEn ?: fallbackItem.titleEn,
            synopsis = data["synopsis"]?.jsonPrimitive?.contentOrNull ?: fallbackItem.synopsis,
            posterUrl = AnimeCoverHelper.sanitizePosterUrl(data["poster_src"]?.jsonPrimitive?.contentOrNull) ?: fallbackItem.posterUrl,
            audioMix = parseAudioMix(data["audio"]?.jsonPrimitive?.contentOrNull) ?: fallbackItem.audioMix,
        )
        return AnimeDetailData(
            anime = updatedAnime,
            seasons = emptyList(),
            episodes = episodes,
        )
    }

    fun parseEpisodeStreams(rawJson: String, preferredAudio: String? = null): List<VideoStreamCandidate> {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val data = (root["data"] as? JsonObject) ?: root
        val streamsArr = data["streams"] as? JsonArray ?: return emptyList()
        val candidates = streamsArr.mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val url = s["url"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
                ?: return@mapNotNull null
            val rawAudio = s["audio"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val isDub = rawAudio.contains("dubl", ignoreCase = true)
            val audioBadge = if (isDub) "DUB" else "LEG"
            val qLabel = (s["qualities"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "HLS"
            val isHls = url.contains(".m3u8", ignoreCase = true) || url.contains("akumast.net", ignoreCase = true)
            VideoStreamCandidate(
                label = "AnimeFire · $audioBadge $qLabel",
                provider = "animefire",
                url = url,
                isHls = isHls,
            )
        }
        val wantDub = preferredAudio.equals("DUB", ignoreCase = true)
        return if (wantDub) {
            candidates.sortedByDescending { it.label.contains("DUB") }
        } else {
            candidates.sortedByDescending { it.label.contains("LEG") }
        }
    }
}

class AnimeProvider(
    private val http: KairoHttpClient,
    val anilist: AniListClient = AniListClient(http),
    private val aniZip: AniZipClient = AniZipClient(http),
    val aniSkip: AniSkipClient = AniSkipClient(http),
    private val tomato: TomatoProvider? = null,
) {
    companion object {
        private const val OTAKULOGIA_API = "https://api.otakulogia.com/graphql"
        private const val SFHD_BASE = "https://animesfhd.net"

        private const val ANIME_FIELDS = """
            id
            upstreamCid
            name
            slug
            nameEn
            year
            status
            synopsis
            posterUrl
            audioMix
            hasNewEpisode
        """

        /** Restaura `sfhdSeriesId` a partir de `id` e `source` quando salvo sem metadado completo (favoritos/histórico). */
        fun restoreSeriesId(itemId: String, source: String?, explicitSeriesId: String? = null): String? {
            if (!explicitSeriesId.isNullOrBlank()) return explicitSeriesId
            return when {
                source == "sfhd" || itemId.startsWith("sfhd_") ->
                    itemId.removePrefix("sfhd_").takeIf { it.isNotBlank() }
                source == "animefire" || itemId.startsWith("af_") ->
                    itemId.removePrefix("af_").takeIf { it.isNotBlank() }
                source == "animestvs" || itemId.startsWith("atvs_") -> {
                    val rest = itemId.removePrefix("atvs_")
                    val sep = rest.indexOf('_')
                    if (sep > 0 && sep + 1 < rest.length) {
                        "${rest.substring(0, sep)}/${rest.substring(sep + 1)}"
                    } else null
                }
                else -> null
            }
        }
    }

    /* ==================== Otakulogia (Direct System DNS) ==================== */

    private suspend fun otakuGql(query: String, variables: JsonObject): JsonObject? {
        val payload = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString()
        val raw = http.postJson(
            OTAKULOGIA_API,
            payload,
            headers = mapOf("Content-Type" to "application/json"),
            timeoutMs = 6_000L,
        )
        val root = KairoJson.parseToJsonElement(raw).jsonObject
        return root["data"] as? JsonObject
    }

    private fun parseOtakulogiaItem(obj: JsonObject): AnimeItem? {
        val cid = obj["upstreamCid"]?.jsonPrimitive?.intOrNull ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) return null
        return AnimeItem(
            id = "otk_$cid",
            source = "otakulogia",
            upstreamCid = cid,
            title = name,
            titleEn = obj["nameEn"]?.jsonPrimitive?.contentOrNull,
            year = obj["year"]?.jsonPrimitive?.intOrNull,
            status = obj["status"]?.jsonPrimitive?.contentOrNull,
            synopsis = obj["synopsis"]?.jsonPrimitive?.contentOrNull,
            posterUrl = AnimeCoverHelper.sanitizePosterUrl(obj["posterUrl"]?.jsonPrimitive?.contentOrNull),
            audioMix = obj["audioMix"]?.jsonPrimitive?.contentOrNull,
            hasNewEpisode = obj["hasNewEpisode"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    /** Diagnóstico: o catálogo de animes responde com resultados? */
    suspend fun probeCatalog(): Pair<Boolean, String> {
        // Diagnóstico precisa ir à rede: sem isto o cache de 15 min respondia no lugar do site.
        http.cache.removeByPrefix("anime:search:naruto")
        http.cache.removeByPrefix("tom:an:search:naruto")
        val n = searchAnimes("naruto", 5).size
        return if (n > 0) true to "$n resultados" else false to "Busca sem resultados"
    }

    suspend fun fetchLatest(
        offset: Int = 0,
        limit: Int = 24,
        audioPref: AnimeAudioPref = AnimeAudioPref.ALL,
    ): List<AnimeItem> {
        val key = "otk:latest:$offset:$limit:${audioPref.name}"
        return http.cached(key, 5 * 60_000L) {
            runCatching {
                val input = buildJsonObject {
                    put("offset", offset)
                    put("limit", limit)
                    audioPref.apiValue?.let { put("audioType", it) }
                }
                val data = otakuGql(
                    "query Latest(\$input: LatestReleasesInput) { latestReleases(input: \$input) { total items { $ANIME_FIELDS } } }",
                    buildJsonObject { put("input", input) },
                ) ?: return@runCatching emptyList()
                val arr = (data["latestReleases"] as? JsonObject)?.get("items") as? JsonArray ?: return@runCatching emptyList()
                fillMissingCovers(arr.mapNotNull { (it as? JsonObject)?.let(::parseOtakulogiaItem) })
            }.getOrElse {
                if (offset == 0) anilist.fetchTrendingAnime(limit) else emptyList()
            }
        } ?: emptyList()
    }

    suspend fun fetchCategories(): List<AnimeCategory> {
        return http.cached("otk:cats", 60 * 60_000L) {
            runCatching {
                val data = otakuGql(
                    "query Cats(\$input: CategoriesInput) { categories(input: \$input) { items { id kind name slug animeCount } } }",
                    buildJsonObject {
                        put("input", buildJsonObject { put("offset", 0); put("limit", 60) })
                    },
                ) ?: return@runCatching emptyList()
                val arr = (data["categories"] as? JsonObject)?.get("items") as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    AnimeCategory(
                        id = id,
                        name = name,
                        slug = o["slug"]?.jsonPrimitive?.contentOrNull ?: id,
                        count = o["animeCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    )
                }.filter { it.count > 0 }
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    suspend fun fetchByCategory(
        categoryId: String,
        offset: Int = 0,
        limit: Int = 24,
        audioPref: AnimeAudioPref = AnimeAudioPref.ALL,
    ): List<AnimeItem> {
        if (categoryId.startsWith("tomcat:")) {
            val tag = categoryId.removePrefix("tomcat:")
            return tomato?.searchAnimes("", categoryTag = tag, limit = limit).orEmpty()
        }
        val key = "otk:cat:$categoryId:$offset:$limit:${audioPref.name}"
        return http.cached(key, 10 * 60_000L) {
            runCatching {
                val input = buildJsonObject {
                    put("categoryId", categoryId)
                    put("offset", offset)
                    put("limit", limit)
                    audioPref.apiValue?.let { put("audioType", it) }
                }
                val data = otakuGql(
                    "query ByCat(\$input: AnimesByCategoryInput!) { animesByCategory(input: \$input) { items { $ANIME_FIELDS } } }",
                    buildJsonObject { put("input", input) },
                ) ?: return@runCatching emptyList()
                val arr = (data["animesByCategory"] as? JsonObject)?.get("items") as? JsonArray ?: return@runCatching emptyList()
                fillMissingCovers(arr.mapNotNull { (it as? JsonObject)?.let(::parseOtakulogiaItem) })
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    /**
     * Busca rápida: consulta Otakulogia (~700ms) primeiro e só recorre ao animesfhd.net (~4s)
     * quando Otakulogia retornar poucos ou nenhum resultado.
     */
    suspend fun searchAnimes(query: String, limit: Int = 24): List<AnimeItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val otk = http.cached("anime:search:${q.lowercase()}", 15 * 60_000L) {
            runCatching {
                val data = otakuGql(
                    "query Search(\$query: String, \$offset: Int, \$limit: Int) { searchAnimes(input: { query: \$query, offset: \$offset, limit: \$limit }) { items { $ANIME_FIELDS } } }",
                    buildJsonObject { put("query", q); put("offset", 0); put("limit", limit) },
                ) ?: return@runCatching emptyList()
                val arr = (data["searchAnimes"] as? JsonObject)?.get("items") as? JsonArray ?: return@runCatching emptyList()
                fillMissingCovers(arr.mapNotNull { (it as? JsonObject)?.let(::parseOtakulogiaItem) })
            }.getOrDefault(emptyList())
        } ?: emptyList()

        val tom = tomato ?: return otk
        if (!tom.isReady()) {
            return otk
        }
        val tomResults = runCatching { tom.searchAnimes(q, limit = 12) }.getOrDefault(emptyList())
        if (otk.size >= 4 && tomResults.isEmpty()) {
            return otk
        }

        val (sfhd, fire, atvs) = if (otk.size < 4) {
            coroutineScope {
                val a = async { runCatching { sfhdSearch(q).take(6) }.getOrDefault(emptyList()) }
                val b = async { runCatching { animeFireSearch(q).take(6) }.getOrDefault(emptyList()) }
                val c = async { runCatching { animesTvsSearch(q).take(6) }.getOrDefault(emptyList()) }
                Triple(a.await(), b.await(), c.await())
            }
        } else {
            Triple(emptyList(), emptyList(), emptyList())
        }

        val merged = ArrayList<AnimeItem>(otk.size + tomResults.size + sfhd.size + fire.size + atvs.size)
        val seenTitles = HashSet<String>()
        for (item in otk + tomResults + atvs + fire + sfhd) {
            val norm = TitleMatcher.normalize(item.title)
            if (norm.isBlank() || seenTitles.add(norm)) {
                merged.add(item)
            }
        }
        return fillMissingCovers(merged.take(limit))
    }

    private suspend fun queryOtakuDetail(cid: Int, tid: Int?): JsonObject? {
        return http.cached("otk:detail:$cid:${tid ?: 0}", 10 * 60_000L) {
            runCatching {
                val data = otakuGql(
                    """
                    query Detail(${'$'}upstreamCid: Int!, ${'$'}upstreamTid: Int) {
                      animeCatalogDetail(upstreamCid: ${'$'}upstreamCid, upstreamTid: ${'$'}upstreamTid) {
                        anime { $ANIME_FIELDS }
                        seasons { id upstreamTid name audioType year }
                        episodes {
                          id title description episodeNumber thumbnailLarge thumbnailSmall
                          videoType audioType videoUrl videoUrlFhd videoUrlSd isNew
                        }
                      }
                    }
                    """.trimIndent(),
                    buildJsonObject {
                        put("upstreamCid", cid)
                        if (tid != null) put("upstreamTid", tid) else put("upstreamTid", JsonNull)
                    },
                )
                data?.get("animeCatalogDetail") as? JsonObject
            }.getOrNull()
        }
    }

    /**
     * Estágio 1 (Rápido): carrega catálogo + episódios da Otakulogia e metadados AniList em paralelo.
     * Não bloqueia aguardando ani.zip (1.8MB) nem recomendações.
     */
    suspend fun fetchAnimeDetail(
        item: AnimeItem,
        upstreamTid: Int? = null,
    ): AnimeDetailData = coroutineScope {
        val seriesId = restoreSeriesId(item.id, item.source, item.sfhdSeriesId)
        val normalizedItem = if (seriesId != null && item.sfhdSeriesId.isNullOrBlank()) {
            item.copy(sfhdSeriesId = seriesId)
        } else {
            item
        }
        if (seriesId != null) {
            when (normalizedItem.source) {
                "sfhd" -> return@coroutineScope fetchSfhdDetailFull(seriesId, normalizedItem)
                "animestvs" -> return@coroutineScope fetchAnimesTvsDetail(seriesId, normalizedItem)
                "animefire" -> return@coroutineScope fetchAnimeFireDetail(seriesId, normalizedItem)
            }
        }
        val tom = tomato
        if (normalizedItem.source == "tomato" || TomatoParser.isTomatoAnimeId(normalizedItem.id)) {
            if (tom != null && tom.isReady()) {
                val tomRes = runCatching { tom.fetchAnimeDetail(normalizedItem, upstreamTid) }.getOrNull()
                if (tomRes != null) {
                    val alMedia = runCatching {
                        anilist.enrichAnime(tomRes.anime.title, tomRes.anime.titleEn)
                    }.getOrNull()
                    val mergedAnime = tomRes.anime.copy(
                        synopsis = tomRes.anime.synopsis ?: alMedia?.description,
                        posterUrl = tomRes.anime.posterUrl ?: alMedia?.coverUrl,
                        bannerUrl = alMedia?.bannerImage ?: tomRes.anime.bannerUrl,
                        score = alMedia?.averageScore ?: tomRes.anime.score,
                        genres = if (alMedia != null && alMedia.genres.isNotEmpty()) alMedia.genres else tomRes.anime.genres,
                        malId = alMedia?.idMal ?: tomRes.anime.malId,
                        anilistId = alMedia?.id ?: tomRes.anime.anilistId,
                    )
                    return@coroutineScope tomRes.copy(anime = mergedAnime)
                }
            }
            // If Tomato is disconnected/suspended or fails, gracefully bridge by title to open providers
            val bridge = searchAnimes(item.titleEn ?: item.title, limit = 5)
                .firstOrNull { it.source != "tomato" && it.source != "anilist" }
            if (bridge != null) {
                return@coroutineScope fetchAnimeDetail(bridge, upstreamTid)
            }
        }
        val cid = normalizedItem.upstreamCid
        if (cid > 0) {
            val detailTask = async { queryOtakuDetail(cid, upstreamTid) }
            val enrichTask = async { anilist.enrichAnime(item.title, item.titleEn) }

            val initialObj = detailTask.await()
            val alMedia = enrichTask.await()

            val rawSeasons = (initialObj?.get("seasons") as? JsonArray)?.mapNotNull { el ->
                val s = el as? JsonObject ?: return@mapNotNull null
                AnimeSeason(
                    id = s["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    upstreamTid = s["upstreamTid"]?.jsonPrimitive?.intOrNull ?: 0,
                    name = s["name"]?.jsonPrimitive?.contentOrNull ?: "Temporada",
                    audioType = s["audioType"]?.jsonPrimitive?.contentOrNull,
                    year = s["year"]?.jsonPrimitive?.intOrNull,
                )
            } ?: emptyList()
            val seasons = AnimeEpisodeNumbering.sortSeasons(rawSeasons)

            // When opening a multi-season anime without an explicit season, auto-select
            // Temporada 01 so episodes don't arrive mixed across all seasons/dubs.
            val effectiveTid = upstreamTid ?: seasons.firstOrNull { it.upstreamTid > 0 }?.upstreamTid
            val detailObj = if (upstreamTid == null && seasons.size > 1 && effectiveTid != null) {
                queryOtakuDetail(cid, effectiveTid) ?: initialObj
            } else {
                initialObj
            }

            val baseAnime = (detailObj?.get("anime") as? JsonObject)?.let(::parseOtakulogiaItem) ?: item
            val safePoster = alMedia?.coverUrl
                ?: AnimeCoverHelper.sanitizePosterUrl(baseAnime.posterUrl)
                ?: resolveCoverFallback(baseAnime.title, baseAnime.titleEn)
            val enrichedAnime = baseAnime.copy(
                synopsis = baseAnime.synopsis ?: alMedia?.description,
                posterUrl = safePoster,
                bannerUrl = alMedia?.bannerImage ?: baseAnime.bannerUrl,
                score = alMedia?.averageScore ?: baseAnime.score,
                genres = alMedia?.genres ?: baseAnime.genres,
                malId = alMedia?.idMal ?: baseAnime.malId,
                anilistId = alMedia?.id ?: baseAnime.anilistId,
            )

            val rawEpObjects = (detailObj?.get("episodes") as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val rawNumbersDistinct = rawEpObjects.mapNotNull { it["episodeNumber"]?.jsonPrimitive?.intOrNull }.distinct()
            val allRawSame = rawEpObjects.size > 1 && rawNumbersDistinct.size <= 1

            val episodes = rawEpObjects.mapIndexed { idx, e ->
                val rawNum = e["episodeNumber"]?.jsonPrimitive?.intOrNull
                val epTitle = e["title"]?.jsonPrimitive?.contentOrNull
                val realNum = AnimeEpisodeNumbering.extractEpisodeNumber(epTitle, rawNum, idx + 1, allRawSame)
                AnimeEpisode(
                    id = e["id"]?.jsonPrimitive?.contentOrNull ?: "ep_$realNum",
                    number = realNum,
                    title = epTitle,
                    description = e["description"]?.jsonPrimitive?.contentOrNull,
                    thumbnailUrl = e["thumbnailLarge"]?.jsonPrimitive?.contentOrNull
                        ?: e["thumbnailSmall"]?.jsonPrimitive?.contentOrNull,
                    audioType = e["audioType"]?.jsonPrimitive?.contentOrNull,
                    videoUrlFhd = e["videoUrlFhd"]?.jsonPrimitive?.contentOrNull,
                    videoUrl = e["videoUrl"]?.jsonPrimitive?.contentOrNull,
                    videoUrlSd = e["videoUrlSd"]?.jsonPrimitive?.contentOrNull,
                    isNew = e["isNew"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            }.sortedBy { it.number }

            return@coroutineScope AnimeDetailData(
                anime = enrichedAnime,
                seasons = seasons,
                episodes = episodes,
                selectedSeasonTid = effectiveTid ?: seasons.firstOrNull()?.upstreamTid,
            )
        }

        // AniList-only item -> bridge via Otakulogia search or SFHD search
        val matched = searchAnimes(item.titleEn ?: item.title, limit = 5).firstOrNull { it.source != "anilist" }
        if (matched != null) {
            return@coroutineScope fetchAnimeDetail(matched, upstreamTid)
        }
        AnimeDetailData(item, emptyList(), emptyList())
    }

    /**
     * Estágio 2 (Background não-bloqueante): enriquece títulos PT-BR dos episódios (ani.zip)
     * e carrega recomendações relacionadas (AniList) em paralelo após a tela já estar interativa.
     */
    suspend fun fetchAnimeDetailExtras(detail: AnimeDetailData): AnimeDetailData = coroutineScope {
        val aniZipTask = async {
            detail.anime.anilistId?.let { aniZip.fetchMapping(it) }
        }
        val recsTask = async {
            anilist.fetchAnimeRecs(detail.anime.title, detail.anime.titleEn).map { m ->
                AnimeItem(
                    id = "al_${m.id}",
                    source = "anilist",
                    title = m.bestTitle,
                    titleEn = m.titleEnglish ?: m.titleRomaji,
                    year = m.seasonYear,
                    synopsis = m.description,
                    posterUrl = m.coverUrl,
                    bannerUrl = m.bannerImage,
                    score = m.averageScore,
                    genres = m.genres,
                    malId = m.idMal,
                    anilistId = m.id,
                )
            }
        }

        val aniZipMap = aniZipTask.await()
        val recs = recsTask.await()

        val updatedAnime = if (!aniZipMap?.titlePtBr.isNullOrBlank()) {
            detail.anime.copy(title = aniZipMap?.titlePtBr ?: detail.anime.title)
        } else {
            detail.anime
        }

        val updatedEpisodes = if (aniZipMap != null) {
            detail.episodes.map { ep ->
                val zipEp = aniZipMap.episodes[ep.number.toString()]
                    ?: aniZipMap.episodes.values.firstOrNull { it.absoluteEpisodeNumber == ep.number }
                if (zipEp != null) {
                    ep.copy(
                        title = zipEp.titlePtBr ?: ep.title,
                        thumbnailUrl = ep.thumbnailUrl ?: zipEp.image,
                    )
                } else {
                    ep
                }
            }
        } else {
            detail.episodes
        }

        detail.copy(
            anime = updatedAnime,
            episodes = updatedEpisodes,
            recommendations = recs,
        )
    }

    /* ==================== animesfhd.net ==================== */

    private suspend fun sfhdJson(path: String): JsonObject? {
        val raw = runCatching {
            http.getText(
                "$SFHD_BASE$path",
                headers = mapOf("Referer" to "$SFHD_BASE/", "Accept" to "application/json, text/plain, */*"),
                timeoutMs = 7_500L,
            )
        }.getOrNull() ?: return null
        val sanitized = SfhdParser.quoteLargeIds(raw)
        return runCatching { KairoJson.parseToJsonElement(sanitized).jsonObject }.getOrNull()
    }

    suspend fun sfhdSearch(query: String): List<AnimeItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return http.cached("sfhd:search:${q.lowercase()}", 20 * 60_000L) {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val root = sfhdJson("/api/home?q=$encoded") ?: return@cached emptyList()
            val arr = (root["series"] as? JsonObject)?.get("series") as? JsonArray ?: return@cached emptyList()
            arr.mapNotNull { el ->
                val it = el as? JsonObject ?: return@mapNotNull null
                val sid = it["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val title = it["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { t -> t.isNotEmpty() } ?: return@mapNotNull null
                val cat = it["category"]?.jsonPrimitive?.contentOrNull
                AnimeItem(
                    id = "sfhd_$sid",
                    source = "sfhd",
                    sfhdSeriesId = sid,
                    title = title,
                    titleEn = it["alt_titles"]?.jsonPrimitive?.contentOrNull?.split('\n', '|')?.firstOrNull()?.trim(),
                    year = it["year"]?.jsonPrimitive?.intOrNull,
                    status = it["status"]?.jsonPrimitive?.contentOrNull,
                    synopsis = it["description"]?.jsonPrimitive?.contentOrNull,
                    posterUrl = it["cover_image"]?.jsonPrimitive?.contentOrNull,
                    bannerUrl = it["backdrop_image"]?.jsonPrimitive?.contentOrNull,
                    audioMix = if (cat.equals("dublado", ignoreCase = true)) "DUB" else "LEG",
                    genres = it["genre"]?.jsonPrimitive?.contentOrNull?.split(',')?.map { g -> g.trim() }?.filter { g -> g.isNotEmpty() } ?: emptyList(),
                )
            }
        } ?: emptyList()
    }

    private suspend fun fetchSfhdDetailFull(seriesId: String, fallbackItem: AnimeItem): AnimeDetailData {
        val page1 = sfhdJson("/api/series/$seriesId?page=1")
        if (page1 == null) return AnimeDetailData(fallbackItem, emptyList(), emptyList())
        val s = page1["series"] as? JsonObject
        val malId = (page1["mal"] as? JsonObject)?.get("id")?.jsonPrimitive?.intOrNull
        val epMap = LinkedHashMap<String, AnimeEpisode>()

        fun appendEps(arr: JsonArray?) {
            arr?.forEach { el ->
                val e = el as? JsonObject ?: return@forEach
                val eid = e["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                if (!epMap.containsKey(eid)) {
                    val num = e["episode_number"]?.jsonPrimitive?.intOrNull ?: 0
                    epMap[eid] = AnimeEpisode(
                        id = eid,
                        number = num,
                        title = e["title"]?.jsonPrimitive?.contentOrNull,
                        description = e["description"]?.jsonPrimitive?.contentOrNull,
                        thumbnailUrl = e["thumbnail_url"]?.jsonPrimitive?.contentOrNull,
                        sfhdEpisodeId = eid,
                    )
                }
            }
        }

        appendEps(page1["episodes"] as? JsonArray)
        val hasMore = page1["has_more"]?.jsonPrimitive?.booleanOrNull == true
        val pages = (page1["pages"]?.jsonPrimitive?.intOrNull ?: 1).coerceIn(1, 6)
        if (hasMore && pages >= 2) {
            coroutineScope {
                (2..pages).map { p ->
                    async { sfhdJson("/api/series/$seriesId?page=$p") }
                }.awaitAll().forEach { res ->
                    appendEps(res?.get("episodes") as? JsonArray)
                }
            }
        }

        val sfhdSeasons = (page1["versions"] as? JsonArray)?.mapNotNull { el ->
            val v = el as? JsonObject ?: return@mapNotNull null
            val sid = v["series_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val seasonLabel = v["season_label"]?.jsonPrimitive?.contentOrNull ?: "Temporada"
            val part = v["part"]?.jsonPrimitive?.intOrNull ?: 0
            val audioRaw = v["audio"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val audioShort = if (audioRaw.equals("dublado", ignoreCase = true)) "DUB" else "LEG"
            val audioTitle = if (audioShort == "DUB") "Dublado" else "Legendado"
            val partLabel = if (part > 0) " Pt.$part" else ""
            AnimeSeason(
                id = "sfhd_$sid",
                upstreamTid = sid.hashCode(),
                name = "$seasonLabel$partLabel | $audioTitle",
                audioType = audioShort,
                targetSeriesId = sid,
            )
        } ?: emptyList()

        val anime = fallbackItem.copy(
            sfhdSeriesId = seriesId,
            title = s?.get("title")?.jsonPrimitive?.contentOrNull ?: fallbackItem.title,
            synopsis = s?.get("description")?.jsonPrimitive?.contentOrNull ?: fallbackItem.synopsis,
            posterUrl = s?.get("cover_image")?.jsonPrimitive?.contentOrNull ?: fallbackItem.posterUrl,
            bannerUrl = s?.get("backdrop_image")?.jsonPrimitive?.contentOrNull ?: fallbackItem.bannerUrl,
            malId = malId ?: fallbackItem.malId,
        )
        return AnimeDetailData(
            anime = anime,
            seasons = AnimeEpisodeNumbering.sortSeasons(sfhdSeasons),
            episodes = epMap.values.sortedBy { it.number },
            selectedSeasonTid = seriesId.hashCode(),
        )
    }

    private suspend fun sfhdEpisodeStreams(episodeId: String): List<VideoStreamCandidate> {
        val root = sfhdJson("/api/episodes/$episodeId") ?: return emptyList()
        val rawSources = root["sources"] as? JsonArray ?: return emptyList()
        val order = listOf("animesdigital", "anistream", "anitube", "animefire")

        val parsed = rawSources.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val urlRaw = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val absUrl = if (urlRaw.startsWith("http")) urlRaw else "$SFHD_BASE$urlRaw"
            val subRaw = o["subtitle_url"]?.jsonPrimitive?.contentOrNull
            val absSub = subRaw?.let { if (it.startsWith("http")) it else "$SFHD_BASE$it" }
            val origin = o["origin"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val label = o["label"]?.jsonPrimitive?.contentOrNull ?: "SFHD"
            val provider = o["provider"]?.jsonPrimitive?.contentOrNull ?: origin.ifEmpty { "animesfhd" }
            Triple(origin, absSub, VideoStreamCandidate(
                label = "$provider · $label",
                provider = "animesfhd",
                url = absUrl,
                headers = mapOf("Referer" to "$SFHD_BASE/"),
                isHls = absUrl.contains(".m3u8", ignoreCase = true),
            ))
        }.sortedBy { (origin, _, _) ->
            val idx = order.indexOf(origin)
            if (idx >= 0) idx else order.size
        }

        val firstSubUrl = parsed.firstNotNullOfOrNull { it.second }
        val vttText = firstSubUrl?.let { subUrl ->
            runCatching {
                val txt = http.getText(subUrl, headers = mapOf("Referer" to "$SFHD_BASE/"), timeoutMs = 6_000L)
                if (txt.startsWith("WEBVTT")) txt else if (txt.contains("[Script Info]")) SfhdParser.assToVtt(txt) else null
            }.getOrNull()
        }

        return parsed.map { (_, _, cand) -> cand.copy(subtitleVttText = vttText) }
    }

    /* ==================== AnimesTVS (MP4 direto PT-BR) & AnimeFire (HLS PT-BR) ==================== */

    private suspend fun animesTvsCatalog(kind: String): List<AnimeItem> {
        return http.cached("atvs:cat:$kind", 20 * 60_000L) {
            runCatching {
                val raw = http.getTextDirect(
                    "${AnimesTvsHelper.API_BASE}/animes-$kind",
                    headers = mapOf("Accept" to "application/json, text/plain, */*"),
                    timeoutMs = 8_000L,
                )
                AnimesTvsHelper.parseCatalog(raw, kind)
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    suspend fun animesTvsSearch(query: String): List<AnimeItem> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList()
        val legJob = async { animesTvsCatalog("legendados") }
        val dubJob = async { animesTvsCatalog("dublados") }
        val all = legJob.await() + dubJob.await()
        all.mapNotNull { item ->
            val sim = maxOf(
                TitleMatcher.similarity(q, item.title),
                if (item.title.contains(q, ignoreCase = true)) 0.85 else 0.0,
            )
            if (sim >= 0.60) item to sim else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    private suspend fun fetchAnimesTvsDetail(seriesPath: String, fallbackItem: AnimeItem): AnimeDetailData {
        val parts = seriesPath.split('/', limit = 2)
        val kind = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "legendados"
        val slug = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: AnimesTvsHelper.slugify(fallbackItem.title)
        val encSlug = URLEncoder.encode(slug, "UTF-8").replace("+", "%20")
        val raw = runCatching {
            http.getTextDirect(
                "${AnimesTvsHelper.API_BASE}/animes-$kind/$encSlug/episodios",
                headers = mapOf("Accept" to "application/json, text/plain, */*"),
                timeoutMs = 7_500L,
            )
        }.getOrNull() ?: return AnimeDetailData(fallbackItem, emptyList(), emptyList())
        val episodes = AnimesTvsHelper.parseEpisodes(raw, fallbackItem.audioMix)
        return AnimeDetailData(fallbackItem, emptyList(), episodes)
    }

    suspend fun animeFireSearch(query: String): List<AnimeItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return http.cached("af:search:${q.lowercase()}", 20 * 60_000L) {
            runCatching {
                val enc = URLEncoder.encode(q, "UTF-8")
                val raw = http.getTextDirect(
                    "${AnimeFireHelper.API_BASE}/animes/pesquisar?q=$enc&page=1",
                    headers = mapOf("Accept" to "application/json, text/plain, */*"),
                    timeoutMs = 7_500L,
                )
                AnimeFireHelper.parseSearch(raw)
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    private suspend fun fetchAnimeFireDetail(animeId: String, fallbackItem: AnimeItem): AnimeDetailData {
        val encId = URLEncoder.encode(animeId, "UTF-8")
        val raw = runCatching {
            http.getTextDirect(
                "${AnimeFireHelper.API_BASE}/anime/$encId",
                headers = mapOf("Accept" to "application/json, text/plain, */*"),
                timeoutMs = 7_500L,
            )
        }.getOrNull() ?: return AnimeDetailData(fallbackItem, emptyList(), emptyList())
        return AnimeFireHelper.parseDetail(raw, fallbackItem)
    }

    private suspend fun animeFireEpisodeStreams(rawEpId: String, preferredAudio: String?): List<VideoStreamCandidate> {
        val epId = rawEpId.removePrefix("afep_")
        if (epId.isBlank()) return emptyList()
        val encId = URLEncoder.encode(epId, "UTF-8")
        val raw = runCatching {
            http.getTextDirect(
                "${AnimeFireHelper.API_BASE}/episode/$encId",
                headers = mapOf("Accept" to "application/json, text/plain, */*"),
                timeoutMs = 7_500L,
            )
        }.getOrNull() ?: return emptyList()
        return AnimeFireHelper.parseEpisodeStreams(raw, preferredAudio)
    }

    private fun headersForAnimeUrl(url: String): Map<String, String> {
        return if (url.contains("animestvs.org", ignoreCase = true)) {
            mapOf("Referer" to "${AnimesTvsHelper.SITE_ORIGIN}/", "Origin" to AnimesTvsHelper.SITE_ORIGIN)
        } else {
            emptyMap()
        }
    }

    /* ==================== Fast Primary + Lazy Failover Stream Resolver ==================== */

    /**
     * Resolve imediatamente os streams diretos (Otakulogia / AnimesTVS MP4) sem bloquear
     * em buscas secundárias. Recorre a AnimesTVS / AnimeFire / animesfhd apenas como failover.
     */
    suspend fun resolveEpisodeStreams(
        anime: AnimeItem,
        episode: AnimeEpisode,
    ): List<VideoStreamCandidate> {
        val out = ArrayList<VideoStreamCandidate>()

        // 1. Direct Otakulogia / AnimesTVS MP4/HLS streams (0ms latency)
        val srcLabel = if (anime.source == "animestvs") "AnimesTVS" else "Otakulogia"
        episode.videoUrlFhd?.takeIf { it.isNotBlank() }?.let {
            out.add(VideoStreamCandidate("$srcLabel FHD", srcLabel.lowercase(), it, headers = headersForAnimeUrl(it), isHls = it.contains(".m3u8", true)))
        }
        episode.videoUrl?.takeIf { it.isNotBlank() && it != episode.videoUrlFhd }?.let {
            out.add(VideoStreamCandidate("$srcLabel HD", srcLabel.lowercase(), it, headers = headersForAnimeUrl(it), isHls = it.contains(".m3u8", true)))
        }
        episode.videoUrlSd?.takeIf { it.isNotBlank() }?.let {
            out.add(VideoStreamCandidate("$srcLabel SD", srcLabel.lowercase(), it, headers = headersForAnimeUrl(it), isHls = it.contains(".m3u8", true)))
        }

        if (out.isNotEmpty()) {
            return out.distinctBy { it.url }
        }

        // 2. Direct SFHD, AnimeFire, or Tomato episode
        val tom = tomato
        if (TomatoParser.isTomatoEpisodeId(episode.id) && tom != null && tom.isReady()) {
            val tomStreams = runCatching {
                tom.resolveEpisodeStreams(episode.id, episode.audioType ?: anime.audioMix)
            }.getOrDefault(emptyList())
            if (tomStreams.isNotEmpty()) return tomStreams.distinctBy { it.url }
        }
        if (!episode.sfhdEpisodeId.isNullOrBlank()) {
            out.addAll(sfhdEpisodeStreams(episode.sfhdEpisodeId))
            if (out.isNotEmpty()) return out.distinctBy { it.url }
        }
        if (episode.id.startsWith("afep_")) {
            out.addAll(animeFireEpisodeStreams(episode.id, episode.audioType ?: anime.audioMix))
            if (out.isNotEmpty()) return out.distinctBy { it.url }
        }

        // 3. Multi-provider PT-BR failover: AnimesTVS MP4 -> AnimeFire HLS -> animesfhd.net
        return resolveFailoverStreams(anime, episode)
    }

    private suspend fun fillMissingCovers(items: List<AnimeItem>): List<AnimeItem> {
        if (items.none { it.posterUrl.isNullOrBlank() }) return items
        val sem = Semaphore(8)
        return withTimeoutOrNull(4_500L) {
            coroutineScope {
                items.map { item ->
                    if (!item.posterUrl.isNullOrBlank()) {
                        async { item }
                    } else {
                        async {
                            val cover = sem.withPermit { resolveCoverFallback(item.title, item.titleEn) }
                            if (!cover.isNullOrBlank()) item.copy(posterUrl = cover) else item
                        }
                    }
                }.awaitAll()
            }
        } ?: items
    }

    suspend fun resolveCoverFallback(title: String, titleEn: String?): String? {
        val key = "otk:cover:${title.lowercase()}"
        return http.cached(key, 24 * 60 * 60_000L) {
            val anilistCover = runCatching { anilist.enrichAnime(title, titleEn)?.coverUrl }.getOrNull()
            if (!anilistCover.isNullOrBlank()) return@cached anilistCover
            val enc = withContext(Dispatchers.IO) { URLEncoder.encode(title.trim(), "UTF-8") }
            val tvRaw = runCatching {
                http.getJsonDirect("https://api.tvmaze.com/singlesearch/shows?q=$enc", timeoutMs = 1_600L)
            }.getOrNull() ?: return@cached null
            AnimeCoverHelper.parseTvMazeCoverJson(tvRaw, title)
        }
    }

    suspend fun resolveFailoverStreams(
        anime: AnimeItem,
        episode: AnimeEpisode,
    ): List<VideoStreamCandidate> = coroutineScope {
        val prefAudio = episode.audioType ?: anime.audioMix
        val searchTitle = anime.titleEn?.takeIf { it.isNotBlank() } ?: anime.title
        val tom = tomato

        val atvsJob = async {
            if (anime.source == "animestvs") return@async emptyList()
            val primaryCands = runCatching { animesTvsSearch(anime.title).take(4) }.getOrDefault(emptyList())
            val cands = if (primaryCands.isNotEmpty() || searchTitle.equals(anime.title, ignoreCase = true)) {
                primaryCands
            } else {
                runCatching { animesTvsSearch(searchTitle).take(4) }.getOrDefault(emptyList())
            }
            val wantDub = prefAudio.equals("DUB", ignoreCase = true)
            val ordered = cands.sortedByDescending { it.audioMix.equals(if (wantDub) "DUB" else "LEG", ignoreCase = true) }
            for (cand in ordered) {
                val sid = cand.sfhdSeriesId ?: continue
                val sim = maxOf(
                    TitleMatcher.similarity(anime.title, cand.title),
                    anime.titleEn?.let { TitleMatcher.similarity(it, cand.title) } ?: 0.0,
                )
                if (sim < 0.70) continue
                val detail = fetchAnimesTvsDetail(sid, cand)
                val matched = detail.episodes.firstOrNull { it.number == episode.number }
                val u = matched?.videoUrl
                if (!u.isNullOrBlank()) {
                    val audioBadge = matched.audioType ?: cand.audioMix ?: "LEG"
                    return@async listOf(
                        VideoStreamCandidate(
                            label = "AnimesTVS · $audioBadge MP4",
                            provider = "animestvs",
                            url = u,
                            headers = headersForAnimeUrl(u),
                            isHls = u.contains(".m3u8", true),
                        ),
                    )
                }
            }
            emptyList()
        }

        val afJob = async {
            if (anime.source == "animefire") return@async emptyList()
            val cands = runCatching { animeFireSearch(searchTitle).take(3) }.getOrDefault(emptyList())
            for (cand in cands) {
                val aid = cand.sfhdSeriesId ?: continue
                val sim = maxOf(
                    TitleMatcher.similarity(anime.title, cand.title),
                    cand.titleEn?.let { TitleMatcher.similarity(searchTitle, it) } ?: 0.0,
                )
                if (sim < 0.70) continue
                val detail = fetchAnimeFireDetail(aid, cand)
                val matched = detail.episodes.firstOrNull { it.number == episode.number } ?: continue
                val streams = animeFireEpisodeStreams(matched.id, prefAudio)
                if (streams.isNotEmpty()) return@async streams
            }
            emptyList()
        }

        val sfhdJob = async {
            if (!episode.sfhdEpisodeId.isNullOrBlank()) {
                return@async sfhdEpisodeStreams(episode.sfhdEpisodeId)
            }
            val cands = runCatching { sfhdSearch(searchTitle).take(3) }.getOrDefault(emptyList())
            for (cand in cands) {
                val sid = cand.sfhdSeriesId ?: continue
                val detail = fetchSfhdDetailFull(sid, cand)
                val malMatches = anime.malId != null && detail.anime.malId == anime.malId
                val titleClose = TitleMatcher.similarity(anime.title, detail.anime.title) >= 0.72
                if (malMatches || titleClose) {
                    val matchedEp = detail.episodes.firstOrNull { it.number == episode.number }
                    if (matchedEp?.sfhdEpisodeId != null) {
                        return@async sfhdEpisodeStreams(matchedEp.sfhdEpisodeId)
                    }
                }
            }
            emptyList()
        }

        val tomatoJob = async {
            val tomProvider = tom ?: return@async emptyList()
            if (anime.source == "tomato" || !tomProvider.isReady()) return@async emptyList()
            val cands = runCatching { tomProvider.searchAnimes(anime.title, limit = 4) }.getOrDefault(emptyList())
            for (cand in cands) {
                val sim = maxOf(
                    TitleMatcher.similarity(anime.title, cand.title),
                    anime.titleEn?.let { TitleMatcher.similarity(it, cand.title) } ?: 0.0,
                )
                if (sim < 0.70) continue
                val detail = runCatching { tomProvider.fetchAnimeDetail(cand) }.getOrNull() ?: continue
                val wantSeason = if (!prefAudio.isNullOrBlank()) {
                    detail.seasons.firstOrNull { it.audioType.equals(prefAudio, ignoreCase = true) }
                } else null
                val seasonDetail = if (wantSeason != null && wantSeason.upstreamTid != detail.selectedSeasonTid) {
                    runCatching { tomProvider.fetchAnimeDetail(cand, wantSeason.upstreamTid) }.getOrDefault(detail)
                } else detail
                val epMatch = seasonDetail.episodes.firstOrNull { it.number == episode.number } ?: continue
                val streams = runCatching { tomProvider.resolveEpisodeStreams(epMatch.id, epMatch.audioType) }
                    .getOrDefault(emptyList())
                if (streams.isNotEmpty()) return@async streams
            }
            emptyList()
        }

        val adJob = async {
            runCatching { resolveAnimesDigitalStreams(anime, episode, prefAudio) }.getOrDefault(emptyList())
        }

        val aoccJob = async {
            runCatching { resolveAnimesOnlineCcStreams(anime, episode) }.getOrDefault(emptyList())
        }

        val ptBrStreams = (
            atvsJob.await() + afJob.await() + adJob.await() + aoccJob.await() + sfhdJob.await() + tomatoJob.await()
            ).distinctBy { it.url }
        if (ptBrStreams.isNotEmpty()) return@coroutineScope ptBrStreams

        runCatching { resolveNineAnimeStreams(anime, episode) }.getOrDefault(emptyList())
    }

    private suspend fun extractBloggerStreams(
        bloggerUrl: String,
        referer: String,
        provider: String,
        labelPrefix: String,
    ): List<VideoStreamCandidate> = withContext(Dispatchers.IO) {
        val html = runCatching {
            http.getTextDirect(bloggerUrl, headers = mapOf("Referer" to referer, "User-Agent" to KairoHttpClient.BROWSER_UA), timeoutMs = 4_500L)
        }.getOrNull() ?: return@withContext emptyList()

        val direct = AnimeFallbackParsers.parseBloggerVideoConfig(html, provider, labelPrefix)
        if (direct.isNotEmpty()) return@withContext direct

        val (token, sid, bl) = AnimeFallbackParsers.parseBloggerBatchexecuteParams(html, bloggerUrl)
            ?: return@withContext emptyList()
        val reqId = ((System.currentTimeMillis() / 1000L) % 86_400L).toString()
        val rpcUrl = "https://www.blogger.com/_/BloggerVideoPlayerUi/data/batchexecute?rpcids=WcwnYd&source-path=/video.g&f.sid=$sid&bl=$bl&hl=en-US&_reqid=$reqId&rt=c"
        val fReq = """[[["WcwnYd","[\"$token\",\"\",0]",null,"generic"]]]"""
        val req = Request.Builder()
            .url(rpcUrl)
            .post(FormBody.Builder().add("f.req", fReq).build())
            .header("Referer", "https://www.blogger.com/")
            .header("User-Agent", KairoHttpClient.BROWSER_UA)
            .build()
        val rpcText = runCatching {
            http.directOkHttp.newCall(req).execute().use { res ->
                if (res.isSuccessful) res.body?.string().orEmpty() else ""
            }
        }.getOrDefault("")
        AnimeFallbackParsers.parseBloggerRpcStreams(rpcText, provider, labelPrefix)
    }

    private suspend fun resolveAnimesDigitalStreams(
        anime: AnimeItem,
        episode: AnimeEpisode,
        prefAudio: String?,
    ): List<VideoStreamCandidate> {
        val base = "https://animesdigital.org"
        val q = withContext(Dispatchers.IO) { URLEncoder.encode(anime.title, "UTF-8") }
        val hdrs = mapOf("Referer" to "$base/", "User-Agent" to KairoHttpClient.BROWSER_UA)
        val searchHtml = http.getTextDirect("$base/?s=$q", headers = hdrs, timeoutMs = 4_500L)
        val wantDub = prefAudio.equals("DUB", ignoreCase = true)
        val cands = AnimeFallbackParsers.parseAnimesDigitalSearch(searchHtml)
            .sortedByDescending { it.third == wantDub }
        val bestUrl = cands.firstOrNull { (_, t, _) ->
            maxOf(
                TitleMatcher.similarity(anime.title, t),
                anime.titleEn?.let { TitleMatcher.similarity(it, t) } ?: 0.0,
            ) >= 0.70
        }?.first ?: return emptyList()

        val epHtml = http.getTextDirect(bestUrl, headers = hdrs, timeoutMs = 4_500L)
        var epUrl = AnimeFallbackParsers.parseAnimesDigitalEpisodes(epHtml)[episode.number]
        if (epUrl == null && episode.number > 20) {
            val page2Html = runCatching { http.getTextDirect("$bestUrl/page/2", headers = hdrs, timeoutMs = 3_500L) }.getOrNull()
            if (page2Html != null) epUrl = AnimeFallbackParsers.parseAnimesDigitalEpisodes(page2Html)[episode.number]
        }
        val targetEpUrl = epUrl ?: return emptyList()
        val watchHtml = http.getTextDirect(targetEpUrl, headers = hdrs, timeoutMs = 4_500L)
        val out = mutableListOf<VideoStreamCandidate>()
        for ((tabLabel, src) in AnimeFallbackParsers.parseAnimesDigitalIframes(watchHtml)) {
            val dMatch = Regex("""d=([^"']+\.(?:m3u8|mp4))""", RegexOption.IGNORE_CASE).find(src)
            if (dMatch != null) {
                val decoded = withContext(Dispatchers.IO) { URLDecoder.decode(dMatch.groupValues[1], "UTF-8") }
                if (decoded.startsWith("http")) {
                    out += VideoStreamCandidate(
                        label = "AnimesDigital · $tabLabel",
                        provider = "animesdigital",
                        url = decoded,
                        headers = mapOf("Referer" to targetEpUrl, "User-Agent" to KairoHttpClient.BROWSER_UA),
                        isHls = decoded.contains(".m3u8", ignoreCase = true),
                    )
                }
                continue
            }
            if (src.contains("blogger.com", ignoreCase = true)) {
                out += extractBloggerStreams(src, base, "animesdigital", "AnimesDigital")
            } else if (src.contains(".mp4", ignoreCase = true) && !src.contains("bg.mp4", ignoreCase = true)) {
                out += VideoStreamCandidate(
                    label = "AnimesDigital · $tabLabel MP4",
                    provider = "animesdigital",
                    url = src,
                    headers = mapOf("Referer" to targetEpUrl, "User-Agent" to KairoHttpClient.BROWSER_UA),
                    isHls = false,
                )
            }
            if (out.isNotEmpty()) break
        }
        return out.distinctBy { it.url }
    }

    private suspend fun resolveAnimesOnlineCcStreams(
        anime: AnimeItem,
        episode: AnimeEpisode,
    ): List<VideoStreamCandidate> {
        val base = "https://animesonlinecc.to"
        val q = withContext(Dispatchers.IO) { URLEncoder.encode(anime.title, "UTF-8") }
        val hdrs = mapOf("Referer" to "$base/", "Origin" to base, "User-Agent" to KairoHttpClient.BROWSER_UA)
        val searchHtml = http.getTextDirect("$base/?s=$q", headers = hdrs, timeoutMs = 4_500L)
        val bestUrl = AnimeFallbackParsers.parseAnimesOnlineCcSearch(searchHtml).firstOrNull { (_, t) ->
            maxOf(
                TitleMatcher.similarity(anime.title, t),
                anime.titleEn?.let { TitleMatcher.similarity(it, t) } ?: 0.0,
            ) >= 0.70
        }?.first ?: return emptyList()

        val fullAnimeUrl = if (bestUrl.startsWith("http")) bestUrl else "$base$bestUrl"
        val epListHtml = http.getTextDirect(fullAnimeUrl, headers = hdrs, timeoutMs = 4_500L)
        val rawEpUrl = AnimeFallbackParsers.parseAnimesOnlineCcEpisodes(epListHtml)[episode.number] ?: return emptyList()
        val fullEpUrl = if (rawEpUrl.startsWith("http")) rawEpUrl else "$base$rawEpUrl"
        val watchHtml = http.getTextDirect(fullEpUrl, headers = hdrs, timeoutMs = 4_500L)
        val playexSlice = watchHtml.substringAfter("id=\"playex\"", missingDelimiterValue = watchHtml)
        val out = mutableListOf<VideoStreamCandidate>()
        for ((_, src) in AnimeFallbackParsers.parseAnimesDigitalIframes(playexSlice)) {
            if (src.contains("blogger.com", ignoreCase = true)) {
                out += extractBloggerStreams(src, fullEpUrl, "animesonlinecc", "AnimesOnlineCC")
                if (out.isNotEmpty()) break
            }
        }
        return out.distinctBy { it.url }
    }

    private suspend fun resolveNineAnimeStreams(
        anime: AnimeItem,
        episode: AnimeEpisode,
    ): List<VideoStreamCandidate> {
        val cacheKey = "9anime:ep:${anime.id}:${episode.number}"
        http.cache.get<List<VideoStreamCandidate>>(cacheKey)?.let { return it }

        val base = "https://9anime.mov"
        val queryTitle = anime.titleEn?.takeIf { it.isNotBlank() } ?: anime.title
        val q = withContext(Dispatchers.IO) { URLEncoder.encode(queryTitle, "UTF-8") }
        val hdrs = mapOf("Referer" to "$base/", "Accept" to "application/json", "User-Agent" to KairoHttpClient.BROWSER_UA)
        val searchJson = http.getJsonDirect("$base/api/search?q=$q", headers = hdrs, timeoutMs = 4_500L)
        val bestSlug = AnimeFallbackParsers.parseNineAnimeSearchJson(searchJson).firstOrNull { (_, t) ->
            maxOf(
                TitleMatcher.similarity(queryTitle, t),
                TitleMatcher.similarity(anime.title, t),
            ) >= 0.68
        }?.first ?: return emptyList()

        val animeHtml = http.getTextDirect("$base/anime/$bestSlug", headers = mapOf("Referer" to "$base/", "User-Agent" to KairoHttpClient.BROWSER_UA), timeoutMs = 4_500L)
        val epPath = AnimeFallbackParsers.parseNineAnimeEpisodePath(animeHtml, episode.number) ?: return emptyList()
        val watchHtml = http.getTextDirect("$base$epPath", headers = mapOf("Referer" to "$base/anime/$bestSlug", "User-Agent" to KairoHttpClient.BROWSER_UA), timeoutMs = 4_500L)
        val embedUrl = AnimeFallbackParsers.parseNineAnimeEmbedUrl(watchHtml) ?: return emptyList()
        val embedBase = embedUrl.substringBefore("/v/").ifBlank { "https://cdn.9animez.to" }
        val embedHtml = http.getTextDirect(embedUrl, headers = mapOf("Referer" to "$base/", "User-Agent" to KairoHttpClient.BROWSER_UA), timeoutMs = 4_500L)
        val qualities = AnimeFallbackParsers.parseNineAnimeQualities(embedHtml)
        if (qualities.isEmpty()) return emptyList()

        val noRedirectClient = http.directOkHttp.newBuilder().followRedirects(false).build()
        val out = mutableListOf<VideoStreamCandidate>()
        for ((qName, path, type) in qualities.sortedByDescending { it.first.filter(Char::isDigit).toIntOrNull() ?: 0 }) {
            val streamReqUrl = if (path.startsWith("http")) path else "$embedBase$path"
            val workerUrl = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(streamReqUrl)
                        .get()
                        .header("Referer", embedUrl)
                        .header("User-Agent", KairoHttpClient.BROWSER_UA)
                        .build()
                    noRedirectClient.newCall(req).execute().use { res ->
                        res.header("Location")?.takeIf { it.startsWith("http") }
                    }
                }.getOrNull()
            } ?: continue
            out += VideoStreamCandidate(
                label = "9anime · $qName (SUB)",
                provider = "9anime",
                url = workerUrl,
                headers = emptyMap(),
                isHls = type == "hls" || workerUrl.contains(".m3u8", ignoreCase = true),
            )
            if (out.size >= 2) break
        }
        if (out.isNotEmpty()) {
            // 9anime worker URLs expire in ~25 min; keep cache <= 15 min
            http.cache.put(cacheKey, out, 15 * 60_000L)
        }
        return out
    }
}
