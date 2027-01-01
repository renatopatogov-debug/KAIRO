package com.kairo.app.providers

import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.executeCancellable
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.CineCategory
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.CineSeason
import com.kairo.app.model.VideoStreamCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

data class ParsedRedeCanaisTitle(
    val title: String,
    val audioLabel: String?,
    val year: Int?,
    val quality: String?,
)

data class CineExternalMetadata(
    val originalTitle: String? = null,
    val synopsis: String? = null,
    val runtimeMinutes: Int? = null,
    val castSummary: String? = null,
    val director: String? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
    val year: Int? = null,
    val imdbId: String? = null,
)

object RedeCanaisParser {
    const val DEFAULT_BASE_URL = "https://www.redecanais.am"

    val MIRROR_BASE_URLS = listOf(
        "https://www.redecanais.am",
        "https://agenda-cultural-sul.pages.dev",
        "https://www.redecanais.ca",
        "https://www.redecanais.is",
    )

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

    private val PLATFORM_LABELS = setOf(
        "netflix", "amazon prime video", "discovery+", "lionsgate+", "apple tv+",
        "disney+", "globoplay", "hbo max", "paramount+",
    )

    private val CARD_LI_REGEX = Regex(
        """<li\b[^>]*class=["'][^"']*\bcol-[^"']*["'][^>]*>(.*?)</li>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val CAPTION_LINK_REGEX = Regex(
        """<h3[^>]*>\s*<a\b[^>]*href=["']([^"']*_[A-Za-z0-9]+\.html)["'][^>]*?(?:title=["']([^"']+)["'])?[^>]*>(.*?)</a>""",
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

    private val IMG_ALT_REGEX = Regex(
        """<img\b[^>]*?alt=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val CATEGORY_STR_REGEX = Regex("""category_str\s*:\s*["']([^"']+)["']""")
    private val TAXONOMY_BLOCK_REGEX = Regex(
        """<div\b[^>]*class=["'][^"']*rc-watch-taxonomy[^"']*["'][^>]*>(.*?)</div>|<dd\b[^>]*>((?:(?!</dd>).)*?/browse-(?:(?!</dd>).)*)</dd>""",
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

    fun extractOrigin(rawUrl: String?): String? {
        val clean = rawUrl?.trim().orEmpty()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return runCatching {
            val u = URI(clean)
            if (u.host.isNullOrBlank()) null else "${u.scheme}://${u.authority}".trimEnd('/')
        }.getOrNull()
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
            // Prefer <h3><a> inside .caption because RedeCanais related cards sometimes put the current page's title on the thumbnail <a class="rc-recommendation-link">
            val captionLink = CAPTION_LINK_REGEX.find(block)
            val linkHrefFirst = if (captionLink == null) CARD_LINK_HREF_FIRST.find(block) else null
            val linkTitleFirst = if (captionLink == null && linkHrefFirst == null) CARD_LINK_TITLE_FIRST.find(block) else null
            val href = captionLink?.groupValues?.get(1)
                ?: linkHrefFirst?.groupValues?.get(1)
                ?: linkTitleFirst?.groupValues?.get(2)
                ?: continue
            val imgAlt = IMG_ALT_REGEX.find(block)?.groupValues?.get(1)?.trim()
            val rawTitle = captionLink?.let { m ->
                m.groupValues[2].trim().ifBlank { m.groupValues[3].replace(Regex("""<[^>]+>"""), "").trim() }
            }?.takeIf { it.isNotBlank() }
                ?: imgAlt?.takeIf { it.isNotBlank() }
                ?: linkHrefFirst?.groupValues?.get(2)
                ?: linkTitleFirst?.groupValues?.get(1)
                ?: continue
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
        val platforms = extractPlatforms(html).ifEmpty { fallback.platforms }

        val iframeXv = extractIframePath(html)
        if (iframeXv != null) {
            val updatedItem = fallback.copy(
                posterUrl = poster,
                synopsis = synopsis,
                genres = genres,
                platforms = platforms,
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
            platforms = platforms,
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
            ?.let(::cleanEpisodeTitle)
            ?.takeIf { it.isNotBlank() && !it.equals("Assistir", ignoreCase = true) }
        if (afterNum != null) return afterNum
        return cleanEpisodeTitle(anchorText).takeIf {
            it.isNotBlank() && !it.equals("Assistir", ignoreCase = true) && it.length > 2
        }
    }

    private val EPISODE_TITLE_JUNK_REGEX = Regex("""\s*[-–|]\s*Assistir\b.*$""", RegexOption.IGNORE_CASE)

    /** "Offred - Assistir Episódio Online" → "Offred" (o sufixo vem do texto do link do site). */
    fun cleanEpisodeTitle(raw: String): String =
        raw.replace(EPISODE_TITLE_JUNK_REGEX, "").trim().trimEnd('-', '–', ':', '|', ' ')

    private fun extractSynopsis(html: String): String? {
        val ld = JSON_LD_DESC_REGEX.find(html)?.groupValues?.get(1)
            ?.let { unescapeJsonString(it) }
            ?.let { decodeHtmlEntities(it) }
            ?.trim()
            ?.takeIf { it.length > 20 }
        if (ld != null) return ld

        val og = OG_DESC_REGEX.find(html)?.groupValues?.get(1)
            ?.let { decodeHtmlEntities(it) }
            ?.replace(Regex("""^.*?no RedeCanais Oficial\.\s*""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.takeIf { it.length > 15 }
        if (og != null) return og

        val beforeTax = html.substringBefore("rc-watch-taxonomy", missingDelimiterValue = "")
        if (beforeTax.isNotBlank()) {
            val tail = beforeTax.takeLast(1200)
                .substringAfterLast("<div class=\"clearfix\"></div>", missingDelimiterValue = "")
                .replace(Regex("""<[^>]+>"""), " ")
                .replace(Regex("""\s+"""), " ")
                .let { decodeHtmlEntities(it).trim() }
            if (tail.length > 25 && !tail.contains("Gostos", ignoreCase = true)) return tail
        }
        return null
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

    private fun extractPlatforms(html: String): List<String> {
        val out = mutableListOf<String>()
        for (taxMatch in TAXONOMY_BLOCK_REGEX.findAll(html)) {
            val block = taxMatch.groupValues[1].ifBlank { taxMatch.groupValues[2] }
            for (link in BROWSE_LINK_REGEX.findAll(block)) {
                val label = decodeHtmlEntities(link.groupValues[2]).trim()
                if (label.lowercase() in PLATFORM_LABELS && !out.contains(label)) {
                    out += label
                }
            }
        }
        return out.take(4)
    }

    private fun parseRecommendations(html: String, baseUrl: String, excludeId: String): List<CineItem> {
        // RedeCanais puts `#pm-related` CSS rules inside <head>, so match the actual body container `rc-watch-related`
        val relatedSlice = html.substringAfter("rc-watch-related", missingDelimiterValue = "")
            .ifBlank { html.substringAfter("id=\"pm-related\"", missingDelimiterValue = "") }
        if (relatedSlice.isBlank()) return emptyList()
        val section = relatedSlice.substringBefore("container-footer", missingDelimiterValue = relatedSlice)
        return parseCards(section, baseUrl).filter { it.id != excludeId }.take(12)
    }

    /**
     * Variantes de título para consultar IMDb/TVMaze/Cinemeta:
     * prioriza o título original (se conhecido) e inclui a parte principal antes de `:` / ` - ` / ` – `
     * para títulos brasileiros com subtítulo (ex.: "Gravity Falls: Um Verão de Mistérios" -> "Gravity Falls").
     */
    fun imdbLookupQueries(title: String, originalTitle: String? = null): List<String> {
        val out = LinkedHashSet<String>()
        fun addVariants(raw: String?) {
            val clean = YouTubeMovieMatcher.cleanTitle(raw.orEmpty())
            if (clean.length >= 2) out += clean
            val main = clean.substringBefore(':').substringBefore(" - ").substringBefore(" – ").trim()
            if (main.length >= 2 && !main.equals(clean, ignoreCase = true)) out += main
        }
        addVariants(originalTitle)
        addVariants(title)
        return out.toList()
    }

    fun parseImdbSuggestionJson(
        rawJson: String,
        title: String,
        year: Int?,
        isMovie: Boolean,
    ): CineExternalMetadata? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val arr = obj["d"] as? JsonArray ?: return null
        val titleVariants = imdbLookupQueries(title)
        var bestScore = -1.0
        var best: CineExternalMetadata? = null
        for ((index, el) in arr.withIndex()) {
            val c = el as? JsonObject ?: continue
            val id = c["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!id.startsWith("tt")) continue
            val candTitle = c["l"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val candYear = c["y"]?.jsonPrimitive?.intOrNull
            val qid = c["qid"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val typeMatch = if (isMovie) qid == "movie" || qid == "tvmovie" else qid.contains("series") || qid == "tvminiseries"

            val sim = titleVariants.maxOfOrNull { TitleMatcher.similarity(it, candTitle) }
                ?: TitleMatcher.similarity(title, candTitle)
            // Curtas só entram com título praticamente idêntico: um curta com nome parecido
            // ("O Conto da Perda") não pode virar a ficha de uma série ("O Conto da Aia").
            if (qid == "short" && sim < 0.9) continue
            if (qid.isNotEmpty() && !typeMatch && qid != "short") continue
            if (year != null && candYear != null && abs(year - candYear) > 2 && sim < 0.85) continue
            if (sim < 0.35 && (year == null || candYear != year)) continue
            val yearBonus = if (year != null && candYear != null && abs(year - candYear) <= 1) 0.35 else 0.0
            // O IMDb já ordena por relevância/popularidade: o primeiro resultado tem um empurrão,
            // o que acerta títulos brasileiros cujo nome original em inglês é bem diferente.
            val rankBonus = if (index == 0) 0.2 else 0.0
            val score = sim + yearBonus + rankBonus + (if (typeMatch) 0.1 else 0.0)
            if (score > bestScore) {
                bestScore = score
                best = CineExternalMetadata(
                    originalTitle = candTitle.takeIf { !it.equals(title, ignoreCase = true) },
                    castSummary = c["s"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
                    year = candYear,
                    imdbId = id,
                )
            }
        }
        return best
    }

    fun parseItunesMovieJson(
        rawJson: String,
        title: String,
        year: Int?,
    ): CineExternalMetadata? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val arr = obj["results"] as? JsonArray ?: return null
        var bestScore = -1.0
        var best: CineExternalMetadata? = null
        for (el in arr) {
            val c = el as? JsonObject ?: continue
            val trackName = c["trackName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val candYear = c["releaseDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
            val sim = TitleMatcher.similarity(title, trackName)
            if (sim < 0.55) continue
            if (year != null && candYear != null && abs(year - candYear) > 2) continue
            val score = sim + (if (year != null && candYear == year) 0.25 else 0.0)
            if (score > bestScore) {
                bestScore = score
                val desc = (c["longDescription"] ?: c["shortDescription"])?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.length > 20 }
                val mins = c["trackTimeMillis"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    ?.let { (it / 60_000L).toInt() }
                    ?.takeIf { it in 20..400 }
                val genre = c["primaryGenreName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                best = CineExternalMetadata(
                    synopsis = desc,
                    director = c["artistName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
                    runtimeMinutes = mins,
                    genres = listOfNotNull(genre),
                    year = candYear,
                )
            }
        }
        return best
    }

    fun parseTvMazeShowJson(
        rawJson: String,
        title: String,
        year: Int?,
    ): CineExternalMetadata? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val candYear = obj["premiered"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
        val sim = imdbLookupQueries(title).maxOfOrNull { TitleMatcher.similarity(it, name) }
            ?: TitleMatcher.similarity(title, name)
        if (sim < 0.45 && (year == null || candYear != year)) return null
        val rating = (obj["rating"] as? JsonObject)?.get("average")?.jsonPrimitive?.doubleOrNull
        val mins = (obj["averageRuntime"] ?: obj["runtime"])?.jsonPrimitive?.intOrNull?.takeIf { it in 5..300 }
        val genres = (obj["genres"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() }.orEmpty()
        val imdbId = (obj["externals"] as? JsonObject)?.get("imdb")?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.startsWith("tt") }
        val rawSummary = obj["summary"]?.jsonPrimitive?.contentOrNull.orEmpty()
            .replace(Regex("""<[^>]+>"""), " ")
            .replace(Regex("""\s+"""), " ")
            .let { decodeHtmlEntities(it).trim() }
            .takeIf { it.length > 25 }
        return CineExternalMetadata(
            originalTitle = name.takeIf { !it.equals(title, ignoreCase = true) },
            rating = rating,
            runtimeMinutes = mins,
            genres = genres,
            synopsis = rawSummary,
            year = candYear,
            imdbId = imdbId,
        )
    }

    fun parseWikiSummaryJson(
        rawJson: String,
        title: String,
        year: Int?,
        originalTitle: String?,
    ): CineExternalMetadata? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val wikiTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val desc = obj["description"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
        val extract = obj["extract"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (extract.length < 30) return null

        val combined = "$desc ${extract.lowercase()}"
        val looksMedia = listOf(
            "filme", "série", "serie", "telenovela", "dorama", "minissérie", "minisserie",
            "animação", "animacao", "sitcom", "longa-metragem", "documentário", "documentario",
        ).any { combined.contains(it) } || (year != null && combined.contains(year.toString()))
        if (!looksMedia) return null

        val cleanWikiTitle = wikiTitle.replace(Regex("""\s*\([^)]*\)\s*$"""), "").trim()
        val bestSim = maxOf(
            TitleMatcher.similarity(title, cleanWikiTitle),
            originalTitle?.let { TitleMatcher.similarity(it, cleanWikiTitle) } ?: 0.0,
        )
        if (bestSim < 0.45) return null
        return CineExternalMetadata(synopsis = extract)
    }

    fun imdbSuggestionPrefix(query: String): String {
        val norm = Normalizer.normalize(query.trim(), Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase()
        val first = norm.firstOrNull { it in 'a'..'z' || it in '0'..'9' } ?: 'x'
        return first.toString()
    }

    /** Parses `v3-cinemeta.strem.io/meta/{movie|series}/{imdbId}.json` payload. */
    fun parseCinemetaJson(rawJson: String): CineExternalMetadata? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val meta = root["meta"] as? JsonObject ?: return null
        val rating = meta["imdbRating"]?.jsonPrimitive?.contentOrNull?.trim()?.toDoubleOrNull()
        val runtime = meta["runtime"]?.jsonPrimitive?.contentOrNull?.let { raw ->
            Regex("""(\d{1,3})""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
        }?.takeIf { it in 10..400 }
        val cast = (meta["cast"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(4)
            ?.joinToString(", ")
            ?.takeIf { it.isNotEmpty() }
        val director = (meta["director"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(2)
            ?.joinToString(", ")
            ?.takeIf { it.isNotEmpty() }
        val genres = (meta["genre"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(5)
            .orEmpty()
        val desc = meta["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length > 20 }
        val originalTitle = meta["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return CineExternalMetadata(
            originalTitle = originalTitle,
            synopsis = desc,
            runtimeMinutes = runtime,
            castSummary = cast,
            director = director,
            rating = rating,
            genres = genres,
        )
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

    fun parsePlenofluTokenAndIds(html: String): Pair<String, List<String>>? {
        val token = Regex("""player_token["']?\s*[:=]\s*["']([^"']+)["']""")
            .find(html)?.groupValues?.get(1)
            ?: Regex("""name=["']player_token["']\s+value=["']([^"']+)["']""")
                .find(html)?.groupValues?.get(1)
            ?: return null
        val ids = Regex("""data-id=["'](dyn:[^"']+)["']""")
            .findAll(html)
            .map { it.groupValues[1] }
            .distinct()
            .sortedByDescending { it.endsWith(":vaiquecol", ignoreCase = true) }
            .toList()
        if (ids.isEmpty()) return null
        return token to ids
    }

    fun decodeBase64Text(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty()) return ""
        return runCatching {
            String(Base64.getDecoder().decode(clean), Charsets.UTF_8)
        }.getOrElse {
            runCatching { String(Base64.getUrlDecoder().decode(clean), Charsets.UTF_8) }.getOrDefault("")
        }
    }

    fun extractFirePlayerHash(html: String): String? = extractFirePlayerHashes(html).firstOrNull()

    /**
     * Hashes candidatos do FirePlayer, do mais provável ao menos provável.
     *
     * O vaiquecol esconde a chamada `FirePlayer("hash", …)` num script ofuscado (packer de Dean
     * Edwards) cujo dicionário também traz o ID do arquivo de vídeo — outro valor de 32 hex que o
     * servidor recusa ("Vídeo indisponível"). Por isso o script é desempacotado e o hash da chamada
     * real vem primeiro; os demais ficam como reserva.
     */
    fun extractFirePlayerHashes(html: String): List<String> {
        val out = LinkedHashSet<String>()
        FIRE_PLAYER_CALL_REGEX.find(html)?.groupValues?.get(1)?.let { out += it.lowercase() }

        val packer = PACKER_REGEX.find(html)
        if (packer != null) {
            val payload = packer.groupValues[1]
            val radix = packer.groupValues[2].toIntOrNull() ?: 0
            val dict = packer.groupValues[4].split('|')
            unpackDeanEdwards(payload, radix, dict)
                ?.let { FIRE_PLAYER_CALL_REGEX.find(it)?.groupValues?.get(1) }
                ?.let { out += it.lowercase() }
            dict.filter { HEX32_REGEX.matches(it) }.forEach { out += it.lowercase() }
        }
        return out.toList()
    }

    private val FIRE_PLAYER_CALL_REGEX = Regex("""FirePlayer\(\s*\\?["']([0-9a-fA-F]{32})""")
    private val PACKER_REGEX = Regex(
        """eval\(function\(p,a,c,k,e,d\)\{.*?\}\('(.*?)',(\d+),(\d+),'(.*?)'\.split\('\|'\)""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )
    private val HEX32_REGEX = Regex("^[0-9a-fA-F]{32}$")
    private val WORD_REGEX = Regex("""\b\w+\b""")
    private const val PACKER_DIGITS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    /** Desfaz o packer `p,a,c,k,e,d`: cada palavra do código é um índice em base [radix] no dicionário. */
    fun unpackDeanEdwards(payload: String, radix: Int, dict: List<String>): String? {
        if (radix !in 2..62 || dict.isEmpty()) return null
        return WORD_REGEX.replace(payload) { m ->
            val word = m.value
            var n = 0L
            for (ch in word) {
                val v = PACKER_DIGITS.indexOf(ch)
                if (v < 0 || v >= radix) return@replace word
                n = n * radix + v
                if (n > Int.MAX_VALUE) return@replace word
            }
            dict.getOrNull(n.toInt())?.takeIf { it.isNotEmpty() } ?: word
        }
    }

    fun parseFirePlayerGetVideoJson(rawJson: String): VideoStreamCandidate? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val url = obj["securedLink"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
            ?: obj["videoSource"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
            ?: return null
        val isHls = obj["hls"]?.jsonPrimitive?.contentOrNull?.equals("true", ignoreCase = true) == true ||
            url.contains(".m3u8", ignoreCase = true)
        return VideoStreamCandidate(
            label = if (isHls) "Plenoflu · HLS Multi" else "Plenoflu · MP4",
            provider = "plenoflu",
            url = url,
            headers = mapOf(
                "Referer" to "https://vaiquecol.com/",
                "User-Agent" to KairoHttpClient.BROWSER_UA,
            ),
            isHls = isHls,
        )
    }
}

/**
 * Política de agilidade do Cine: cooldown de espelhos caídos e corrida paralela (first-valid-wins)
 * com cancelamento imediato das chamadas mais lentas.
 */
object RedeCanaisMirrorPolicy {
    const val MIRROR_COOLDOWN_MS = 2 * 60_000L
    const val REQUEST_TIMEOUT_MS = 5_000L
    const val COMPLEMENTARY_CATALOG_TIMEOUT_MS = 3_000L
    const val PLUTO_SEARCH_TIMEOUT_MS = 2_000L
    const val IMDB_RESOLVE_TIMEOUT_MS = 3_200L

    /**
     * Prioriza espelhos fora de cooldown; se todos falharam recentemente, retorna todos na ordem
     * original para ainda tentar recuperação quando a rede voltar.
     */
    fun prioritizeMirrors(
        candidates: List<String>,
        failedUntilMs: Map<String, Long>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<String> {
        val distinct = candidates.distinct()
        val healthy = distinct.filter { (failedUntilMs[it] ?: 0L) <= nowMs }
        return healthy.ifEmpty { distinct }
    }

    /**
     * Dispara [tasks] em paralelo e retorna assim que a primeira produzir um valor aceito por
     * [accept], cancelando imediatamente as demais coroutines (e seus sockets OkHttp).
     */
    suspend fun <T> raceFirstMatching(
        tasks: List<suspend () -> T>,
        accept: (T) -> Boolean,
    ): T? {
        if (tasks.isEmpty()) return null
        if (tasks.size == 1) {
            return try {
                tasks.first().invoke().takeIf(accept)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                null
            }
        }
        val winner = CompletableDeferred<T?>()
        val remaining = AtomicInteger(tasks.size)
        return coroutineScope {
            val jobs = tasks.map { task ->
                launch {
                    val value = try {
                        task()
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Exception) {
                        null
                    }
                    if (value != null && accept(value)) {
                        winner.complete(value)
                    } else if (remaining.decrementAndGet() == 0) {
                        winner.complete(null)
                    }
                }
            }
            val result = winner.await()
            jobs.forEach { it.cancel() }
            result
        }
    }
}

class CineProvider(private val http: KairoHttpClient) {

    /** Isolated cookie storage solely for RedeCanais session & `/x/v/` -> `rc_s` -> `/x/api/play/` resolution. */
    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val mirrorFailedUntil = ConcurrentHashMap<String, Long>()
    private val catalogSem = Semaphore(4)
    @Volatile
    private var discoveredLiveBaseUrl: String? = null

    private val rcOkHttp = http.okHttp.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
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

    /** Cliente com timeouts mais curtos para a cadeia Plenoflu/Vaiquecol (evita espera de 15 s por erro). */
    private val plenoOkHttp = http.okHttp.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun categories(): List<CineCategory> = RedeCanaisParser.CATEGORIES + PlutoTvSource.CATEGORY

    fun resetSessionHost() {
        discoveredLiveBaseUrl = null
        mirrorFailedUntil.clear()
        cookieStore.clear()
    }

    private fun candidateBases(endpointOverride: String): List<String> {
        val list = mutableListOf<String>()
        if (endpointOverride.isNotBlank()) {
            list += RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        }
        discoveredLiveBaseUrl?.let { list += it }
        list += RedeCanaisParser.DEFAULT_BASE_URL
        list += RedeCanaisParser.MIRROR_BASE_URLS
        return list.distinct()
    }

    private fun rememberLiveHost(finalUrl: String) {
        val origin = RedeCanaisParser.extractOrigin(finalUrl) ?: return
        val lower = origin.lowercase()
        if (!lower.contains("pages.dev") && !lower.contains("challenges.cloudflare.com")) {
            discoveredLiveBaseUrl = origin
        }
    }

    private suspend fun rcGetTextWithFinalUrl(
        url: String,
        referer: String? = null,
        timeoutMs: Long = RedeCanaisMirrorPolicy.REQUEST_TIMEOUT_MS,
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val client = if (timeoutMs != 7_000L) {
            rcOkHttp.newBuilder()
                .connectTimeout(timeoutMs.coerceAtMost(3_500L), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            rcOkHttp
        }
        val rb = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", KairoHttpClient.BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
        if (!referer.isNullOrBlank()) rb.header("Referer", referer)
        val call = client.newCall(rb.build())
        val job = currentCoroutineContext()[Job]
        try {
            call.executeCancellable(job) { res ->
                val finalUrl = res.request.url.toString()
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val isCfChallenge = res.header("Cf-Mitigated")?.contains("challenge", ignoreCase = true) == true ||
                        body.contains("Just a moment...", ignoreCase = true)
                    val msg = if (isCfChallenge) {
                        "Cloudflare challenge (${res.code}) em $url"
                    } else {
                        "HTTP ${res.code} em $url"
                    }
                    KairoDiagnosticLog.record(
                        "CINE",
                        "GET ${res.code} ${KairoDiagnosticLog.hostSummary(url)}${if (isCfChallenge) " [CF-Challenge]" else ""}",
                    )
                    throw HttpException(res.code, msg, body)
                }
                rememberLiveHost(finalUrl)
                finalUrl to body
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    private suspend fun <T> withMirrorFailover(
        endpointOverride: String,
        block: suspend (base: String) -> T,
    ): T {
        val candidates = RedeCanaisMirrorPolicy.prioritizeMirrors(
            candidateBases(endpointOverride),
            mirrorFailedUntil,
        )
        if (candidates.isEmpty()) {
            throw IllegalStateException("Nenhum espelho do RedeCanais disponível.")
        }
        // 1) Tenta primeiro o espelho principal/descoberto (zero tráfego extra quando está saudável).
        val primary = candidates.first()
        var firstErr: Throwable? = null
        try {
            val result = block(primary)
            mirrorFailedUntil.remove(primary)
            return result
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            firstErr = e
            mirrorFailedUntil[primary] = System.currentTimeMillis() + RedeCanaisMirrorPolicy.MIRROR_COOLDOWN_MS
        }

        // 2) Se o principal falhou, corre os espelhos reserva em paralelo — o primeiro que responder vence.
        val backups = candidates.drop(1)
        if (backups.isNotEmpty()) {
            val winner = RedeCanaisMirrorPolicy.raceFirstMatching(
                tasks = backups.map { base ->
                    suspend {
                        try {
                            val value = block(base)
                            mirrorFailedUntil.remove(base)
                            Result.success(value)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            mirrorFailedUntil[base] = System.currentTimeMillis() + RedeCanaisMirrorPolicy.MIRROR_COOLDOWN_MS
                            Result.failure(e)
                        }
                    }
                },
                accept = { it.isSuccess },
            )
            winner?.getOrNull()?.let { return it }
        }
        throw (firstErr ?: IllegalStateException("Nenhum espelho do RedeCanais respondeu."))
    }

    /**
     * Catálogo do RedeCanais; se ele falhar ou vier vazio, cai para o [CinemetaFallback]
     * (outro operador, vídeo via Plenoflu/vaiquecol).
     */
    suspend fun loadCatalog(
        category: CineCategory,
        endpointOverride: String,
    ): List<CineItem> {
        if (category.id == PlutoTvSource.CATEGORY_ID) return loadPlutoCatalog()
        val primary = attempt { loadRedeCanaisCatalog(category, endpointOverride) }
        primary.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        val fallback = attempt { loadCinemetaCatalog(category) }.getOrNull().orEmpty()
        if (fallback.isNotEmpty()) {
            KairoDiagnosticLog.record("CINE", "RedeCanais indisponível · catálogo '${category.id}' via Cinemeta (${fallback.size})")
            return fallback
        }
        primary.exceptionOrNull()?.let { throw it }
        return emptyList()
    }

    private suspend fun loadRedeCanaisCatalog(
        category: CineCategory,
        endpointOverride: String,
    ): List<CineItem> {
        val normalizedKeyBase = if (endpointOverride.isBlank()) "auto" else RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val cacheKey = "cine:cat:$normalizedKeyBase:${category.id}"
        return http.cached(cacheKey, 6 * 60_000L) {
            val rawItems = if (category.id == "all") {
                val (activeBase, firstCards) = withMirrorFailover(endpointOverride) { base ->
                    val (finalUrl, html) = rcGetTextWithFinalUrl("$base/browse-filmes-lancamentos-videos-1-date.html", referer = "$base/")
                    val liveBase = RedeCanaisParser.extractOrigin(finalUrl) ?: base
                    liveBase to RedeCanaisParser.parseCards(html, liveBase)
                }
                val complementary = listOf(
                    "/browse-filmes-de-2026-videos-1-date.html",
                    "/browse-doramas-videos-1-date.html",
                    "/browse-desenhos-videos-1-date.html",
                    "/",
                )
                // Teto de 3 s nas prateleiras extras: nunca trava a abertura da aba quando Lançamentos já respondeu.
                val extraCards = withTimeoutOrNull(RedeCanaisMirrorPolicy.COMPLEMENTARY_CATALOG_TIMEOUT_MS) {
                    coroutineScope {
                        complementary.map { path ->
                            async {
                                catalogSem.withPermit {
                                    attempt {
                                        val (finalUrl, html) = rcGetTextWithFinalUrl(
                                            "$activeBase$path",
                                            referer = "$activeBase/",
                                            timeoutMs = RedeCanaisMirrorPolicy.COMPLEMENTARY_CATALOG_TIMEOUT_MS,
                                        )
                                        val cardBase = RedeCanaisParser.extractOrigin(finalUrl) ?: activeBase
                                        RedeCanaisParser.parseCards(html, cardBase)
                                    }.getOrDefault(emptyList())
                                }
                            }
                        }.awaitAll().flatten()
                    }
                }.orEmpty()
                (firstCards + extraCards).distinctBy { it.id }.take(24)
            } else {
                val (activeBase, p1Cards) = withMirrorFailover(endpointOverride) { base ->
                    val (finalUrl, html) = rcGetTextWithFinalUrl("$base${category.path}", referer = "$base/")
                    val liveBase = RedeCanaisParser.extractOrigin(finalUrl) ?: base
                    liveBase to RedeCanaisParser.parseCards(html, liveBase)
                }
                val p2Path = category.path.replace("-1-date.html", "-2-date.html")
                val p2Cards = if (p2Path != category.path) {
                    withTimeoutOrNull(RedeCanaisMirrorPolicy.COMPLEMENTARY_CATALOG_TIMEOUT_MS) {
                        attempt {
                            val (finalUrl, html) = rcGetTextWithFinalUrl(
                                "$activeBase$p2Path",
                                referer = "$activeBase/",
                                timeoutMs = RedeCanaisMirrorPolicy.COMPLEMENTARY_CATALOG_TIMEOUT_MS,
                            )
                            val cardBase = RedeCanaisParser.extractOrigin(finalUrl) ?: activeBase
                            RedeCanaisParser.parseCards(html, cardBase)
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
                (p1Cards + p2Cards).distinctBy { it.id }.take(20)
            }
            filterOutAnimesFast(rawItems)
        }.orEmpty()
    }

    /** Busca no RedeCanais; sem resultado (ou fora do ar), procura no [CinemetaFallback]. */
    suspend fun search(
        query: String,
        endpointOverride: String,
        limit: Int = 24,
    ): List<CineItem> {
        if (query.isBlank()) return emptyList()
        // O Pluto TV roda em paralelo com teto curto (2 s) para nunca segurar resultados já prontos.
        return coroutineScope {
            val pluto = async {
                withTimeoutOrNull(RedeCanaisMirrorPolicy.PLUTO_SEARCH_TIMEOUT_MS) {
                    attempt { searchPluto(query) }.getOrNull().orEmpty().take(PLUTO_SEARCH_EXTRA)
                }.orEmpty()
            }
            val primary = attempt { searchRedeCanais(query, endpointOverride, limit) }
            val main = primary.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: attempt { searchCinemeta(query, limit) }.getOrNull().orEmpty()
            val merged = (main + pluto.await()).distinctBy { it.id }
            if (merged.isEmpty()) primary.exceptionOrNull()?.let { throw it }
            merged
        }
    }

    private suspend fun searchRedeCanais(
        query: String,
        endpointOverride: String,
        limit: Int,
    ): List<CineItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(q, "UTF-8") }
        val normalizedKeyBase = if (endpointOverride.isBlank()) "auto" else RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val cacheKey = "cine:search:$normalizedKeyBase:${q.lowercase()}"
        return http.cached(cacheKey, 4 * 60_000L) {
            val cards = withMirrorFailover(endpointOverride) { base ->
                val (finalUrl, html) = rcGetTextWithFinalUrl("$base/search.php?keywords=$encoded", referer = "$base/")
                val liveBase = RedeCanaisParser.extractOrigin(finalUrl) ?: base
                RedeCanaisParser.parseCards(html, liveBase)
            }
            filterOutAnimesFast(cards).take(limit)
        }.orEmpty()
    }

    suspend fun fetchDetail(
        item: CineItem,
        endpointOverride: String,
        enrichMetadata: Boolean = false,
    ): CineDetailData {
        if (CinemetaFallback.isCinemetaItem(item.id) || CinemetaFallback.isCinemetaPage(item.pageUrl)) {
            return fetchCinemetaDetail(item)
        }
        if (PlutoTvSource.isPlutoItem(item.id) || PlutoTvSource.isPlutoPage(item.pageUrl)) {
            return fetchPlutoDetail(item)
        }
        val normalizedKeyBase = if (endpointOverride.isBlank()) "auto" else RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val cacheKey = "cine:detail:$normalizedKeyBase:${item.id}"
        val cached = http.cache.get<CineDetailData>(cacheKey)
        val parsed = if (cached != null) {
            cached
        } else {
            withMirrorFailover(endpointOverride) { base ->
                val targetUrl = RedeCanaisParser.rebaseToActiveHost(item.pageUrl, base)
                val (finalUrl, html) = rcGetTextWithFinalUrl(targetUrl, referer = "$base/")
                val liveBase = RedeCanaisParser.extractOrigin(finalUrl) ?: base
                RedeCanaisParser.parseDetail(html, liveBase, item.copy(pageUrl = finalUrl))
            }.also {
                http.cache.put(cacheKey, it, 12 * 60_000L)
            }
        }
        if (!enrichMetadata || parsed.isMetadataEnriched) return parsed

        return enrichDetail(parsed, endpointOverride)
    }

    /**
     * Estágio 2 (background não-bloqueante): enriquece sinopse PT-BR, nota, gêneros e `imdbId`
     * após a tela de detalhes já ter liberado o botão Assistir e a lista de episódios.
     */
    suspend fun enrichDetail(
        detail: CineDetailData,
        endpointOverride: String,
    ): CineDetailData {
        if (detail.isMetadataEnriched ||
            CinemetaFallback.isCinemetaItem(detail.item.id) ||
            PlutoTvSource.isPlutoItem(detail.item.id)
        ) {
            return detail
        }
        val normalizedKeyBase = if (endpointOverride.isBlank()) "auto" else RedeCanaisParser.normalizeBaseUrl(endpointOverride)
        val cacheKey = "cine:detail:$normalizedKeyBase:${detail.item.id}"
        val enrichedItem = enrichCineItem(detail.item)
        val updated = detail.copy(item = enrichedItem, isMetadataEnriched = true)
        http.cache.put(cacheKey, updated, 12 * 60_000L)
        return updated
    }

    private suspend fun lookupImdbSuggestion(
        title: String,
        originalTitle: String?,
        year: Int?,
        isMovie: Boolean,
    ): CineExternalMetadata? {
        for (q in RedeCanaisParser.imdbLookupQueries(title, originalTitle)) {
            val found = attempt {
                val prefix = RedeCanaisParser.imdbSuggestionPrefix(q)
                val qSlug = withContext(Dispatchers.IO) {
                    URLEncoder.encode(q.lowercase().replace('/', ' '), "UTF-8").replace("+", "%20")
                }
                val raw = http.getJson("https://v3.sg.media-imdb.com/suggestion/$prefix/$qSlug.json")
                RedeCanaisParser.parseImdbSuggestionJson(raw, q, year, isMovie)
            }.getOrNull()
            if (found?.imdbId != null) return found
        }
        return null
    }

    private suspend fun lookupTvMaze(
        title: String,
        originalTitle: String?,
        year: Int?,
    ): CineExternalMetadata? {
        for (q in RedeCanaisParser.imdbLookupQueries(title, originalTitle)) {
            val found = attempt {
                val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(q, "UTF-8") }
                val raw = http.getJson("https://api.tvmaze.com/singlesearch/shows?q=$encoded")
                RedeCanaisParser.parseTvMazeShowJson(raw, q, year)
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    /**
     * Resolve o ID do IMDb (`tt...`) sob demanda quando o item veio do RedeCanais ou do
     * "Continuar assistindo" sem `imdbId` — essencial para acionar Plenoflu/Vaiquecol/Gateways.
     */
    suspend fun resolveImdbId(
        title: String,
        originalTitle: String? = null,
        year: Int? = null,
        isMovie: Boolean = false,
    ): String? {
        val queries = RedeCanaisParser.imdbLookupQueries(title, originalTitle)
        if (queries.isEmpty()) return null
        val cacheKey = "cine:imdb:v1:${if (isMovie) "m" else "s"}:${year ?: 0}:${queries.first().lowercase()}"
        return http.cached(cacheKey, 24 * 60 * 60_000L) {
            withTimeoutOrNull(RedeCanaisMirrorPolicy.IMDB_RESOLVE_TIMEOUT_MS) {
                val kind = if (isMovie) "movie" else "series"
                val tasks = buildList<suspend () -> String?> {
                    add {
                        lookupImdbSuggestion(title, originalTitle, year, isMovie)?.imdbId
                            ?.takeIf { IMDB_ID_REGEX.matches(it) }
                    }
                    if (!isMovie) {
                        add {
                            lookupTvMaze(title, originalTitle, year)?.imdbId
                                ?.takeIf { IMDB_ID_REGEX.matches(it) }
                        }
                    }
                    add {
                        for (q in queries) {
                            val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(q, "UTF-8").replace("+", "%20") }
                            val hits = attempt {
                                CinemetaFallback.parseCatalogJson(
                                    http.getJson("https://v3-cinemeta.strem.io/catalog/$kind/top/search=$encoded.json", timeoutMs = 2_800L),
                                )
                            }.getOrNull().orEmpty()
                            val best = hits.firstOrNull { cand ->
                                val sim = queries.maxOfOrNull { TitleMatcher.similarity(it, cand.title) } ?: 0.0
                                val yearOk = year == null || cand.year == null || abs(year - cand.year) <= 1
                                sim >= 0.65 && yearOk
                            }
                            best?.imdbId?.takeIf { IMDB_ID_REGEX.matches(it) }?.let { return@add it }
                        }
                        null
                    }
                }
                RedeCanaisMirrorPolicy.raceFirstMatching(tasks) { !it.isNullOrBlank() }
            }
        }
    }

    private suspend fun enrichCineItem(item: CineItem): CineItem {
        // v4: substitui iTunes BR (sem resultados) pelo pool Popcorn (?locale=pt) para sinopse/metadados PT-BR + tmdb_id
        val metaCacheKey = "cine:meta:v4:${item.id}:${if (item.isMovie) "m" else "s"}"
        val meta = http.cached(metaCacheKey, 12 * 60 * 60_000L) {
            // Etapa 1 (rápida): IMDb + TVMaze — não pode ser descartada se a Etapa 2 atrasar.
            val stage1 = withTimeoutOrNull(2_800L) {
                coroutineScope {
                    val imdbJob = async { lookupImdbSuggestion(item.title, item.originalTitle, item.year, item.isMovie) }
                    val tvMazeJob = async {
                        if (item.isMovie) return@async null
                        lookupTvMaze(item.title, item.originalTitle, item.year)
                    }
                    imdbJob.await() to tvMazeJob.await()
                }
            }
            val imdbMeta = stage1?.first
            val tvMeta = stage1?.second
            val resolvedImdbId = imdbMeta?.imdbId ?: tvMeta?.imdbId ?: item.imdbId

            // Etapa 2: Popcorn (?locale=pt, sinopse/metadados TMDB em PT-BR) + Cinemeta em paralelo.
            val stage2 = withTimeoutOrNull(2_400L) {
                coroutineScope {
                    val popcornJob = async {
                        val id = resolvedImdbId ?: return@async null
                        fetchPopcornDetail(id, item.isMovie)
                    }
                    val cinemetaJob = async {
                        val id = resolvedImdbId ?: return@async null
                        val kind = if (item.isMovie) "movie" else "series"
                        attempt {
                            val raw = http.getJson("https://v3-cinemeta.strem.io/meta/$kind/$id.json")
                            RedeCanaisParser.parseCinemetaJson(raw)
                        }.getOrNull()
                    }
                    popcornJob.await() to cinemetaJob.await()
                }
            }
            val popcornMeta = stage2?.first
            val cmMeta = stage2?.second

            val bestSynopsisPt = item.synopsis?.takeIf { it.length > 25 }
                ?: popcornMeta?.synopsisPt

            // Etapa 3 (opcional): Wikipedia PT apenas se ainda não temos sinopse em português.
            val wikiMeta = if (bestSynopsisPt.isNullOrBlank()) {
                withTimeoutOrNull(1_900L) {
                    fetchWikipediaPtSummary(
                        title = item.title,
                        year = item.year ?: imdbMeta?.year ?: popcornMeta?.year ?: tvMeta?.year,
                        isMovie = item.isMovie,
                        originalTitle = imdbMeta?.originalTitle ?: popcornMeta?.originalTitle ?: tvMeta?.originalTitle,
                    )
                }
            } else null

            if (imdbMeta == null && tvMeta == null && popcornMeta == null && wikiMeta == null && cmMeta == null) {
                return@cached null
            }

            CineExternalMetadata(
                originalTitle = imdbMeta?.originalTitle
                    ?: tvMeta?.originalTitle
                    ?: popcornMeta?.originalTitle?.takeIf { !it.equals(item.title, ignoreCase = true) }
                    ?: cmMeta?.originalTitle?.takeIf { !it.equals(item.title, ignoreCase = true) },
                synopsis = bestSynopsisPt ?: wikiMeta?.synopsis ?: cmMeta?.synopsis ?: popcornMeta?.synopsisEn ?: tvMeta?.synopsis,
                runtimeMinutes = popcornMeta?.runtimeMinutes ?: tvMeta?.runtimeMinutes ?: cmMeta?.runtimeMinutes,
                castSummary = cmMeta?.castSummary ?: imdbMeta?.castSummary,
                director = cmMeta?.director,
                rating = cmMeta?.rating ?: popcornMeta?.rating ?: tvMeta?.rating,
                genres = (popcornMeta?.genres.orEmpty() + tvMeta?.genres.orEmpty() + cmMeta?.genres.orEmpty()).distinct(),
                year = imdbMeta?.year ?: popcornMeta?.year ?: tvMeta?.year,
                imdbId = resolvedImdbId,
            )
        } ?: return item

        return item.copy(
            year = item.year ?: meta.year,
            synopsis = item.synopsis?.takeIf { it.length > 25 } ?: meta.synopsis ?: item.synopsis,
            genres = if (item.genres.isNotEmpty()) item.genres else meta.genres.take(5),
            originalTitle = item.originalTitle ?: meta.originalTitle,
            runtimeMinutes = item.runtimeMinutes ?: meta.runtimeMinutes,
            castSummary = item.castSummary ?: meta.castSummary,
            director = item.director ?: meta.director,
            rating = item.rating ?: meta.rating,
            imdbId = item.imdbId ?: meta.imdbId,
        )
    }

    private suspend fun fetchWikipediaPtSummary(
        title: String,
        year: Int?,
        isMovie: Boolean,
        originalTitle: String?,
    ): CineExternalMetadata? = withContext(Dispatchers.IO) {
        val wikiUa = mapOf("User-Agent" to "KAIRO-Android/1.2.6 (https://github.com/renatopatogov-debug/KAIRO)")
        val queries = listOfNotNull(
            "$title (${if (isMovie) "filme" else "série"}${year?.let { " de $it" } ?: ""})",
            title,
            originalTitle?.takeIf { !it.equals(title, ignoreCase = true) },
        ).distinct()

        for (q in queries) {
            val encodedQ = URLEncoder.encode(q, "UTF-8")
            val searchJson = runCatching {
                http.getText(
                    "https://pt.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encodedQ&srlimit=2&format=json",
                    headers = wikiUa,
                )
            }.getOrNull() ?: continue
            val hits = runCatching {
                val root = KairoJson.parseToJsonElement(searchJson) as? JsonObject
                (root?.get("query") as? JsonObject)?.get("search") as? JsonArray
            }.getOrNull() ?: continue

            for (hit in hits) {
                val pageTitle = (hit as? JsonObject)?.get("title")?.jsonPrimitive?.contentOrNull ?: continue
                val encodedPage = URLEncoder.encode(pageTitle.replace(" ", "_"), "UTF-8").replace("+", "%20")
                val sumJson = runCatching {
                    http.getText(
                        "https://pt.wikipedia.org/api/rest_v1/page/summary/$encodedPage",
                        headers = wikiUa,
                    )
                }.getOrNull() ?: continue
                val parsed = RedeCanaisParser.parseWikiSummaryJson(sumJson, title, year, originalTitle)
                if (parsed != null) return@withContext parsed
            }
        }
        null
    }

    /**
     * Fast non-blocking anime exclusion for catalog/search grids.
     * Full taxonomy check (`isAnimeTagged`) still runs lazily when opening an item's detail.
     */
    private fun filterOutAnimesFast(items: List<CineItem>): List<CineItem> {
        if (items.isEmpty()) return emptyList()
        return items.filterNot { item ->
            val urlLower = item.pageUrl.lowercase()
            urlLower.contains("/browse-animes") || urlLower.contains("animes-")
        }
    }

    suspend fun resolveStreamCandidates(
        pageUrl: String,
        endpointOverride: String,
        audioPref: AnimeAudioPref = AnimeAudioPref.ALL,
        imdbId: String? = null,
        isMovie: Boolean = true,
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        title: String? = null,
        originalTitle: String? = null,
        year: Int? = null,
    ): List<VideoStreamCandidate> = withContext(Dispatchers.IO) {
        PlutoTvSource.pageRef(pageUrl)?.let { ref ->
            return@withContext listOf(resolvePlutoStream(ref))
        }
        val resolvedImdb = imdbId?.takeIf { it.isNotBlank() } ?: CinemetaFallback.imdbIdFromPage(pageUrl)
        if (CinemetaFallback.isCinemetaPage(pageUrl)) {
            // Título do catálogo alternativo: não existe página no RedeCanais.
            val id = resolvedImdb ?: throw IllegalStateException("Título sem ID do IMDb.")
            // "Continuar assistindo" recria o episódio com temporada 1; a URL guarda a real.
            val (season, episode) = CinemetaFallback.episodeFromPage(pageUrl) ?: (seasonNumber to episodeNumber)
            val streams = attempt { resolveViaPlenoflu(id, isMovie, season, episode, audioPref) }.getOrNull().orEmpty()
            if (streams.isNotEmpty()) return@withContext streams
            // O vaiquecol não tem todos os títulos que o Plenoflu lista: tenta o mesmo título no RedeCanais.
            val viaRc = attempt { resolveCinemetaViaRedeCanais(id, isMovie, season, episode, endpointOverride, audioPref) }
                .getOrNull().orEmpty()
            if (viaRc.isNotEmpty()) return@withContext viaRc
            // Reserva alternativa (fallback only): gateways de embed por IMDb ID.
            val viaGateways = attempt {
                EmbedGatewayHelper.resolve(http, id, isMovie, season, episode)
            }.getOrNull().orEmpty()
            if (viaGateways.isNotEmpty()) return@withContext viaGateways
            throw IllegalStateException("Nenhum servidor tem este título agora.")
        }

        val primaryAttempt = attempt { resolveRedeCanaisStreams(pageUrl, endpointOverride, audioPref) }
        val primary = primaryAttempt.getOrNull().orEmpty()
        if (primary.isNotEmpty()) return@withContext primary

        val (fallbackStreams, _) = resolveFallbackStreams(
            pageUrl = pageUrl,
            audioPref = audioPref,
            imdbId = resolvedImdb,
            isMovie = isMovie,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            title = title,
            originalTitle = originalTitle,
            year = year,
        )
        if (fallbackStreams.isNotEmpty()) return@withContext fallbackStreams

        primaryAttempt.exceptionOrNull()?.let { throw it }
        emptyList()
    }

    /**
     * Cadeia de fallback do Cine (Plenoflu → Vaiquecol Direto → EmbedGateways).
     * Usada tanto quando o RedeCanais falha na resolução quanto quando o stream do RedeCanais
     * falha durante a reprodução no ExoPlayer (ex.: servidor de vídeo/Redetoons fora do ar).
     * Devolve `(streams, imdbIdResolvido)`.
     */
    suspend fun resolveFallbackStreams(
        pageUrl: String,
        audioPref: AnimeAudioPref = AnimeAudioPref.ALL,
        imdbId: String? = null,
        isMovie: Boolean = true,
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        title: String? = null,
        originalTitle: String? = null,
        year: Int? = null,
        excludeUrls: Set<String> = emptySet(),
    ): Pair<List<VideoStreamCandidate>, String?> = withContext(Dispatchers.IO) {
        if (PlutoTvSource.isPlutoPage(pageUrl)) return@withContext emptyList<VideoStreamCandidate>() to null

        val id = imdbId?.trim()?.takeIf { IMDB_ID_REGEX.matches(it) }
            ?: CinemetaFallback.imdbIdFromPage(pageUrl)
            ?: title?.takeIf { it.isNotBlank() }?.let {
                attempt { resolveImdbId(it, originalTitle, year, isMovie) }.getOrNull()
            }
        if (id.isNullOrBlank()) return@withContext emptyList<VideoStreamCandidate>() to null

        val (season, episode) = CinemetaFallback.episodeFromPage(pageUrl) ?: (seasonNumber to episodeNumber)

        val viaPleno = attempt {
            resolveViaPlenoflu(id, isMovie, season, episode, audioPref)
        }.getOrNull().orEmpty().filterNot { it.url in excludeUrls }
        if (viaPleno.isNotEmpty()) {
            KairoDiagnosticLog.record("CINE", "Fallback Plenoflu/Vaiquecol resolveu ${viaPleno.size} stream(s) para $id (T${season}E$episode)")
            return@withContext viaPleno to id
        }

        val viaGateways = attempt {
            EmbedGatewayHelper.resolve(http, id, isMovie, season, episode)
        }.getOrNull().orEmpty().filterNot { it.url in excludeUrls }
        if (viaGateways.isNotEmpty()) {
            KairoDiagnosticLog.record("CINE", "Fallback EmbedGateway resolveu ${viaGateways.size} stream(s) para $id (T${season}E$episode)")
            return@withContext viaGateways to id
        }

        emptyList<VideoStreamCandidate>() to id
    }

    /** Diagnóstico: algum espelho do RedeCanais responde com catálogo? */
    suspend fun probeRedeCanais(endpointOverride: String): Pair<Boolean, String> {
        val (host, count) = withMirrorFailover(endpointOverride) { base ->
            val (finalUrl, html) = rcGetTextWithFinalUrl("$base/browse-filmes-lancamentos-videos-1-date.html", referer = "$base/")
            val liveBase = RedeCanaisParser.extractOrigin(finalUrl) ?: base
            liveBase to RedeCanaisParser.parseCards(html, liveBase).size
        }
        val label = host.removePrefix("https://").removePrefix("http://")
        return if (count > 0) true to "$label · $count títulos" else false to "$label respondeu sem títulos"
    }

    /** Diagnóstico: cadeia completa Plenoflu → vaiquecol para um filme e um episódio conhecidos. */
    suspend fun probePlenoflu(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val movie = attempt { resolveViaPlenoflu("tt0111161", isMovie = true, seasonNumber = 1, episodeNumber = 1) }
            .getOrNull().orEmpty()
        val series = attempt { resolveViaPlenoflu("tt0903747", isMovie = false, seasonNumber = 1, episodeNumber = 1) }
            .getOrNull().orEmpty()
        val ok = movie.isNotEmpty() && series.isNotEmpty()
        val detail = "Filme: ${movie.firstOrNull()?.label ?: "falhou"} · Série: ${series.firstOrNull()?.label ?: "falhou"}"
        ok to detail
    }

    /** Diagnóstico: o catálogo alternativo (Cinemeta) responde? */
    suspend fun probeCinemeta(): Pair<Boolean, String> {
        val items = CinemetaFallback.parseCatalogJson(
            http.getJson(CinemetaFallback.catalogUrl(CinemetaFallback.CatalogRef("movie", "top"))),
        )
        return if (items.isEmpty()) false to "Catálogo vazio" else true to "${items.size} títulos"
    }

    /**
     * Página do Plenoflu para a última reserva: o usuário abre num navegador interno, escolhe um
     * servidor e passa ele mesmo pela verificação do site. `null` quando não há como montar a página.
     */
    suspend fun verificationPageUrl(
        pageUrl: String,
        imdbId: String?,
        isMovie: Boolean,
        season: Int,
        episode: Int,
        title: String? = null,
        originalTitle: String? = null,
        year: Int? = null,
    ): String? {
        if (PlutoTvSource.isPlutoPage(pageUrl)) return null
        val id = imdbId?.trim()?.takeIf { IMDB_ID_REGEX.matches(it) }
            ?: CinemetaFallback.imdbIdFromPage(pageUrl)
            ?: title?.takeIf { it.isNotBlank() }?.let {
                attempt { resolveImdbId(it, originalTitle, year, isMovie) }.getOrNull()
            }
            ?: return null
        val (s, e) = CinemetaFallback.episodeFromPage(pageUrl) ?: (season to episode)
        val url = if (isMovie) "https://plenoflu.com/movie/$id" else "https://plenoflu.com/tvshow/$id/$s/$e"
        // Só oferece o botão se o Plenoflu tem a página com servidores: para títulos que ele não
        // conhece, a página é um 404 ("não está disponível no momento") e o botão só frustraria.
        return url.takeIf { plenofluHasPlayers(url) }
    }

    private suspend fun plenofluHasPlayers(url: String): Boolean =
        http.cached("cine:pleno:has:$url", 6 * 60 * 60_000L) {
            val html = attempt { withContext(Dispatchers.IO) { plenofluGet(url) } }.getOrNull()
            CinemetaFallback.plenofluPageHasPlayers(html)
        } ?: false

    /** Diagnóstico: o Pluto TV abre sessão e entrega o catálogo? */
    suspend fun probePluto(): Pair<Boolean, String> {
        val items = PlutoTvSource.parseCategoriesItems(http.getText(PlutoTvSource.categoriesUrl(), PlutoTvSource.authHeaders(plutoSession())), 200)
        return if (items.isEmpty()) false to "Catálogo vazio" else true to "${items.size} títulos"
    }

    private val PLUTO_SEARCH_EXTRA = 8
    private val IMDB_ID_REGEX = Regex("""^tt\d{5,10}$""")
    private val plutoClientId: String = java.util.UUID.randomUUID().toString()
    @Volatile private var plutoSessionCache: PlutoTvSource.Session? = null

    /** Sessão anônima do Pluto TV (sem conta), renovada antes do JWT vencer. */
    private suspend fun plutoSession(): PlutoTvSource.Session {
        plutoSessionCache?.takeIf { it.expiresAtMs > System.currentTimeMillis() }?.let { return it }
        val fresh = PlutoTvSource.parseBoot(http.getText(PlutoTvSource.bootUrl(plutoClientId)))
            ?: throw IllegalStateException("Pluto TV não abriu sessão.")
        plutoSessionCache = fresh
        return fresh
    }

    private suspend fun plutoGet(url: String): String = http.getText(url, PlutoTvSource.authHeaders(plutoSession()))

    private suspend fun loadPlutoCatalog(): List<CineItem> =
        http.cached("cine:pluto:cat", 60 * 60_000L) {
            PlutoTvSource.parseCategoriesItems(plutoGet(PlutoTvSource.categoriesUrl())).takeIf { it.isNotEmpty() }
        } ?: throw IllegalStateException("Pluto TV indisponível agora.")

    private suspend fun searchPluto(query: String): List<CineItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return http.cached("cine:pluto:search:${q.lowercase()}", 10 * 60_000L) {
            val ids = PlutoTvSource.parseSearchIds(plutoGet(PlutoTvSource.searchUrl(q))).take(PLUTO_SEARCH_EXTRA)
            if (ids.isEmpty()) null
            else PlutoTvSource.parseItems(plutoGet(PlutoTvSource.itemsUrl(ids))).takeIf { it.isNotEmpty() }
        }.orEmpty()
    }

    private suspend fun fetchPlutoDetail(item: CineItem): CineDetailData {
        val ref = PlutoTvSource.pageRef(item.pageUrl) ?: throw IllegalStateException("Título do Pluto TV inválido.")
        if (ref.isMovie) {
            return PlutoTvSource.movieDetail(item) ?: throw IllegalStateException("Filme do Pluto TV inválido.")
        }
        return http.cached("cine:pluto:series:${ref.contentId}", 60 * 60_000L) {
            PlutoTvSource.parseSeriesDetail(plutoGet(PlutoTvSource.seasonsUrl(ref.contentId)), item)
        } ?: throw IllegalStateException("Série indisponível no Pluto TV agora.")
    }

    private suspend fun resolvePlutoStream(ref: PlutoTvSource.PageRef): VideoStreamCandidate {
        val episodeId = if (ref.isMovie) ref.contentId else ref.episodeId
            ?: throw IllegalStateException("Escolha um episódio para assistir.")
        val session = plutoSession()
        return VideoStreamCandidate(
            label = "${PlutoTvSource.SOURCE_LABEL} · Dublado · HLS",
            provider = PlutoTvSource.SOURCE_LABEL,
            url = PlutoTvSource.streamUrl(session, episodeId),
            isHls = true,
        )
    }

    /** Como [runCatching], mas deixa o cancelamento da coroutine se propagar. */
    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun fetchPopcornJson(pathAndQuery: String, timeoutMs: Long = 3_500L): String? {
        for (mirror in PopcornMetaFallback.orderedMirrors()) {
            val raw = attempt {
                http.getJson("$mirror$pathAndQuery", timeoutMs = timeoutMs)
            }.getOrNull()
            if (!raw.isNullOrBlank()) {
                PopcornMetaFallback.markHealthy(mirror)
                return raw
            }
        }
        return null
    }

    private suspend fun fetchPopcornDetail(imdbId: String, isMovie: Boolean): PopcornDetailMeta? {
        val cleanId = imdbId.trim()
        if (!IMDB_ID_REGEX.matches(cleanId)) return null
        val key = "cine:popcorn:detail:$cleanId:${if (isMovie) "m" else "s"}"
        return http.cached(key, 24 * 60 * 60_000L) {
            val raw = fetchPopcornJson(PopcornMetaFallback.detailPath(cleanId, isMovie), timeoutMs = 3_200L)
                ?: return@cached null
            PopcornMetaFallback.parseDetailMetadata(raw)
        }
    }

    private suspend fun loadPopcornCatalog(category: CineCategory): List<CineItem> =
        http.cached("cine:popcorn:cat:${category.id}", 30 * 60_000L) {
            val lists = coroutineScope {
                PopcornMetaFallback.catalogPathsFor(category.id).map { (isMovie, path) ->
                    async {
                        val raw = fetchPopcornJson(path, timeoutMs = 4_000L) ?: return@async emptyList()
                        PopcornMetaFallback.parseCatalogJson(raw, isMovie)
                    }
                }.awaitAll()
            }
            CinemetaFallback.interleave(lists, limit = 30).takeIf { it.isNotEmpty() }
        }.orEmpty()

    private suspend fun searchPopcorn(query: String, limit: Int): List<CineItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(q, "UTF-8").replace("+", "%20") }
        return http.cached("cine:popcorn:search:${q.lowercase()}", 10 * 60_000L) {
            val lists = coroutineScope {
                PopcornMetaFallback.searchPaths(encoded).map { (isMovie, path) ->
                    async {
                        val raw = fetchPopcornJson(path, timeoutMs = 4_000L) ?: return@async emptyList()
                        PopcornMetaFallback.parseCatalogJson(raw, isMovie)
                    }
                }.awaitAll()
            }
            CinemetaFallback.interleave(lists, limit).takeIf { it.isNotEmpty() }
        }.orEmpty()
    }

    private suspend fun loadCinemetaCatalog(category: CineCategory): List<CineItem> =
        http.cached("cine:cm:cat:${category.id}", 30 * 60_000L) {
            val lists = coroutineScope {
                CinemetaFallback.catalogsFor(category.id).map { ref ->
                    async {
                        attempt { CinemetaFallback.parseCatalogJson(http.getJson(CinemetaFallback.catalogUrl(ref))) }
                            .getOrNull().orEmpty()
                    }
                }.awaitAll()
            }
            CinemetaFallback.interleave(lists, limit = 30).takeIf { it.isNotEmpty() }
                ?: loadPopcornCatalog(category).takeIf { it.isNotEmpty() }
        }.orEmpty()

    private suspend fun searchCinemeta(query: String, limit: Int): List<CineItem> {
        val q = query.trim()
        val encoded = withContext(Dispatchers.IO) { URLEncoder.encode(q, "UTF-8").replace("+", "%20") }
        return http.cached("cine:cm:search:${q.lowercase()}", 10 * 60_000L) {
            val lists = coroutineScope {
                CinemetaFallback.searchUrls(encoded).map { url ->
                    async { attempt { CinemetaFallback.parseCatalogJson(http.getJson(url)) }.getOrNull().orEmpty() }
                }.awaitAll()
            }
            CinemetaFallback.interleave(lists, limit).takeIf { it.isNotEmpty() }
                ?: searchPopcorn(q, limit).takeIf { it.isNotEmpty() }
        }.orEmpty()
    }

    private suspend fun fetchCinemetaDetail(item: CineItem): CineDetailData {
        val imdbId = item.imdbId ?: CinemetaFallback.imdbIdFromPage(item.pageUrl)
            ?: throw IllegalStateException("Título sem ID do IMDb.")
        val normalized = item.copy(
            id = CinemetaFallback.ID_PREFIX + imdbId,
            pageUrl = CinemetaFallback.pageUrlFor(imdbId),
            imdbId = imdbId,
        )
        return http.cached("cine:cm:detail:v2:$imdbId:${item.isMovie}", 6 * 60 * 60_000L) {
            coroutineScope {
                val cmJob = async {
                    attempt {
                        CinemetaFallback.parseDetailJson(
                            http.getJson(CinemetaFallback.metaUrl(imdbId, item.isMovie)),
                            normalized,
                        )
                    }.getOrNull()
                }
                val popcornJob = async {
                    withTimeoutOrNull(1_500L) { fetchPopcornDetail(imdbId, item.isMovie) }
                }
                val cmDetail = cmJob.await()
                val popcornMeta = popcornJob.await()
                when {
                    cmDetail != null -> PopcornMetaFallback.applyLocalization(cmDetail, popcornMeta)
                    item.isMovie && popcornMeta != null ->
                        PopcornMetaFallback.buildMovieDetailFallback(popcornMeta, normalized)
                    else -> null
                }
            }
        } ?: throw IllegalStateException("Ficha do título indisponível no catálogo alternativo.")
    }

    /** Título do catálogo alternativo → mesmo título no RedeCanais (busca pelo nome + ano exato). */
    private suspend fun resolveCinemetaViaRedeCanais(
        imdbId: String,
        isMovie: Boolean,
        season: Int,
        episode: Int,
        endpointOverride: String,
        audioPref: AnimeAudioPref,
    ): List<VideoStreamCandidate> {
        val stub = CineItem(
            id = CinemetaFallback.ID_PREFIX + imdbId,
            title = "",
            pageUrl = CinemetaFallback.pageUrlFor(imdbId),
            isMovie = isMovie,
            imdbId = imdbId,
        )
        val meta = fetchCinemetaDetail(stub).item
        // O Cinemeta dá o nome em inglês ("The Shining"); o RedeCanais é em português. O Plenoflu
        // mostra o nome brasileiro na página ("O Iluminado"), então ele vem primeiro na busca.
        val ptTitle = attempt { plenofluPtTitle(imdbId, isMovie) }.getOrNull()
        val titles = listOfNotNull(ptTitle, meta.title.takeIf { it.isNotBlank() }, meta.originalTitle).distinct()
        if (titles.isEmpty()) return emptyList()
        val queries = titles.flatMap { t ->
            listOf(YouTubeMovieMatcher.cleanTitle(t), YouTubeMovieMatcher.cleanTitle(t).substringBefore(':').trim())
        }.filter { it.length >= 2 }.distinctBy { it.lowercase() }.take(4)
        var card: CineItem? = null
        for (q in queries) {
            val cards = attempt { searchRedeCanais(q, endpointOverride, 24) }.getOrNull().orEmpty()
            card = CinemetaFallback.pickRedeCanaisMatch(cards, meta.year, titles)
            if (card != null) break
        }
        if (card == null) return emptyList()
        val detail = fetchDetail(card, endpointOverride)
        val target = if (isMovie) {
            detail.episodes.firstOrNull()
        } else {
            detail.episodes.firstOrNull { it.seasonNumber == season && it.number == episode }
        } ?: return emptyList()
        KairoDiagnosticLog.record("CINE", "Título alternativo '${meta.title}' tocando via RedeCanais ('${card.title}')")
        return resolveRedeCanaisStreams(target.pageUrl, endpointOverride, audioPref)
    }

    /** Nome brasileiro do título: tenta `<title>` do Plenoflu e cai no pool Popcorn (`?locale=pt`). */
    private suspend fun plenofluPtTitle(imdbId: String, isMovie: Boolean): String? =
        http.cached("cine:pleno:title:$imdbId", 24 * 60 * 60_000L) {
            val url = if (isMovie) "https://plenoflu.com/movie/$imdbId" else "https://plenoflu.com/tvshow/$imdbId/1/1"
            withContext(Dispatchers.IO) { plenofluGet(url) }?.let { CinemetaFallback.parsePlenofluTitle(it) }
                ?: fetchPopcornDetail(imdbId, isMovie)?.titlePt
        }

    private suspend fun tmdbIdFor(imdbId: String, isMovie: Boolean): Int? =
        http.cached("cine:cm:tmdb:$imdbId", 24 * 60 * 60_000L) {
            attempt { CinemetaFallback.parseTmdbId(http.getJson(CinemetaFallback.metaUrl(imdbId, isMovie))) }.getOrNull()
                ?: fetchPopcornDetail(imdbId, isMovie)?.tmdbId
        }

    private suspend fun resolveRedeCanaisStreams(
        pageUrl: String,
        endpointOverride: String,
        audioPref: AnimeAudioPref,
    ): List<VideoStreamCandidate> = withMirrorFailover(endpointOverride) { base ->
        val normalizedPage = RedeCanaisParser.rebaseToActiveHost(pageUrl, base)

        val (livePageUrl, pageHtml) = rcGetTextWithFinalUrl(normalizedPage, referer = "$base/")
        val activePageBase = RedeCanaisParser.extractOrigin(livePageUrl) ?: base
        val iframePath = RedeCanaisParser.extractIframePath(pageHtml)
            ?: throw IllegalStateException("Player /x/v/ não encontrado nesta página.")
        val xvUrl = RedeCanaisParser.resolveUrl(activePageBase, iframePath)

        val xvReq = Request.Builder()
            .url(xvUrl)
            .get()
            .header("User-Agent", KairoHttpClient.BROWSER_UA)
            .header("Referer", livePageUrl)
            .header("Sec-Fetch-Dest", "iframe")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        val xvCall = rcOkHttp.newCall(xvReq)
        val job = currentCoroutineContext()[Job]
        val finalPlayerUrl = try {
            withContext(Dispatchers.IO) {
                xvCall.executeCancellable(job) { res ->
                    val finalUrl = res.request.url.toString()
                    if (!res.isSuccessful) {
                        KairoDiagnosticLog.record("CINE", "Player /x/v/ HTTP ${res.code}")
                        throw HttpException(res.code, "HTTP ${res.code} em $xvUrl")
                    }
                    res.body?.string()
                    finalUrl
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        }

        val tokenP = RedeCanaisParser.extractPlayTokenP(finalPlayerUrl)
            ?: throw IllegalStateException("Token de vídeo (?p=) ausente após redirect do player.")
        val encodedP = URLEncoder.encode(tokenP, "UTF-8").replace("+", "%20")
        val playOrigin = RedeCanaisParser.extractOrigin(finalPlayerUrl) ?: activePageBase
        val playApiUrl = "$playOrigin/x/api/play/$encodedP"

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

        val playCall = rcOkHttp.newCall(playReq)
        val jsonBody = try {
            withContext(Dispatchers.IO) {
                playCall.executeCancellable(job) { res ->
                    val body = res.body?.string().orEmpty()
                    if (!res.isSuccessful) {
                        KairoDiagnosticLog.record("CINE", "/x/api/play/ HTTP ${res.code}")
                        throw HttpException(res.code, "HTTP ${res.code} em $playApiUrl", body)
                    }
                    body
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        }

        RedeCanaisParser.parsePlayApiJson(jsonBody, audioPref)
    }

    /**
     * Fallback por ID do IMDb: Plenoflu escolhe o servidor e o vídeo sai do vaiquecol (FirePlayer).
     * Para **filmes**, corre Plenoflu e Vaiquecol direto (`embed2/{imdb}`) em paralelo — o primeiro
     * stream válido vence e cancela o mais lento. Para séries, tenta Plenoflu primeiro (traz flag
     * DUB/LEG) e cai no Vaiquecol direto (`embed2/{tmdb}-{t}-{e}`).
     */
    private suspend fun resolveViaPlenoflu(
        imdbId: String,
        isMovie: Boolean,
        seasonNumber: Int,
        episodeNumber: Int,
        audioPref: AnimeAudioPref = AnimeAudioPref.ALL,
    ): List<VideoStreamCandidate> {
        val cleanId = imdbId.trim()
        if (!cleanId.startsWith("tt")) return emptyList()

        if (isMovie) {
            val raced = RedeCanaisMirrorPolicy.raceFirstMatching(
                tasks = listOf(
                    suspend {
                        val embeds = attempt { plenofluMovieEmbeds(cleanId) }.getOrNull().orEmpty()
                        val out = mutableListOf<VideoStreamCandidate>()
                        for ((embedUrl, dubbed) in embeds.distinctBy { it.first }.take(2)) {
                            val label = when (dubbed) {
                                true -> "Plenoflu · DUB"
                                false -> "Plenoflu · LEG"
                                null -> "Plenoflu"
                            }
                            attempt { resolveVaiquecolEmbed(embedUrl, label) }.getOrNull()?.let { out += it }
                            if (out.isNotEmpty()) break
                        }
                        out.toList()
                    },
                    suspend {
                        listOfNotNull(
                            attempt {
                                resolveVaiquecolEmbed("https://vaiquecol.com/embed2/$cleanId", "Vaiquecol · Direto")
                            }.getOrNull(),
                        )
                    },
                ),
                accept = { it.isNotEmpty() },
            )
            return raced.orEmpty()
        }

        val embeds = attempt {
            plenofluSeriesEmbeds(cleanId, seasonNumber, episodeNumber)
        }.getOrNull().orEmpty()

        val ordered = when (audioPref) {
            AnimeAudioPref.LEG -> embeds.sortedBy { it.second != false }
            else -> embeds.sortedByDescending { it.second != false }
        }
        val out = mutableListOf<VideoStreamCandidate>()
        for ((embedUrl, dubbed) in ordered.distinctBy { it.first }.take(2)) {
            val label = when (dubbed) {
                true -> "Plenoflu · DUB"
                false -> "Plenoflu · LEG"
                null -> "Plenoflu"
            }
            attempt { resolveVaiquecolEmbed(embedUrl, label) }.getOrNull()?.let { out += it }
        }
        if (out.isNotEmpty()) return out

        // Plenoflu fora do ar ou sem o título: tenta o vaiquecol direto via TMDB ID.
        val tmdb = tmdbIdFor(cleanId, isMovie = false) ?: return emptyList()
        val directUrl = "https://vaiquecol.com/embed2/$tmdb-$seasonNumber-$episodeNumber"
        return listOfNotNull(attempt { resolveVaiquecolEmbed(directUrl, "Vaiquecol · Direto") }.getOrNull())
    }

    /** Filmes: `data-id` estático na página + `getPlayer`. Devolve (embed, dublado ou null se desconhecido). */
    private suspend fun plenofluMovieEmbeds(imdbId: String): List<Pair<String, Boolean?>> {
        val plenoUrl = "https://plenoflu.com/movie/$imdbId"
        val plenoHtml = plenofluGet(plenoUrl) ?: return emptyList()
        val (token, ids) = RedeCanaisParser.parsePlenofluTokenAndIds(plenoHtml) ?: return emptyList()
        return ids.filter { it.endsWith(":vaiquecol", ignoreCase = true) }.mapNotNull { vid ->
            plenofluGetPlayer(vid, token, plenoUrl)?.let { it to null }
        }
    }

    /** Séries: `/tvshow/{imdb}/{t}/{e}` → `getOptions` (a lista de servidores não vem mais no HTML). */
    private suspend fun plenofluSeriesEmbeds(imdbId: String, season: Int, episode: Int): List<Pair<String, Boolean?>> {
        val plenoUrl = "https://plenoflu.com/tvshow/$imdbId/$season/$episode"
        val plenoHtml = plenofluGet(plenoUrl) ?: return emptyList()
        val page = PlenofluSeriesParser.parseTvShowPage(plenoHtml) ?: return emptyList()
        val optionsJson = plenofluPostApi(
            plenoUrl,
            "action" to "getOptions",
            "contentid" to page.episodeContentId.toString(),
            "player_token" to page.token,
        ) ?: return emptyList()
        return PlenofluSeriesParser.parseOptionsJson(optionsJson)
            .filter { it.id.endsWith(":vaiquecol", ignoreCase = true) }
            .mapNotNull { opt ->
                val embed = opt.url?.takeIf { it.contains("vaiquecol", ignoreCase = true) }
                    ?: plenofluGetPlayer(opt.id, page.token, plenoUrl)
                embed?.let { it to opt.isDubbed }
            }
    }

    private suspend fun plenofluGet(url: String): String? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", KairoHttpClient.BROWSER_UA)
            .header("Referer", "https://boraassistir.com/")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
            .build()
        val call = plenoOkHttp.newCall(req)
        val job = currentCoroutineContext()[Job]
        try {
            call.executeCancellable(job) { res ->
                if (!res.isSuccessful) null else res.body?.string()
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    private suspend fun plenofluPostApi(referer: String, vararg fields: Pair<String, String>): String? =
        withContext(Dispatchers.IO) {
            val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
            val req = Request.Builder()
                .url("https://plenoflu.com/api")
                .post(form)
                .header("User-Agent", KairoHttpClient.BROWSER_UA)
                .header("Referer", referer)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Accept", "application/json, text/plain, */*")
                .build()
            val call = plenoOkHttp.newCall(req)
            val job = currentCoroutineContext()[Job]
            try {
                call.executeCancellable(job) { res ->
                    if (!res.isSuccessful) null else res.body?.string()
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw e
            }
        }

    private suspend fun plenofluGetPlayer(videoId: String, token: String, referer: String): String? {
        val apiJson = plenofluPostApi(referer, "action" to "getPlayer", "video_id" to videoId, "player_token" to token)
            ?: return null
        val apiObj = runCatching { KairoJson.parseToJsonElement(apiJson) as? JsonObject }.getOrNull() ?: return null
        val encUrl = (apiObj["data"] as? JsonObject)?.get("video_url")?.jsonPrimitive?.contentOrNull.orEmpty()
        return RedeCanaisParser.decodeBase64Text(encUrl).takeIf { it.startsWith("https://") }
    }

    /** vaiquecol (FirePlayer): página do embed → hash → `getVideo` → HLS/MP4. */
    private suspend fun resolveVaiquecolEmbed(embedUrl: String, label: String): VideoStreamCandidate? =
        withContext(Dispatchers.IO) {
            val embedReq = Request.Builder()
                .url(embedUrl)
                .get()
                .header("User-Agent", KairoHttpClient.BROWSER_UA)
                .header("Referer", "https://plenoflu.com/")
                .build()
            val job = currentCoroutineContext()[Job]
            val embedHtml = try {
                plenoOkHttp.newCall(embedReq).executeCancellable(job) { res ->
                    if (!res.isSuccessful) "" else res.body?.string().orEmpty()
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw e
            }
            val embedHost = embedUrl.substringBefore("/embed").ifBlank { "https://vaiquecol.com" }
            // O primeiro candidato costuma ser o certo; os outros cobrem mudanças no script do player.
            for (fpHash in RedeCanaisParser.extractFirePlayerHashes(embedHtml).take(3)) {
                val candidate = requestFirePlayerVideo(embedHost, embedUrl, fpHash) ?: continue
                val kind = if (candidate.isHls) "HLS" else "MP4"
                return@withContext candidate.copy(label = "$label · $kind")
            }
            null
        }

    private suspend fun requestFirePlayerVideo(embedHost: String, embedUrl: String, fpHash: String): VideoStreamCandidate? =
        withContext(Dispatchers.IO) {
            val getVideoReq = Request.Builder()
                .url("$embedHost/player/index.php?data=$fpHash&do=getVideo")
                .post(
                    FormBody.Builder()
                        .add("hash", fpHash)
                        .add("r", "https://plenoflu.com/")
                        .build(),
                )
                .header("User-Agent", KairoHttpClient.BROWSER_UA)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", embedUrl)
                .header("Origin", embedHost)
                .build()
            val job = currentCoroutineContext()[Job]
            val videoJson = try {
                plenoOkHttp.newCall(getVideoReq).executeCancellable(job) { res ->
                    if (!res.isSuccessful) "" else res.body?.string().orEmpty()
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw e
            }
            RedeCanaisParser.parseFirePlayerGetVideoJson(videoJson)
        }
}
