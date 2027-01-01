package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.SourceBlockedException
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.text.Normalizer

data class MangaDetailData(
    val manga: MangaItem,
    val author: String?,
    val chapters: List<MangaChapter>,
    val source: String, // "mangadex" | "kakamanga" | "mangalivre" | "mangaler"
    val loadedLang: String,
    val langTotals: Map<String, Int>,
    val recommendations: List<MangaItem> = emptyList(),
    val kakaAvailableCount: Int? = null,
)

data class MangaFilter(
    val status: String? = null, // ongoing | completed | hiatus | cancelled
    val demographic: String? = null, // shounen | shoujo | seinen | josei
    val sort: String = "followed", // followed | latest | rating | relevance
)

object KakaMangaHelper {
    const val KAKA_PREFIX = "kaka__"
    private val COMBINING = Regex("[\\p{InCombiningDiacriticalMarks}]")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val PAGE_IMG_REGEX = Regex(
        "https://img[a-z0-9-]*\\.2xstorage\\.com/([a-z0-9-]+)/(\\d+(?:\\.\\d+)?)/(\\d+)\\.(webp|jpg|jpeg|png)",
        RegexOption.IGNORE_CASE,
    )
    private val PAGE_NUM_REGEX = Regex("/(\\d+)\\.(?:webp|jpg|jpeg|png)$", RegexOption.IGNORE_CASE)

    fun isKakaChapterId(id: String): Boolean = id.startsWith(KAKA_PREFIX)

    fun parseKakaChapterId(id: String): Pair<String, String>? {
        if (!isKakaChapterId(id)) return null
        val rest = id.removePrefix(KAKA_PREFIX)
        val sep = rest.indexOf("__")
        if (sep <= 0) return null
        val slug = rest.substring(0, sep)
        val chapterSlug = rest.substring(sep + 2)
        if (slug.isEmpty() || chapterSlug.isEmpty()) return null
        return slug to chapterSlug
    }

    fun slugifyTitle(title: String): String {
        val nfd = Normalizer.normalize(title, Normalizer.Form.NFKD)
        return COMBINING.replace(nfd, "")
            .lowercase()
            .let { NON_ALNUM.replace(it, "-") }
            .trim('-')
    }

    fun extractPagesFromHtml(html: String): List<String> {
        val seen = LinkedHashSet<String>()
        val pages = ArrayList<String>()
        for (m in PAGE_IMG_REGEX.findAll(html)) {
            val path = "${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}.${m.groupValues[4]}"
            if (seen.add(path)) {
                pages.add("https://img-r1.2xstorage.com/$path")
            }
        }
        pages.sortBy { url ->
            PAGE_NUM_REGEX.find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }
        return pages
    }
}

data class WpMangaSite(
    val key: String,
    val label: String,
    val sourceId: String,
    val baseUrl: String,
)

/** Helper compartilhado para sites WordPress de mangá (MangaLivre / MangaLer) em PT-BR. */
object WpMangaHelper {
    const val ITEM_PREFIX = "wpmg_item__"
    const val CHAPTER_PREFIX = "wpmg__"

    val SITES: List<WpMangaSite> = listOf(
        WpMangaSite(key = "mlblog", label = "MangaLivre", sourceId = "mangalivre", baseUrl = "https://mangalivre.blog"),
        WpMangaSite(key = "mlsite", label = "MangaLer", sourceId = "mangaler", baseUrl = "https://mangaonline.plus"),
    )

    private val SITE_BY_KEY = SITES.associateBy { it.key }
    private val SITE_BY_SOURCE = SITES.associateBy { it.sourceId }

    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DEC_ENTITY_REGEX = Regex("&#(\\d+);")
    private val HEX_ENTITY_REGEX = Regex("&#x([0-9a-fA-F]+);")
    private val CHAPTER_LINK_REGEX = Regex(
        """<a[^>]+href=["']([^"'#?]*?/capitulo/[^"'#?]+/?)["'][^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val CHAPTER_NUM_TEXT_REGEX = Regex(
        """(?:cap[ií]tulo|cap\.?|chapter|ch\.?)\s*([0-9]+(?:\.[0-9]+)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val CHAPTER_NUM_SLUG_REGEX = Regex("""(?:capitulo|cap|chapter)-([0-9]+(?:-([0-9]+))?)|-([0-9]+)(?:-[a-z-]+)?/?$""")
    private val IMG_SRC_REGEX = Regex(
        """<img[^>]+(?:data-lazy-src|data-src|src)=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val PAGE_EXT_REGEX = Regex("""\.(?:webp|jpg|jpeg|png|avif)(?:$|\?)""", RegexOption.IGNORE_CASE)
    private val META_CONTENT_REGEX = Regex(
        """<meta[^>]+(?:property|name)=["']og:(title|image|description)["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val GENERIC_ANCHOR_LABELS = setOf("iniciar leitura", "ler", "continuar", "read", "abrir")
    private val IGNORED_IMG_TOKENS = listOf("logo", "avatar", "icon", "flagcdn", "gravatar", "emoji", "banner", "doubleclick", ".svg", ".gif")

    fun siteBySource(sourceId: String?): WpMangaSite? = sourceId?.let { SITE_BY_SOURCE[it.lowercase()] }

    fun isWpItemId(id: String): Boolean = id.startsWith(ITEM_PREFIX)

    fun buildItemId(site: WpMangaSite, slug: String): String = "$ITEM_PREFIX${site.key}__$slug"

    fun parseItemId(id: String): Pair<WpMangaSite, String>? {
        if (!id.startsWith(ITEM_PREFIX)) return null
        val rest = id.removePrefix(ITEM_PREFIX)
        val sep = rest.indexOf("__")
        if (sep <= 0) return null
        val site = SITE_BY_KEY[rest.substring(0, sep)] ?: return null
        val slug = rest.substring(sep + 2).trim('/')
        if (slug.isEmpty()) return null
        return site to slug
    }

    fun buildChapterId(site: WpMangaSite, relPath: String): String =
        "$CHAPTER_PREFIX${site.key}__${relPath.trim('/')}"

    fun parseChapterId(id: String): Pair<WpMangaSite, String>? {
        if (!id.startsWith(CHAPTER_PREFIX)) return null
        val rest = id.removePrefix(CHAPTER_PREFIX)
        val sep = rest.indexOf("__")
        if (sep <= 0) return null
        val site = SITE_BY_KEY[rest.substring(0, sep)] ?: return null
        val relPath = rest.substring(sep + 2).trim('/')
        if (relPath.isEmpty()) return null
        return site to relPath
    }

    fun decodeHtml(raw: String, stripTags: Boolean = false): String {
        var s = if (stripTags) HTML_TAG_REGEX.replace(raw, " ") else raw
        s = DEC_ENTITY_REGEX.replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.let { cp ->
                if (cp in 1..0x10FFFF) Character.toChars(cp).concatToString() else m.value
            } ?: m.value
        }
        s = HEX_ENTITY_REGEX.replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { cp ->
                if (cp in 1..0x10FFFF) Character.toChars(cp).concatToString() else m.value
            } ?: m.value
        }
        s = s.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&ndash;", "\u2013")
            .replace("&mdash;", "\u2014")
            .replace("&hellip;", "...")
            .replace("&ldquo;", "\u201C")
            .replace("&rdquo;", "\u201D")
        return WHITESPACE_REGEX.replace(s, " ").trim()
    }

    fun titlesMatch(a: String, b: String): Boolean {
        val na = KakaMangaHelper.slugifyTitle(a)
        val nb = KakaMangaHelper.slugifyTitle(b)
        return na.isNotEmpty() && na == nb
    }

    fun extractSlugFromUrl(url: String): String? {
        val clean = url.trim().trimEnd('/')
        val idx = clean.lastIndexOf('/')
        return clean.substring(idx + 1).takeIf { it.isNotBlank() }
    }

    fun parseSearchJson(rawJson: String, site: WpMangaSite): List<MangaItem> {
        val arr = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<MangaItem>()
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val slug = obj["slug"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: obj["link"]?.jsonPrimitive?.contentOrNull?.let(::extractSlugFromUrl)
                ?: continue
            if (!seen.add(slug)) continue
            val rawTitle = (obj["title"] as? JsonObject)?.get("rendered")?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = decodeHtml(rawTitle, stripTags = true).ifBlank { slug.replace('-', ' ') }
            val rawDesc = (obj["content"] as? JsonObject)?.get("rendered")?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = decodeHtml(rawDesc, stripTags = true).takeIf { it.isNotBlank() }
            val cover = ((obj["_embedded"] as? JsonObject)?.get("wp:featuredmedia") as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("source_url")?.jsonPrimitive?.contentOrNull }
                ?.takeIf { it.startsWith("http") }

            out.add(
                MangaItem(
                    id = buildItemId(site, slug),
                    title = title,
                    altTitlePtBr = title,
                    description = desc,
                    coverUrl = cover,
                    originalLanguage = "pt-br",
                ),
            )
        }
        return out
    }

    fun parseChaptersFromHtml(html: String, site: WpMangaSite): List<MangaChapter> {
        val groupedLabels = LinkedHashMap<String, String>()
        for (m in CHAPTER_LINK_REGEX.findAll(html)) {
            val href = m.groupValues[1].trim()
            val relPath = normalizeChapterRelPath(href) ?: continue
            val label = decodeHtml(m.groupValues[2], stripTags = true)
            val prev = groupedLabels[relPath]
            if (prev == null) {
                groupedLabels[relPath] = label
            } else if (isBetterChapterLabel(candidate = label, current = prev)) {
                groupedLabels[relPath] = label
            }
        }
        if (groupedLabels.isEmpty()) return emptyList()

        return groupedLabels.entries.map { (relPath, rawLabel) ->
            val number = extractChapterNumber(rawLabel, relPath)
            val cleanTitle = cleanChapterTitle(rawLabel, number)
            MangaChapter(
                id = buildChapterId(site, relPath),
                number = number,
                title = cleanTitle,
                lang = "pt-br",
                pagesCount = 0,
                group = site.label,
                publishAt = "",
                source = site.sourceId,
            )
        }.sortedByDescending { it.number?.toDoubleOrNull() ?: -1.0 }
    }

    fun extractMetaFallback(html: String, slug: String): Triple<String?, String?, String?> {
        var title: String? = null
        var image: String? = null
        var desc: String? = null
        for (m in META_CONTENT_REGEX.findAll(html)) {
            val key = m.groupValues[1].lowercase()
            val value = decodeHtml(m.groupValues[2], stripTags = true).takeIf { it.isNotBlank() } ?: continue
            when (key) {
                "title" -> if (title == null) title = value.substringBefore(" - ").trim()
                "image" -> if (image == null && value.startsWith("http")) image = value
                "description" -> if (desc == null) desc = value
            }
        }
        return Triple(title ?: slug.replace('-', ' '), image, desc)
    }

    fun extractPagesFromHtml(html: String, baseUrl: String): List<String> {
        val startMarkers = listOf("chapter-content", "reading-content", "chapter-images")
        val startIdx = startMarkers.map { html.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val scoped = if (startIdx > 0) {
            val tail = html.substring(startIdx)
            val endMarkers = listOf("chapter-nav", "<footer", "id=\"comments\"")
            val endIdx = endMarkers.map { tail.indexOf(it) }.filter { it > 0 }.minOrNull() ?: tail.length
            tail.substring(0, endIdx)
        } else {
            html
        }

        val seen = LinkedHashSet<String>()
        val pages = ArrayList<String>()
        for (m in IMG_SRC_REGEX.findAll(scoped)) {
            val rawSrc = m.groupValues[1].trim()
            if (rawSrc.isEmpty() || rawSrc.startsWith("data:", ignoreCase = true)) continue
            val url = when {
                rawSrc.startsWith("//") -> "https:$rawSrc"
                rawSrc.startsWith("/") -> "${baseUrl.trimEnd('/')}$rawSrc"
                rawSrc.startsWith("http://", ignoreCase = true) || rawSrc.startsWith("https://", ignoreCase = true) -> rawSrc
                else -> continue
            }
            val lower = url.lowercase()
            if (IGNORED_IMG_TOKENS.any { lower.contains(it) }) continue
            if (!PAGE_EXT_REGEX.containsMatchIn(lower)) continue
            if (seen.add(url)) pages.add(url)
        }
        return pages
    }

    private fun normalizeChapterRelPath(href: String): String? {
        val idx = href.indexOf("/capitulo/", ignoreCase = true)
        if (idx < 0) return null
        return href.substring(idx + 1).trim('/').takeIf { it.isNotEmpty() }
    }

    private fun isBetterChapterLabel(candidate: String, current: String): Boolean {
        val cLow = candidate.lowercase()
        val curLow = current.lowercase()
        val curGeneric = curLow in GENERIC_ANCHOR_LABELS || curLow.isEmpty()
        val candGeneric = cLow in GENERIC_ANCHOR_LABELS || cLow.isEmpty()
        return when {
            candGeneric -> false
            curGeneric -> true
            else -> candidate.length > current.length
        }
    }

    private fun extractChapterNumber(label: String, relPath: String): String? {
        CHAPTER_NUM_TEXT_REGEX.find(label)?.groupValues?.get(1)?.let { return it }
        val m = CHAPTER_NUM_SLUG_REGEX.find(relPath) ?: return null
        val capNum = m.groupValues[1]
        if (capNum.isNotEmpty()) {
            return if (m.groupValues[2].isNotEmpty()) capNum.replace('-', '.') else capNum
        }
        return m.groupValues[3].takeIf { it.isNotEmpty() }
    }

    private fun cleanChapterTitle(rawLabel: String, number: String?): String? {
        if (rawLabel.isBlank() || rawLabel.lowercase() in GENERIC_ANCHOR_LABELS) return null
        val afterColon = rawLabel.substringAfter(':', "").trim()
        val cleaned = afterColon.ifBlank { rawLabel }
        if (number != null && cleaned.equals("Capítulo $number", ignoreCase = true)) return null
        if (number != null && cleaned.equals(number, ignoreCase = true)) return null
        return cleaned.takeIf { it.isNotBlank() }
    }
}

class MangaProvider(
    private val http: KairoHttpClient,
    private val anilist: AniListClient = AniListClient(http),
    private val kitsu: KitsuClient = KitsuClient(http),
    private val tomato: TomatoProvider? = null,
) {
    companion object {
        private const val MD_API = "https://api.mangadex.org"
        const val MD_HOST = "api.mangadex.org"
        private const val KAKA_BASE = "https://www.mangagoku.com"
        val LANG_PRIORITY = listOf("pt-br", "en", "es-la", "es")
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** True se o MangaDex está em pausa (verificação anti-bot ou limite de requisições). */
    fun isMangaDexBlocked(): Boolean = http.cooldowns.active(MD_HOST) != null

    private suspend fun mdGet(path: String, params: List<Pair<String, String>>): JsonObject {
        val qs = params.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }
        val url = if (qs.isNotEmpty()) "$MD_API$path?$qs" else "$MD_API$path"
        val raw = http.getText(
            url,
            headers = mapOf("Accept" to "application/json"),
            timeoutMs = 7_500L,
            expectJson = true,
        )
        return KairoJson.parseToJsonElement(raw).jsonObject
    }

    private fun pickTitle(attrs: JsonObject): String {
        val titleMap = attrs["title"] as? JsonObject
        val altList = (attrs["altTitles"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val pt = altList.firstNotNullOfOrNull { it["pt-br"]?.jsonPrimitive?.contentOrNull }
        val en = titleMap?.get("en")?.jsonPrimitive?.contentOrNull
            ?: altList.firstNotNullOfOrNull { it["en"]?.jsonPrimitive?.contentOrNull }
        val anyTitle = titleMap?.values?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: altList.firstNotNullOfOrNull { m -> m.values.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull } }
        return pt ?: en ?: anyTitle ?: "Sem título"
    }

    private fun toMangaItem(raw: JsonObject, coverSize: String = "256"): MangaItem? {
        val id = raw["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val attrs = raw["attributes"] as? JsonObject ?: return null
        val rels = (raw["relationships"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val coverRel = rels.firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull == "cover_art" }
        val fileName = (coverRel?.get("attributes") as? JsonObject)?.get("fileName")?.jsonPrimitive?.contentOrNull
        val coverUrl = fileName?.let { "https://uploads.mangadex.org/covers/$id/$it.$coverSize.jpg" }

        val titleMap = attrs["title"] as? JsonObject
        val altList = (attrs["altTitles"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val descMap = attrs["description"] as? JsonObject
        val tags = (attrs["tags"] as? JsonArray)?.mapNotNull { el ->
            val nameObj = ((el as? JsonObject)?.get("attributes") as? JsonObject)?.get("name") as? JsonObject
            nameObj?.get("en")?.jsonPrimitive?.contentOrNull
                ?: nameObj?.values?.firstNotNullOfOrNull { it.jsonPrimitive.contentOrNull }
        }?.take(8) ?: emptyList()

        val alLink = (attrs["links"] as? JsonObject)?.get("al")?.jsonPrimitive?.contentOrNull?.toIntOrNull()

        return MangaItem(
            id = id,
            title = pickTitle(attrs),
            altTitlePtBr = altList.firstNotNullOfOrNull { it["pt-br"]?.jsonPrimitive?.contentOrNull },
            altTitleEn = titleMap?.get("en")?.jsonPrimitive?.contentOrNull
                ?: altList.firstNotNullOfOrNull { it["en"]?.jsonPrimitive?.contentOrNull }
                ?: titleMap?.get("ja-ro")?.jsonPrimitive?.contentOrNull,
            description = descMap?.get("pt-br")?.jsonPrimitive?.contentOrNull
                ?: descMap?.get("en")?.jsonPrimitive?.contentOrNull,
            year = attrs["year"]?.jsonPrimitive?.intOrNull,
            status = attrs["status"]?.jsonPrimitive?.contentOrNull,
            tags = tags,
            coverUrl = coverUrl,
            originalLanguage = attrs["originalLanguage"]?.jsonPrimitive?.contentOrNull,
            lastChapter = attrs["lastChapter"]?.jsonPrimitive?.contentOrNull,
            anilistId = alLink,
        )
    }

    private fun buildListParams(
        limit: Int,
        offset: Int,
        filter: MangaFilter,
        query: String? = null,
    ): List<Pair<String, String>> {
        val params = ArrayList<Pair<String, String>>()
        params.add("includes[]" to "cover_art")
        params.add("contentRating[]" to "safe")
        params.add("contentRating[]" to "suggestive")
        params.add("hasAvailableChapters" to "true")
        params.add("limit" to limit.coerceIn(1, 32).toString())
        params.add("offset" to offset.coerceAtLeast(0).toString())
        if (!query.isNullOrBlank()) params.add("title" to query.trim())
        filter.status?.takeIf { it in setOf("ongoing", "completed", "hiatus", "cancelled") }?.let {
            params.add("status[]" to it)
        }
        filter.demographic?.takeIf { it in setOf("shounen", "shoujo", "seinen", "josei") }?.let {
            params.add("publicationDemographic[]" to it)
        }
        val orderField = when (filter.sort) {
            "latest" -> "order[latestUploadedChapter]"
            "rating" -> "order[rating]"
            "relevance" -> "order[relevance]"
            else -> "order[followedCount]"
        }
        params.add(orderField to "desc")
        return params
    }

    /** Diagnóstico: o MangaDex devolve JSON de verdade? Testar já libera a pausa (é uma requisição só, pedida pelo usuário). */
    suspend fun probeMangaDex(): Pair<Boolean, String> {
        http.cooldowns.clear(MD_HOST)
        return try {
            val json = mdGet("/manga", listOf("limit" to "1", "contentRating[]" to "safe"))
            val ok = json["result"]?.jsonPrimitive?.contentOrNull == "ok" && (json["data"] as? JsonArray)?.isNotEmpty() == true
            if (ok) true to "API respondendo (JSON)" else false to "Resposta sem dados"
        } catch (e: SourceBlockedException) {
            false to "Pede verificação anti-bot (fora do app)"
        }
    }

    /** Diagnóstico das fontes alternativas de mangá (MangaLivre/MangaLer e Tomato). */
    suspend fun probeAltMangaSources(): Pair<Boolean, String> {
        // Diagnóstico precisa ir à rede, não ao cache.
        http.cache.removeByPrefix("wpmg:search:")
        http.cache.removeByPrefix("tom:mg:feed")
        val wp = runCatching { searchWpMangas("one piece").size }.getOrDefault(0)
        val tom = tomato
        val tomCount = if (tom != null && tom.isReady()) runCatching { tom.fetchMangaFeed().size }.getOrDefault(0) else -1
        val parts = buildList {
            add("MangaLivre/MangaLer: ${if (wp > 0) "$wp resultados" else "sem resposta"}")
            if (tomCount >= 0) add("Tomato: ${if (tomCount > 0) "$tomCount títulos" else "sem resposta"}")
        }
        return (wp > 0 || tomCount > 0) to parts.joinToString(" · ")
    }

    suspend fun popularMangas(offset: Int = 0, limit: Int = 24, filter: MangaFilter = MangaFilter()): List<MangaItem> {
        val key = "md:pop:$offset:$limit:${filter.status}:${filter.demographic}:${filter.sort}"
        // Falha vira null (não lista vazia), para ficar claro que não é "sem resultados".
        val fromMd = http.cached(key, 10 * 60_000L) {
            runCatching {
                val json = mdGet("/manga", buildListParams(limit, offset, filter))
                val arr = json["data"] as? JsonArray ?: return@runCatching null
                arr.mapNotNull { (it as? JsonObject)?.let { o -> toMangaItem(o, "256") } }
            }.getOrNull()
        } ?: emptyList()
        if (fromMd.isNotEmpty() || offset != 0 || filter.status != null || filter.demographic != null) return fromMd
        // MangaDex indisponível/bloqueado: catálogo das outras fontes, se houver.
        val tom = tomato
        return if (tom != null && tom.isReady()) {
            runCatching { tom.fetchMangaFeed().take(limit) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    suspend fun searchMangas(query: String, offset: Int = 0, limit: Int = 24, filter: MangaFilter = MangaFilter(sort = "relevance")): List<MangaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val key = "md:search:${q.lowercase()}:$offset:$limit:${filter.status}:${filter.demographic}"
        val mdResults = http.cached(key, 10 * 60_000L) {
            runCatching {
                val json = mdGet("/manga", buildListParams(limit, offset, filter, query = q))
                val arr = json["data"] as? JsonArray ?: return@runCatching null
                arr.mapNotNull { (it as? JsonObject)?.let { o -> toMangaItem(o, "256") } }
            }.getOrNull()
        } ?: emptyList()

        if (offset == 0 && filter.status == null && filter.demographic == null) {
            val tom = tomato
            val (tomResults, wpResults) = coroutineScope {
                val tomTask = async {
                    if (tom != null && tom.isReady()) {
                        runCatching { tom.searchMangas(q, 8) }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                }
                val wpTask = async {
                    if (mdResults.size < limit) searchWpMangas(q) else emptyList()
                }
                tomTask.await() to wpTask.await()
            }
            if (wpResults.isNotEmpty() || tomResults.isNotEmpty()) {
                val seenTitles = HashSet<String>().apply {
                    for (md in mdResults) {
                        listOfNotNull(md.title, md.altTitlePtBr, md.altTitleEn)
                            .map { KakaMangaHelper.slugifyTitle(it) }
                            .filter { it.isNotEmpty() }
                            .forEach(::add)
                    }
                }
                val merged = ArrayList<MangaItem>(mdResults)
                for (item in tomResults + wpResults) {
                    val slugKey = KakaMangaHelper.slugifyTitle(item.title)
                    if (slugKey.isNotEmpty() && seenTitles.add(slugKey)) merged.add(item)
                    if (merged.size >= limit) break
                }
                return merged
            }
        }
        return mdResults
    }

    suspend fun chaptersForLang(mangaId: String, lang: String): Pair<List<MangaChapter>, Int> {
        val key = "md:ch:$mangaId:$lang"
        return http.cached(key, 10 * 60_000L) {
            fun baseFeedParams(offset: Int) = listOf(
                "limit" to "500",
                "offset" to offset.toString(),
                "order[chapter]" to "desc",
                "translatedLanguage[]" to lang,
                "contentRating[]" to "safe",
                "contentRating[]" to "suggestive",
                "includeExternalUrl" to "0",
                "includes[]" to "scanlation_group",
            )

            val first = mdGet("/manga/$mangaId/feed", baseFeedParams(0))
            val total = first["total"]?.jsonPrimitive?.intOrNull ?: 0
            val allRaw = ArrayList<JsonObject>()
            (first["data"] as? JsonArray)?.mapNotNullTo(allRaw) { it as? JsonObject }

            val maxTotal = total.coerceAtMost(2000)
            if (maxTotal > 500) {
                coroutineScope {
                    (500 until maxTotal step 500).map { off ->
                        async { runCatching { mdGet("/manga/$mangaId/feed", baseFeedParams(off)) }.getOrNull() }
                    }.awaitAll().forEach { res ->
                        (res?.get("data") as? JsonArray)?.mapNotNullTo(allRaw) { it as? JsonObject }
                    }
                }
            }

            val seen = HashSet<String>()
            val out = ArrayList<MangaChapter>()
            for (raw in allRaw) {
                val cid = raw["id"]?.jsonPrimitive?.contentOrNull ?: continue
                if (!seen.add(cid)) continue
                val attrs = raw["attributes"] as? JsonObject ?: continue
                val group = (raw["relationships"] as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull == "scanlation_group" }
                    ?.let { (it["attributes"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                out.add(
                    MangaChapter(
                        id = cid,
                        number = attrs["chapter"]?.jsonPrimitive?.contentOrNull,
                        title = attrs["title"]?.jsonPrimitive?.contentOrNull,
                        lang = attrs["translatedLanguage"]?.jsonPrimitive?.contentOrNull ?: lang,
                        pagesCount = attrs["pages"]?.jsonPrimitive?.intOrNull ?: 0,
                        group = group,
                        publishAt = attrs["publishAt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        source = "mangadex",
                    ),
                )
            }
            out to total
        } ?: (emptyList<MangaChapter>() to 0)
    }

    suspend fun langTotals(mangaId: String): Map<String, Int> = coroutineScope {
        if (WpMangaHelper.isWpItemId(mangaId)) return@coroutineScope emptyMap()
        http.cached("md:totals:$mangaId", 15 * 60_000L) {
            LANG_PRIORITY.map { lang ->
                async {
                    val total = runCatching {
                        val res = mdGet(
                            "/manga/$mangaId/feed",
                            listOf(
                                "limit" to "1",
                                "translatedLanguage[]" to lang,
                                "contentRating[]" to "safe",
                                "contentRating[]" to "suggestive",
                                "includeExternalUrl" to "0",
                            ),
                        )
                        res["total"]?.jsonPrimitive?.intOrNull ?: 0
                    }.getOrDefault(0)
                    lang to total
                }
            }.awaitAll().toMap()
        } ?: emptyMap()
    }

    /**
     * Estágio 1 (Rápido): carrega metadados do mangá e os capítulos do idioma preferido
     * em PARALELO, exibindo a lista imediatamente sem esperar recomendações ou contadores extras.
     */
    suspend fun mangaDetail(
        mangaId: String,
        preferredLang: String = "pt-br",
        forceSource: String? = null,
    ): MangaDetailData = coroutineScope {
        val tom = tomato
        if (TomatoParser.isTomatoMangaId(mangaId) && tom != null) {
            if (forceSource == null || forceSource == "tomato") {
                if (tom.isReady()) {
                    val tomDetail = runCatching {
                        tom.fetchMangaDetail(MangaItem(id = mangaId, title = ""))
                    }.getOrNull()
                    if (tomDetail != null) {
                        val recs = runCatching { mangaRecommendations(mangaId, tomDetail.manga) }.getOrDefault(emptyList())
                        return@coroutineScope tomDetail.copy(recommendations = recs)
                    }
                }
            } else {
                val baseItem = runCatching {
                    tom.fetchMangaDetail(MangaItem(id = mangaId, title = "")).manga
                }.getOrNull()
                if (baseItem != null) {
                    val forcedWp = WpMangaHelper.siteBySource(forceSource)
                    val chs = when {
                        forcedWp != null -> fetchWpChaptersForManga(baseItem, onlySite = forcedWp)
                        forceSource == "kakamanga" -> fetchKakaChaptersForManga(baseItem)
                        else -> emptyList()
                    }
                    return@coroutineScope MangaDetailData(
                        manga = baseItem,
                        author = null,
                        chapters = chs,
                        source = forceSource,
                        loadedLang = if (forceSource == "kakamanga") "en" else "pt-br",
                        langTotals = emptyMap(),
                        recommendations = emptyList(),
                    )
                }
            }
        }
        WpMangaHelper.parseItemId(mangaId)?.let { (site, slug) ->
            return@coroutineScope loadDirectWpMangaDetail(site, slug, preferredLang, forceSource)
        }

        val rawMangaTask = async {
            http.cached("md:item:$mangaId", 15 * 60_000L) {
                mdGet(
                    "/manga/$mangaId",
                    listOf("includes[]" to "cover_art", "includes[]" to "author", "includes[]" to "artist"),
                )["data"]?.jsonObject
            }
        }
        val forcedWpSite = WpMangaHelper.siteBySource(forceSource)
        val explicitSource = forceSource == "kakamanga" || forcedWpSite != null
        val preferredChaptersTask = if (!explicitSource) {
            async { runCatching { chaptersForLang(mangaId, preferredLang) }.getOrDefault(emptyList<MangaChapter>() to 0) }
        } else {
            null
        }

        val rawManga = rawMangaTask.await() ?: throw IllegalStateException("Mangá não encontrado")
        val mangaBase = toMangaItem(rawManga, "512") ?: throw IllegalStateException("Mangá inválido")
        val author = (rawManga["relationships"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull == "author" }
            ?.let { (it["attributes"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }

        var chapters = emptyList<MangaChapter>()
        var loadedLang = preferredLang
        var source = "mangadex"
        val initialTotals = LinkedHashMap<String, Int>()

        if (forcedWpSite != null) {
            chapters = fetchWpChaptersForManga(mangaBase, onlySite = forcedWpSite)
            loadedLang = "pt-br"
            source = forcedWpSite.sourceId
        } else if (forceSource == "kakamanga") {
            chapters = fetchKakaChaptersForManga(mangaBase)
            loadedLang = "en"
            source = "kakamanga"
        } else if (forceSource == "tomato") {
            chapters = tomato?.fetchMangaChaptersByTitle(mangaBase).orEmpty()
            loadedLang = "pt-br"
            source = "tomato"
        } else {
            val (prefChs, prefTotal) = preferredChaptersTask?.await() ?: (emptyList<MangaChapter>() to 0)
            initialTotals[preferredLang] = prefTotal
            if (prefChs.isNotEmpty()) {
                chapters = prefChs
                loadedLang = preferredLang
            } else {
                // Antes de cair para EN/ES no MangaDex, tenta os provedores PT-BR (Tomato -> MangaLivre -> MangaLer)
                if (preferredLang == "pt-br") {
                    if (tom != null && tom.isReady()) {
                        val tomChs = runCatching { tom.fetchMangaChaptersByTitle(mangaBase) }.getOrDefault(emptyList())
                        if (tomChs.isNotEmpty()) {
                            chapters = tomChs
                            loadedLang = "pt-br"
                            source = "tomato"
                        }
                    }
                    if (chapters.isEmpty()) {
                        val (wpChs, wpSite) = fetchWpChaptersForMangaWithSite(mangaBase)
                        if (wpChs.isNotEmpty() && wpSite != null) {
                            chapters = wpChs
                            loadedLang = "pt-br"
                            source = wpSite.sourceId
                        }
                    }
                }
                if (chapters.isEmpty()) {
                    val remaining = LANG_PRIORITY.filter { it != preferredLang }
                    for (lang in remaining) {
                        val (chs, tot) = runCatching { chaptersForLang(mangaId, lang) }.getOrDefault(emptyList<MangaChapter>() to 0)
                        initialTotals[lang] = tot
                        if (chs.isNotEmpty()) {
                            chapters = chs
                            loadedLang = lang
                            break
                        }
                    }
                }
                if (chapters.isEmpty()) {
                    val kakaChs = fetchKakaChaptersForManga(mangaBase)
                    if (kakaChs.isNotEmpty()) {
                        chapters = kakaChs
                        loadedLang = "en"
                        source = "kakamanga"
                    }
                }
            }
        }

        MangaDetailData(
            manga = mangaBase,
            author = author,
            chapters = chapters,
            source = source,
            loadedLang = loadedLang,
            langTotals = initialTotals,
            recommendations = emptyList(),
        )
    }

    /**
     * Estágio 2 (Background não-bloqueante): completa contadores de todos os idiomas,
     * sondagem silenciosa de KakaManga quando PT-BR tem poucos capítulos,
     * fallback de capa (AniList/Kitsu se ausente) e recomendações relacionadas.
     */
    suspend fun fetchMangaDetailExtras(detail: MangaDetailData): MangaDetailData = coroutineScope {
        val coverTask = async {
            detail.manga.coverUrl
                ?: anilist.fetchCover(detail.manga.altTitleEn ?: detail.manga.title, detail.manga.anilistId, isManga = true)
                ?: kitsu.fetchMangaCover(detail.manga.altTitleEn ?: detail.manga.title)
        }
        val totalsTask = async { langTotals(detail.manga.id) }
        val recsTask = async { mangaRecommendations(detail.manga.id, detail.manga) }
        val kakaProbeTask = if (detail.source == "mangadex" && detail.chapters.size <= 15) {
            async { runCatching { fetchKakaChaptersForManga(detail.manga).size.takeIf { it > 0 } }.getOrNull() }
        } else {
            null
        }

        val totals = totalsTask.await().ifEmpty { detail.langTotals }
        detail.copy(
            manga = detail.manga.copy(coverUrl = coverTask.await()),
            langTotals = totals,
            recommendations = recsTask.await(),
            kakaAvailableCount = kakaProbeTask?.await() ?: detail.kakaAvailableCount,
        )
    }

    suspend fun chapterPages(chapterId: String): List<String> {
        if (TomatoParser.isTomatoChapterId(chapterId)) {
            return tomato?.fetchChapterPages(chapterId).orEmpty()
        }
        WpMangaHelper.parseChapterId(chapterId)?.let { (site, relPath) ->
            return http.cached("wpmg:pages:$chapterId", 60 * 60_000L) {
                val html = http.getText("${site.baseUrl}/$relPath/", timeoutMs = 8_500L)
                WpMangaHelper.extractPagesFromHtml(html, site.baseUrl)
            } ?: emptyList()
        }

        val kaka = KakaMangaHelper.parseKakaChapterId(chapterId)
        if (kaka != null) {
            return http.cached("kaka:pages:$chapterId", 60 * 60_000L) {
                val html = http.getText("$KAKA_BASE/manga/${kaka.first}/${kaka.second}", timeoutMs = 8_500L)
                KakaMangaHelper.extractPagesFromHtml(html)
            } ?: emptyList()
        }

        return http.cached("md:pages:$chapterId", 20 * 60_000L) {
            val res = mdGet("/at-home/server/$chapterId", emptyList())
            val baseUrl = res["baseUrl"]?.jsonPrimitive?.contentOrNull?.trimEnd('/') ?: "https://uploads.mangadex.org"
            val ch = res["chapter"] as? JsonObject ?: return@cached emptyList()
            val hash = ch["hash"]?.jsonPrimitive?.contentOrNull ?: return@cached emptyList()
            val data = (ch["data"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            val dataSaver = (ch["dataSaver"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            val files = data.ifEmpty { dataSaver }
            val quality = if (data.isNotEmpty()) "data" else "data-saver"
            files.map { file -> "$baseUrl/$quality/$hash/$file" }
        } ?: emptyList()
    }

    private suspend fun searchWpSite(site: WpMangaSite, query: String): List<MangaItem> {
        val key = "wpmg:search:${site.key}:${query.lowercase()}"
        return http.cached(key, 10 * 60_000L) {
            runCatching {
                val url = "${site.baseUrl}/wp-json/wp/v2/manga?search=${enc(query)}&_embed=1&per_page=10"
                val raw = http.getJson(url, timeoutMs = 5_000L)
                WpMangaHelper.parseSearchJson(raw, site)
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    private suspend fun searchWpMangas(query: String): List<MangaItem> = coroutineScope {
        WpMangaHelper.SITES.map { site -> async { searchWpSite(site, query) } }
            .awaitAll()
            .flatten()
    }

    private suspend fun loadDirectWpMangaDetail(
        site: WpMangaSite,
        slug: String,
        preferredLang: String = "pt-br",
        forceSource: String? = null,
    ): MangaDetailData = coroutineScope {
        val metaTask = async {
            runCatching {
                val raw = http.getJson("${site.baseUrl}/wp-json/wp/v2/manga?slug=${enc(slug)}&_embed=1", timeoutMs = 6_000L)
                WpMangaHelper.parseSearchJson(raw, site).firstOrNull()
            }.getOrNull()
        }
        val htmlTask = async {
            runCatching { http.getText("${site.baseUrl}/manga/$slug/", timeoutMs = 8_500L) }.getOrDefault("")
        }
        val html = htmlTask.await()
        val (fbTitle, fbCover, fbDesc) = WpMangaHelper.extractMetaFallback(html, slug)
        val meta = metaTask.await()
        val item = meta?.copy(
            coverUrl = meta.coverUrl ?: fbCover,
            description = meta.description ?: fbDesc,
        ) ?: MangaItem(
            id = WpMangaHelper.buildItemId(site, slug),
            title = fbTitle ?: slug.replace('-', ' '),
            altTitlePtBr = fbTitle,
            description = fbDesc,
            coverUrl = fbCover,
            originalLanguage = "pt-br",
        )

        val forcedWp = WpMangaHelper.siteBySource(forceSource)
        if (forceSource == "kakamanga") {
            val kakaChs = fetchKakaChaptersForManga(item)
            return@coroutineScope MangaDetailData(
                manga = item,
                author = null,
                chapters = kakaChs,
                source = "kakamanga",
                loadedLang = "en",
                langTotals = emptyMap(),
                recommendations = emptyList(),
            )
        }
        if (forcedWp != null && forcedWp != site) {
            val wpChs = fetchWpChaptersForManga(item, onlySite = forcedWp)
            return@coroutineScope MangaDetailData(
                manga = item,
                author = null,
                chapters = wpChs,
                source = forcedWp.sourceId,
                loadedLang = "pt-br",
                langTotals = emptyMap(),
                recommendations = emptyList(),
            )
        }
        if (forceSource == null && preferredLang != "pt-br") {
            val mdMatch = runCatching {
                val json = mdGet("/manga", buildListParams(5, 0, MangaFilter(sort = "relevance"), query = item.title))
                (json["data"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.let { o -> toMangaItem(o, "256") } }
                    ?.firstOrNull { md ->
                        listOfNotNull(md.title, md.altTitlePtBr, md.altTitleEn)
                            .any { WpMangaHelper.titlesMatch(it, item.title) }
                    }
            }.getOrNull()
            if (mdMatch != null) {
                val (chs, tot) = runCatching { chaptersForLang(mdMatch.id, preferredLang) }
                    .getOrDefault(emptyList<MangaChapter>() to 0)
                return@coroutineScope MangaDetailData(
                    manga = item,
                    author = null,
                    chapters = chs,
                    source = "mangadex",
                    loadedLang = preferredLang,
                    langTotals = mapOf(preferredLang to tot),
                    recommendations = emptyList(),
                )
            }
        }

        val chapters = WpMangaHelper.parseChaptersFromHtml(html, site)
        MangaDetailData(
            manga = item,
            author = null,
            chapters = chapters,
            source = site.sourceId,
            loadedLang = "pt-br",
            langTotals = emptyMap(),
            recommendations = emptyList(),
        )
    }

    private suspend fun fetchWpChaptersForManga(manga: MangaItem, onlySite: WpMangaSite): List<MangaChapter> =
        fetchWpChaptersForMangaWithSite(manga, listOf(onlySite)).first

    private suspend fun fetchWpChaptersForMangaWithSite(
        manga: MangaItem,
        sites: List<WpMangaSite> = WpMangaHelper.SITES,
    ): Pair<List<MangaChapter>, WpMangaSite?> {
        val candidateTitles = listOfNotNull(manga.altTitlePtBr, manga.title, manga.altTitleEn).distinct()
        for (site in sites) {
            val cachedKey = "wpmg:ch:${site.key}:${manga.id}"
            val chapters = http.cached(cachedKey, 15 * 60_000L) {
                var resolved = emptyList<MangaChapter>()
                outer@ for (title in candidateTitles) {
                    val hits = searchWpSite(site, title)
                    val matchedSlug = hits.firstOrNull { WpMangaHelper.titlesMatch(it.title, title) }
                        ?.let { WpMangaHelper.parseItemId(it.id)?.second }
                        ?: KakaMangaHelper.slugifyTitle(title).takeIf { it.isNotEmpty() }
                    if (matchedSlug != null) {
                        val html = runCatching {
                            http.getText("${site.baseUrl}/manga/$matchedSlug/", timeoutMs = 6_500L)
                        }.getOrNull()
                        if (html != null) {
                            val parsed = WpMangaHelper.parseChaptersFromHtml(html, site)
                            if (parsed.isNotEmpty()) {
                                resolved = parsed
                                break@outer
                            }
                        }
                    }
                }
                resolved
            } ?: emptyList()
            if (chapters.isNotEmpty()) return chapters to site
        }
        return emptyList<MangaChapter>() to null
    }

    private suspend fun fetchKakaChaptersForManga(manga: MangaItem): List<MangaChapter> {
        return http.cached("kaka:chapters:${manga.id}", 15 * 60_000L) {
            val titles = listOfNotNull(manga.altTitleEn, manga.title, manga.altTitlePtBr).distinct()
            for (title in titles) {
                val baseSlug = KakaMangaHelper.slugifyTitle(title)
                if (baseSlug.isEmpty()) continue
                val candidates = listOf(baseSlug, baseSlug.removeSuffix("-official")).distinct()
                for (slug in candidates) {
                    val ok = runCatching {
                        val html = http.getText("$KAKA_BASE/manga/$slug", timeoutMs = 5_000L)
                        html.contains("window.chapter_data") || html.contains("/api/manga/")
                    }.getOrDefault(false)
                    if (!ok) continue

                    val raw = runCatching {
                        http.getJson("$KAKA_BASE/api/manga/$slug/chapters?limit=-1", timeoutMs = 6_500L)
                    }.getOrNull() ?: continue
                    val root = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                    val list = (root["data"] as? JsonObject)?.get("chapters") as? JsonArray ?: continue
                    val out = list.mapNotNull { el ->
                        val c = el as? JsonObject ?: return@mapNotNull null
                        val chSlug = c["chapter_slug"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        val chNum = c["chapter_num"]?.jsonPrimitive?.contentOrNull
                        val chName = c["chapter_name"]?.jsonPrimitive?.contentOrNull
                        MangaChapter(
                            id = "${KakaMangaHelper.KAKA_PREFIX}${slug}__$chSlug",
                            number = chNum,
                            title = chName?.takeIf { it != "Chapter $chNum" },
                            lang = "en",
                            pagesCount = 0,
                            group = "KakaManga",
                            publishAt = c["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            source = "kakamanga",
                        )
                    }
                    if (out.isNotEmpty()) return@cached out
                }
            }
            emptyList()
        } ?: emptyList()
    }

    private suspend fun mangaRecommendations(selfId: String, self: MangaItem): List<MangaItem> {
        return http.cached("md:recs:$selfId", 60 * 60_000L) {
            val candidates = listOfNotNull(self.altTitleEn, self.title).distinct()
            var relatedTitles = emptyList<String>()
            for (c in candidates) {
                relatedTitles = anilist.fetchMangaRelationTitles(c)
                if (relatedTitles.isNotEmpty()) break
            }
            if (relatedTitles.isEmpty()) return@cached emptyList()

            val seenIds = hashSetOf(selfId)
            val seenTitles = hashSetOf(self.title.lowercase())
            val out = ArrayList<MangaItem>()
            coroutineScope {
                relatedTitles.take(6).map { title ->
                    async { runCatching { searchMangas(title, 0, 1).firstOrNull() }.getOrNull() }
                }.awaitAll().forEach { hit ->
                    if (hit != null && seenIds.add(hit.id) && seenTitles.add(hit.title.lowercase())) {
                        out.add(hit)
                    }
                }
            }
            out
        } ?: emptyList()
    }
}

/** Status do MangaDex (inglês) em português para mostrar na tela; desconhecido fica como veio. */
fun mangaStatusPt(raw: String?): String? = when (raw?.trim()?.lowercase()) {
    null, "" -> null
    "ongoing" -> "Em andamento"
    "completed" -> "Completo"
    "hiatus" -> "Em hiato"
    "cancelled" -> "Cancelado"
    else -> raw.trim()
}
