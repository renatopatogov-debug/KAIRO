package com.kairo.app.providers

import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.CineCategory
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.CineSeason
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ParsedRedeCanaisTitle(
    val title: String,
    val audioLabel: String?,
    val year: Int?,
    val quality: String?,
)

object RedeCanaisParser {
    const val DEFAULT_BASE_URL = "https://www.redecanais.is"

    val CATEGORIES = listOf(
        CineCategory("all", "Destaques", "/"),
        CineCategory("lancamentos", "Lançamentos", "/browse-filmes-lancamentos-videos-1-date.html"),
        CineCategory("filmes2026", "Filmes 2026", "/browse-filmes-de-2026-videos-1-date.html"),
        CineCategory("filmes2025", "Filmes 2025", "/browse-filmes-de-2025-videos-1-date.html"),
        CineCategory("dublados", "Dublados", "/browse-filmes-dublado-videos-1-date.html"),
        CineCategory("legendados", "Legendados", "/browse-filmes-legendado-videos-1-date.html"),
        CineCategory("netflix", "Séries · Netflix", "/browse-netflix-videos-1-date.html"),
        CineCategory("prime", "Séries · Prime", "/browse-amazon-prime-video-videos-1-date.html"),
        CineCategory("doramas", "Doramas", "/browse-doramas-videos-1-date.html"),
        CineCategory("desenhos", "Desenhos", "/browse-desenhos-videos-1-date.html"),
    )

    private val ANIME_CATEGORY_IDS = setOf("36", "76")

    private val BLOCKED_GENRE_LABELS = setOf(
        "filmes", "séries", "series", "animes", "desenhos", "doramas", "novelas",
        "lançamentos", "lancamentos", "dublado", "legendado", "nacional",
        "netflix", "amazon prime video", "discovery+", "lionsgate+", "apple tv+",
        "disney+", "globoplay", "hbo max", "paramount+",
    )

    private val CARD_LI_REGEX = Regex(
        """<li\b[^>]*class=["'][^"']*\bcol-[^"']*["'][^>]*>(.*?)</li>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val CARD_LINK_TITLE_FIRST = Regex(
        """<a\b[^>]*title=["']([^"']+)["'][^>]*href=["']([^"']*_[A-Za-z0-9]+\.html)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val CARD_LINK_HREF_FIRST = Regex(
        """<a\b[^>]*href=["']([^"']*_[A-Za-z0-9]+\.html)["'][^>]*title=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val IMG_SRC_REGEX = Regex(
        """<img\b[^>]*?(?:data-src|src)=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val CATEGORY_STR_REGEX = Regex("""category_str\s*:\s*["']([^"']+)["']""")
    private val TAXONOMY_BLOCK_REGEX = Regex(
        """<div\b[^>]*class=["'][^"']*rc-watch-taxonomy[^"']*["'][^>]*>(.*?)</div>|<dd\b[^>]*>(.*?/browse-[^<]*?.*?)</dd>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val BROWSE_LINK_REGEX = Regex(
        """<a\b[^>]+href=["']([^"']*?/browse-[^"']+)["'][^>]*>([^<]+)</a>""",
        RegexOption.IGNORE_CASE,
    )
    private val OG_IMAGE_REGEX = Regex(
        """<meta\b[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val JSON_LD_DESC_REGEX = Regex("\"description\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val OG_DESC_REGEX = Regex(
        """<meta\b[^>]*property=["']og:description["'][^>]*content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val IFRAME_XV_REGEX = Regex(
        """<iframe\b[^>]*src=["']([^"']*?/x/v/[^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val SEASON_OR_EP_TOKEN_REGEX = Regex(
        """(\d{1,2})\s*[ªº°]?\s*Temporada|<a\b[^>]*href=["']([^"']*?_[A-Za-z0-9]+\.html)["'][^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val TITLE_TAIL_REGEX = Regex(
        """^(.*?)(?:\s*\((Dublado|Legendado|Dual\s*[ÁA]udio|Nacional)\))?(?:\s*-\s*(\d{4}))?(?:\s*-\s*(\d{3,4}p|4K|HD))?$""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeBaseUrl(raw: String?): String {
        val trimmed = raw.orEmpty().trim().trimEnd('/')
        if (trimmed.isBlank()) return DEFAULT_BASE_URL
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return runCatching {
            val u = URI(withScheme)
            if (u.host.isNullOrBlank()) DEFAULT_BASE_URL else "${u.scheme}://${u.authority}".trimEnd('/')
        }.getOrDefault(DEFAULT_BASE_URL)
    }

    /** Rewrites `pageUrl` to use the currently configured base domain if the user updated mirrors in Settings. */
    fun rebaseToActiveHost(pageUrl: String, activeBaseUrl: String): String {
        val base = normalizeBaseUrl(activeBaseUrl)
        if (!pageUrl.startsWith("http", ignoreCase = true)) return resolveUrl(base, pageUrl)
        return runCatching {
            val uri = URI(pageUrl)
            val path = uri.rawPath.orEmpty().ifBlank { "/" }
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            "$base$path$query"
        }.getOrDefault(pageUrl)
    }

    fun resolveUrl(baseUrl: String, href: String): String {
        val clean = href.trim()
        if (clean.isEmpty()) return ""
        return when {
            clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true) -> clean
            clean.startsWith("//") -> "https:$clean"
            clean.startsWith("/") -> "${normalizeBaseUrl(baseUrl)}$clean"
            else -> "${normalizeBaseUrl(baseUrl)}/$clean"
        }
    }

    /**
     * RedeCanais proxies TMDB posters through `/tmdb/t/p/...`, which returns HTTP 403 to image
     * clients without browser cookies. Rewriting to the official TMDB image CDN loads them reliably.
     */
    fun normalizePosterUrl(baseUrl: String, rawUrl: String?): String? {
        val clean = rawUrl?.trim().orEmpty()
        if (clean.isEmpty() || clean.startsWith("data:", ignoreCase = true)) return null
        val resolved = resolveUrl(baseUrl, clean)
        val tmdbIdx = resolved.indexOf("/tmdb/t/p/", ignoreCase = true)
        if (tmdbIdx >= 0) {
            val tmdbSuffix = resolved.substring(tmdbIdx + "/tmdb".length)
            return "https://image.tmdb.org$tmdbSuffix"
        }
        return resolved
    }

    fun decodeHtmlEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        var out = raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&ordf;", "ª")
            .replace("&ordm;", "º")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&aacute;", "á")
            .replace("&Aacute;", "Á")
            .replace("&eacute;", "é")
            .replace("&Eacute;", "É")
            .replace("&iacute;", "í")
            .replace("&Iacute;", "Í")
            .replace("&oacute;", "ó")
            .replace("&Oacute;", "Ó")
            .replace("&uacute;", "ú")
            .replace("&Uacute;", "Ú")
            .replace("&atilde;", "ã")
            .replace("&Atilde;", "Ã")
            .replace("&otilde;", "õ")
            .replace("&Otilde;", "Õ")
            .replace("&acirc;", "â")
            .replace("&ecirc;", "ê")
            .replace("&ocirc;", "ô")
            .replace("&ccedil;", "ç")
            .replace("&Ccedil;", "Ç")

        out = Regex("""&#(\d+);""").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 32..0x10FFFF) code.toChar().toString() else m.value
        }
        out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 32..0x10FFFF) code.toChar().toString() else m.value
        }
        return out
    }

    fun extractUniqueId(pageUrl: String): String {
        val m = Regex("""_([A-Za-z0-9]{5,18})\.html""").find(pageUrl)
        return if (m != null) "rc_${m.groupValues[1]}" else "rc_${pageUrl.hashCode().toUInt()}"
    }

    fun parseTitleMeta(rawTitle: String): ParsedRedeCanaisTitle {
        val cleaned = decodeHtmlEntities(rawTitle)
            .replace(Regex("""\s+"""), " ")
            .trim()
        val match = TITLE_TAIL_REGEX.find(cleaned)
        if (match != null) {
            val title = match.groupValues[1].trim().ifBlank { cleaned }
            val audio = match.groupValues[2].trim().takeIf { it.isNotEmpty() }?.let { raw ->
                when {
                    raw.contains("dub", ignoreCase = true) -> "DUB"
                    raw.contains("leg", ignoreCase = true) -> "LEG"
                    raw.contains("nac", ignoreCase = true) -> "NAC"
                    else -> raw.uppercase()
                }
            }
            val year = match.groupValues[3].toIntOrNull()
            val quality = match.groupValues[4].trim().takeIf { it.isNotEmpty() }
            return ParsedRedeCanaisTitle(title = title, audioLabel = audio, year = year, quality = quality)
        }
        return ParsedRedeCanaisTitle(title = cleaned, audioLabel = null, year = null, quality = null)
    }

    fun parseCards(html: String, baseUrl: String): List<CineItem> {
        val base = normalizeBaseUrl(baseUrl)
        val out = LinkedHashMap<String, CineItem>()

        fun addCard(rawHref: String, rawTitle: String, rawImg: String?) {
            if (rawHref.contains("/browse-", ignoreCase = true) ||
                rawHref.contains("embed.php", ignoreCase = true) ||
                rawHref.contains("player3", ignoreCase = true)
            ) return
            val fullUrl = resolveUrl(base, rawHref)
            val id = extractUniqueId(fullUrl)
            if (out.containsKey(id)) return
            val meta = parseTitleMeta(rawTitle)
            if (meta.title.isBlank()) return
            val poster = normalizePosterUrl(base, rawImg)
            val isMovieGuess = !rawHref.contains("lista-de-episodios", ignoreCase = true) &&
                !rawHref.contains("-episodio-", ignoreCase = true)
            out[id] = CineItem(
                id = id,
                title = meta.title,
                pageUrl = fullUrl,
                posterUrl = poster,
                year = meta.year,
                audioLabel = meta.audioLabel,
                quality = meta.quality,
                isMovie = isMovieGuess,
            )
        }

        for (liMatch in CARD_LI_REGEX.findAll(html)) {
            val block = liMatch.groupValues[1]
            val linkHrefFirst = CARD_LINK_HREF_FIRST.find(block)
            val linkTitleFirst = if (linkHrefFirst == null) CARD_LINK_TITLE_FIRST.find(block) else null
            val href = linkHrefFirst?.groupValues?.get(1) ?: linkTitleFirst?.groupValues?.get(2) ?: continue
            val rawTitle = linkHrefFirst?.groupValues?.get(2) ?: linkTitleFirst?.groupValues?.get(1) ?: continue
            val img = IMG_SRC_REGEX.find(block)?.groupValues?.get(1)
            addCard(href, rawTitle, img)
        }

        if (out.isEmpty()) {
            for (m in CARD_LINK_HREF_FIRST.findAll(html)) {
                addCard(m.groupValues[1], m.groupValues[2], null)
            }
        }
        return out.values.toList()
    }

    /**
     * Checks whether a detail HTML page belongs to RedeCanais's Anime taxonomy.
     * Uses comma-delimited exact ID matching (`36` / `76`) so e.g. `376` is never confused with `36`.
     */
    fun isAnimeCategory(html: String): Boolean {
        val catStr = CATEGORY_STR_REGEX.find(html)?.groupValues?.get(1).orEmpty()
        if (catStr.isNotBlank()) {
            val ids = catStr.split(',').map { it.trim() }
            if (ids.any { it in ANIME_CATEGORY_IDS }) return true
        }
        for (taxMatch in TAXONOMY_BLOCK_REGEX.findAll(html)) {
            val block = taxMatch.groupValues[1].ifBlank { taxMatch.groupValues[2] }
            for (link in BROWSE_LINK_REGEX.findAll(block)) {
                val href = link.groupValues[1].lowercase()
                val label = decodeHtmlEntities(link.groupValues[2]).trim().lowercase()
                if (href.contains("/browse-animes") || href.contains("-animes-videos-") || label == "animes") {
                    return true
                }
            }
        }
        return false
    }

    fun parseDetail(html: String, baseUrl: String, fallback: CineItem): CineDetailData {
        val base = normalizeBaseUrl(baseUrl)
        val isAnime = isAnimeCategory(html)
        val poster = normalizePosterUrl(base, OG_IMAGE_REGEX.find(html)?.groupValues?.get(1))
            ?: normalizePosterUrl(base, fallback.posterUrl)

        val synopsis = extractSynopsis(html) ?: fallback.synopsis
        val genres = extractGenres(html).ifEmpty { fallback.genres }

        val iframeXv = extractIframePath(html)
        if (iframeXv != null) {
            val updatedItem = fallback.copy(
                posterUrl = poster,
                synopsis = synopsis,
                genres = genres,
                isMovie = true,
            )
            val singleEp = CineEpisode(
                id = "${fallback.id}_play",
                seasonNumber = 1,
                number = 1,
                title = updatedItem.title,
                pageUrl = rebaseToActiveHost(fallback.pageUrl, base),
                audioType = updatedItem.audioLabel ?: "DUB",
            )
            val recs = parseRecommendations(html, base, excludeId = fallback.id)
            return CineDetailData(
                item = updatedItem,
                seasons = listOf(CineSeason(1, "Filme")),
                episodes = listOf(singleEp),
                recommendations = recs,
                isAnimeTagged = isAnime,
            )
        }

        // Series / multi-episode page
        val decodedBody = decodeHtmlEntities(
            html.substringAfter("<body", html).substringBefore("id=\"vbRelatedSlider\"", html),
        )
        var currentSeason = 1
        val episodes = mutableListOf<CineEpisode>()
        val seenEpIds = HashSet<String>()
        val seasonCounters = HashMap<Int, Int>()

        val matches = SEASON_OR_EP_TOKEN_REGEX.findAll(decodedBody).toList()
        for (idx in matches.indices) {
            val m = matches[idx]
            val seasonHit = m.groupValues[1].toIntOrNull()
            if (seasonHit != null) {
                currentSeason = seasonHit.coerceAtLeast(1)
                continue
            }
            val rawHref = m.groupValues[2]
            val anchorText = m.groupValues[3].replace(Regex("""<[^>]+>"""), "").trim()
            if (rawHref.isBlank() ||
                rawHref.contains("/browse-", ignoreCase = true) ||
                rawHref.contains("lista-de-episodios", ignoreCase = true)
            ) continue

            val isLikelyEpisode = rawHref.contains("episodio", ignoreCase = true) ||
                anchorText.equals("Assistir", ignoreCase = true) ||
                anchorText.contains("Epis", ignoreCase = true)
            if (!isLikelyEpisode) continue

            val fullEpUrl = resolveUrl(base, rawHref)
            val epId = extractUniqueId(fullEpUrl)
            if (!seenEpIds.add(epId)) continue

            // Inspect short window before anchor for "Episódio 01 - Nome do Episódio -"
            val windowStart = (m.range.first - 220).coerceAtLeast(0)
            val preSnippet = decodedBody.substring(windowStart, m.range.first)
                .replace(Regex("""<[^>]+>"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()

            val epNumFromText = Regex("""Epis[óo]dio\s*0*(\d+)""", RegexOption.IGNORE_CASE)
                .findAll(preSnippet).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
            val epNumFromHref = Regex("""episodio-0*(\d+)""", RegexOption.IGNORE_CASE)
                .find(rawHref)?.groupValues?.get(1)?.toIntOrNull()
            val nextAuto = (seasonCounters[currentSeason] ?: 0) + 1
            val epNumber = epNumFromText ?: epNumFromHref ?: nextAuto
            seasonCounters[currentSeason] = maxOf(seasonCounters[currentSeason] ?: 0, epNumber)

            val epTitle = extractEpisodeTitle(preSnippet, anchorText)
            val epAudio = when {
                rawHref.contains("-leg-", ignoreCase = true) ||
                    rawHref.contains("-legendado", ignoreCase = true) ||
                    preSnippet.contains("Legendado", ignoreCase = true) -> "LEG"
                rawHref.contains("-dub-", ignoreCase = true) ||
                    rawHref.contains("-dublado", ignoreCase = true) ||
                    preSnippet.contains("Dublado", ignoreCase = true) -> "DUB"
                else -> fallback.audioLabel
            }

            episodes += CineEpisode(
                id = epId,
                seasonNumber = currentSeason,
                number = epNumber,
                title = epTitle,
                pageUrl = fullEpUrl,
                audioType = epAudio,
            )
        }

        val seasons = episodes
            .map { it.seasonNumber }
            .distinct()
            .sorted()
            .map { sNum -> CineSeason(sNum, "${sNum}ª Temporada") }

        val updatedItem = fallback.copy(
            posterUrl = poster,
            synopsis = synopsis,
            genres = genres,
            isMovie = false,
        )
        val recs = parseRecommendations(html, base, excludeId = fallback.id)
        return CineDetailData(
            item = updatedItem,
            seasons = seasons,
            episodes = episodes,
            recommendations = recs,
            isAnimeTagged = isAnime,
        )
    }

    private fun extractEpisodeTitle(preSnippet: String, anchorText: String): String? {
        val afterNum = Regex("""Epis[óo]dio\s*\d+\s*[-–:]\s*(.+)$""", RegexOption.IGNORE_CASE)
            .find(preSnippet)
            ?.groupValues?.get(1)
            ?.trim()
            ?.trimEnd('-', '–', ':', ' ')
            ?.takeIf { it.isNotBlank() && !it.equals("Assistir", ignoreCase = true) }
        if (afterNum != null) return afterNum
        return anchorText.takeIf {
            it.isNotBlank() && !it.equals("Assistir", ignoreCase = true) && it.length > 2
        }
    }

    private fun extractSynopsis(html: String): String? {
        val ld = JSON_LD_DESC_REGEX.find(html)?.groupValues?.get(1)
            ?.let { unescapeJsonString(it) }
            ?.let { decodeHtmlEntities(it) }
            ?.trim()
            ?.takeIf { it.length > 20 }
        if (ld != null) return ld

        return OG_DESC_REGEX.find(html)?.groupValues?.get(1)
            ?.let { decodeHtmlEntities(it) }
            ?.replace(Regex("""^.*?no RedeCanais Oficial\.\s*""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.takeIf { it.length > 15 }
    }

    private fun extractGenres(html: String): List<String> {
        val genres = mutableListOf<String>()
        for (taxMatch in TAXONOMY_BLOCK_REGEX.findAll(html)) {
            val block = taxMatch.groupValues[1].ifBlank { taxMatch.groupValues[2] }
            for (link in BROWSE_LINK_REGEX.findAll(block)) {
                val label = decodeHtmlEntities(link.groupValues[2]).trim()
                val lower = label.lowercase()
                if (label.isNotBlank() &&
                    !lower.startsWith("letra") &&
                    !lower.startsWith("filmes de") &&
                    lower !in BLOCKED_GENRE_LABELS &&
                    !genres.contains(label)
                ) {
                    genres += label
                }
            }
        }
        return genres.take(6)
    }

    private fun parseRecommendations(html: String, baseUrl: String, excludeId: String): List<CineItem> {
        val relatedSlice = html.substringAfter("pm-related", missingDelimiterValue = "")
        if (relatedSlice.isBlank()) return emptyList()
        return parseCards(relatedSlice, baseUrl).filter { it.id != excludeId }.take(12)
    }

    private fun unescapeJsonString(raw: String): String {
        val withControls = raw
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\n", "\n")
            .replace("\\r", "")
            .replace("\\t", " ")
        return Regex("""\\u([0-9a-fA-F]{4})""").replace(withControls) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
    }

    fun extractIframePath(html: String): String? =
        IFRAME_XV_REGEX.find(html)?.groupValues?.get(1)?.let { decodeHtmlEntities(it) }

    fun extractPlayTokenP(finalUrl: String): String? {
        val m = Regex("""[?&]p=([^&#]+)""").find(finalUrl) ?: return null
        return runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrDefault(m.groupValues[1])
    }

    fun parsePlayApiJson(rawJson: String, audioPref: AnimeAudioPref = AnimeAudioPref.ALL): List<VideoStreamCandidate> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val out = mutableListOf<VideoStreamCandidate>()
        val seenUrls = HashSet<String>()

        val sources = obj["sources"] as? JsonArray
        sources?.forEach { el ->
            val sObj = el as? JsonObject ?: return@forEach
            val src = sObj["src"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (src.startsWith("http") && seenUrls.add(src)) {
                val audio = sObj["audio"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                val label = sObj["label"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                    ?: audio?.let { "RedeCanais · $it" }
                    ?: "RedeCanais · MP4"
                out += VideoStreamCandidate(
                    label = label,
                    provider = "redecanais",
                    url = src,
                    isHls = src.contains(".m3u8", ignoreCase = true),
                )
            }
        }

        val fallbackSrc = obj["src"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (fallbackSrc.startsWith("http") && seenUrls.add(fallbackSrc)) {
            out += VideoStreamCandidate(
                label = "RedeCanais · MP4",
                provider = "redecanais",
                url = fallbackSrc,
                isHls = fallbackSrc.contains(".m3u8", ignoreCase = true),
            )
        }

        return when (audioPref) {
            AnimeAudioPref.DUB -> out.sortedByDescending { it.label.contains("DUB", ignoreCase = true) }
            AnimeAudioPref.LEG -> out.sortedByDescending { it.label.contains("LEG", ignoreCase = true) }
            AnimeAudioPref.ALL -> out
        }
    }
}

class CineProvider(private val http: KairoHttpClient) {

    /** Isolated cookie storage solely for RedeCanais `/x/v/` -> `rc_s` -> `/x/api/play/` resolution. */
    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val rcOkHttp = http.okHttp.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .cookieJar(
            object : CookieJar {
                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    if (cookies.isEmpty()) return
                    val list = cookieStore.getOrPut(url.host.lowercase()) { mutableListOf() }
                    synchronized(list) {
                        cookies.forEach { fresh ->
                            list.removeAll { it.name == fresh.name }
                            list.add(fresh)
                        }
                    }
                }

                override fun loadForRequest(url: HttpUrl): List<Cookie> {
                    val list = cookieStore[url.host.lowercase()] ?: return emptyList()
                    val now = System.currentTimeMillis()
                    return synchronized(list) {
                        list.removeAll { it.expiresAt < now }
                        list.toList()
                    }
                }
            },
        )
        .build()

    fun categories(): List<CineCategory> = RedeCanaisParser.CATEGORIES

    suspend fun loadCatalog(
        category: CineCategory,
        endpointOverride: String,
    ): List<CineItem> {
        val base = RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val cacheKey = "cine:cat:$base:${category.id}"
        return http.cached(cacheKey, 6 * 60_000L) {
            val rawItems = if (category.id == "all") {
                coroutineScope {
                    val paths = listOf(
                        "/browse-filmes-lancamentos-videos-1-date.html",
                        "/browse-filmes-de-2026-videos-1-date.html",
                        "/browse-doramas-videos-1-date.html",
                        "/browse-desenhos-videos-1-date.html",
                        "/",
                    )
                    paths.map { p ->
                        async {
                            runCatching {
                                RedeCanaisParser.parseCards(http.getText("$base$p"), base)
                            }.getOrDefault(emptyList())
                        }
                    }.awaitAll().flatten().distinctBy { it.id }.take(24)
                }
            } else {
                val p1Url = "$base${category.path}"
                val p2Path = category.path.replace("-1-date.html", "-2-date.html")
                coroutineScope {
                    val t1 = async { RedeCanaisParser.parseCards(http.getText(p1Url), base) }
                    val t2 = async {
                        if (p2Path != category.path) {
                            runCatching { RedeCanaisParser.parseCards(http.getText("$base$p2Path"), base) }
                                .getOrDefault(emptyList())
                        } else emptyList()
                    }
                    (t1.await() + t2.await()).distinctBy { it.id }.take(20)
                }
            }
            filterOutAnimes(rawItems, base)
        }.orEmpty()
    }

    suspend fun search(
        query: String,
        endpointOverride: String,
        limit: Int = 24,
    ): List<CineItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val base = RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(q, "UTF-8") }
        val cacheKey = "cine:search:$base:${q.lowercase()}"
        return http.cached(cacheKey, 4 * 60_000L) {
            val html = http.getText("$base/search.php?keywords=$encoded")
            val cards = RedeCanaisParser.parseCards(html, base)
            filterOutAnimes(cards, base).take(limit)
        }.orEmpty()
    }

    suspend fun fetchDetail(
        item: CineItem,
        endpointOverride: String,
    ): CineDetailData {
        val base = RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val targetUrl = RedeCanaisParser.rebaseToActiveHost(item.pageUrl, base)
        val cacheKey = "cine:detail:$base:${item.id}"
        http.cache.get<CineDetailData>(cacheKey)?.let { return it }

        val html = http.getText(targetUrl)
        val parsed = RedeCanaisParser.parseDetail(html, base, item.copy(pageUrl = targetUrl))
        http.cache.put(cacheKey, parsed, 12 * 60_000L)
        return parsed
    }

    /**
     * Excludes Anime items from Cine using the detail taxonomy check (`category_str` `36`/`76` or `/browse-animes`),
     * caching parsed details so opening any resulting item afterward is instant.
     */
    private suspend fun filterOutAnimes(items: List<CineItem>, baseUrl: String): List<CineItem> {
        if (items.isEmpty()) return emptyList()
        val sem = Semaphore(6)
        return coroutineScope {
            items.map { item ->
                async {
                    val detail = sem.withPermit {
                        withTimeoutOrNull(4_500L) {
                            runCatching { fetchDetail(item, baseUrl) }.getOrNull()
                        }
                    }
                    if (detail == null) {
                        item
                    } else if (detail.isAnimeTagged) {
                        null
                    } else {
                        detail.item
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun resolveStreamCandidates(
        pageUrl: String,
        endpointOverride: String,
        audioPref: AnimeAudioPref = AnimeAudioPref.ALL,
    ): List<VideoStreamCandidate> = withContext(Dispatchers.IO) {
        val base = RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val normalizedPage = RedeCanaisParser.rebaseToActiveHost(pageUrl, base)

        val pageHtml = http.getText(normalizedPage, headers = mapOf("Referer" to "$base/"))
        val iframePath = RedeCanaisParser.extractIframePath(pageHtml)
            ?: throw IllegalStateException("Player /x/v/ não encontrado nesta página.")
        val xvUrl = RedeCanaisParser.resolveUrl(base, iframePath)

        val xvReq = Request.Builder()
            .url(xvUrl)
            .get()
            .header("User-Agent", KairoHttpClient.BROWSER_UA)
            .header("Referer", normalizedPage)
            .header("Sec-Fetch-Dest", "iframe")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        val finalPlayerUrl = rcOkHttp.newCall(xvReq).execute().use { res ->
            val finalUrl = res.request.url.toString()
            if (!res.isSuccessful) {
                KairoDiagnosticLog.record("CINE", "Player /x/v/ HTTP ${res.code}")
                throw HttpException(res.code, "HTTP ${res.code} em $xvUrl")
            }
            res.body?.string()
            finalUrl
        }

        val tokenP = RedeCanaisParser.extractPlayTokenP(finalPlayerUrl)
            ?: throw IllegalStateException("Token de vídeo (?p=) ausente após redirect do player.")
        val encodedP = URLEncoder.encode(tokenP, "UTF-8").replace("+", "%20")
        val playApiUrl = "$base/x/api/play/$encodedP"

        val playReq = Request.Builder()
            .url(playApiUrl)
            .get()
            .header("User-Agent", KairoHttpClient.BROWSER_UA)
            .header("Referer", finalPlayerUrl)
            .header("Accept", "application/json, text/plain, */*")
            .header("Sec-Fetch-Dest", "empty")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Site", "same-origin")
            .build()

        val jsonBody = rcOkHttp.newCall(playReq).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                KairoDiagnosticLog.record("CINE", "/x/api/play/ HTTP ${res.code}")
                throw HttpException(res.code, "HTTP ${res.code} em $playApiUrl", body)
            }
            body
        }

        RedeCanaisParser.parsePlayApiJson(jsonBody, audioPref)
    }
}
