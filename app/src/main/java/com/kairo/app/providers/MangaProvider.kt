package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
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
    val source: String, // "mangadex" | "kakamanga"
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

class MangaProvider(
    private val http: KairoHttpClient,
    private val anilist: AniListClient = AniListClient(http),
    private val kitsu: KitsuClient = KitsuClient(http),
) {
    companion object {
        private const val MD_API = "https://api.mangadex.org"
        private const val KAKA_BASE = "https://www.kakamanga.com"
        val LANG_PRIORITY = listOf("pt-br", "en", "es-la", "es")
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private suspend fun mdGet(path: String, params: List<Pair<String, String>>): JsonObject {
        val qs = params.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }
        val url = if (qs.isNotEmpty()) "$MD_API$path?$qs" else "$MD_API$path"
        val raw = http.getText(
            url,
            headers = mapOf("Accept" to "application/json"),
            timeoutMs = 7_500L,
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

    suspend fun popularMangas(offset: Int = 0, limit: Int = 24, filter: MangaFilter = MangaFilter()): List<MangaItem> {
        val key = "md:pop:$offset:$limit:${filter.status}:${filter.demographic}:${filter.sort}"
        return http.cached(key, 10 * 60_000L) {
            runCatching {
                val json = mdGet("/manga", buildListParams(limit, offset, filter))
                val arr = json["data"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { (it as? JsonObject)?.let { o -> toMangaItem(o, "256") } }
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    suspend fun searchMangas(query: String, offset: Int = 0, limit: Int = 24, filter: MangaFilter = MangaFilter(sort = "relevance")): List<MangaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val key = "md:search:${q.lowercase()}:$offset:$limit:${filter.status}:${filter.demographic}"
        return http.cached(key, 10 * 60_000L) {
            runCatching {
                val json = mdGet("/manga", buildListParams(limit, offset, filter, query = q))
                val arr = json["data"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { (it as? JsonObject)?.let { o -> toMangaItem(o, "256") } }
            }.getOrDefault(emptyList())
        } ?: emptyList()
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
        val rawMangaTask = async {
            http.cached("md:item:$mangaId", 15 * 60_000L) {
                mdGet(
                    "/manga/$mangaId",
                    listOf("includes[]" to "cover_art", "includes[]" to "author", "includes[]" to "artist"),
                )["data"]?.jsonObject
            }
        }
        val preferredChaptersTask = if (forceSource != "kakamanga") {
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

        if (forceSource != "kakamanga") {
            val (prefChs, prefTotal) = preferredChaptersTask?.await() ?: (emptyList<MangaChapter>() to 0)
            initialTotals[preferredLang] = prefTotal
            if (prefChs.isNotEmpty()) {
                chapters = prefChs
                loadedLang = preferredLang
            } else {
                // Only check remaining languages if preferredLang returned 0 chapters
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
        }

        if (chapters.isEmpty() || forceSource == "kakamanga") {
            val kakaChs = fetchKakaChaptersForManga(mangaBase)
            if (kakaChs.isNotEmpty()) {
                chapters = kakaChs
                loadedLang = "en"
                source = "kakamanga"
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
                        http.getText("$KAKA_BASE/api/manga/$slug/chapters?limit=-1", timeoutMs = 6_500L)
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
