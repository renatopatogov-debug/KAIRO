package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.SkipInterval
import com.kairo.app.model.SkipTimes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.roundToInt

data class AniListMedia(
    val id: Int,
    val idMal: Int?,
    val titleRomaji: String?,
    val titleEnglish: String?,
    val titleNative: String?,
    val averageScore: Int?,
    val genres: List<String>,
    val bannerImage: String?,
    val coverUrl: String?,
    val description: String?,
    val episodes: Int?,
    val status: String?,
    val seasonYear: Int?,
) {
    val bestTitle: String
        get() = titleEnglish ?: titleRomaji ?: titleNative ?: "Sem título"
}

data class AniZipEpisodeMeta(
    val episodeNumber: Int?,
    val absoluteEpisodeNumber: Int?,
    val titlePtBr: String?,
    val image: String?,
    val lengthMinutes: Int?,
)

data class AniZipMapping(
    val titlePtBr: String?,
    val episodes: Map<String, AniZipEpisodeMeta>,
)

object TitleMatcher {
    private val APOSTROPHES = Regex("['’]")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val COMBINING = Regex("[\\p{InCombiningDiacriticalMarks}]")
    private val BRACKETS = Regex("[\\[\\(][^\\]\\)]*[\\]\\)]")
    private val NOISE_WORDS = Regex("\\b(dublado|legendado|dub|sub|pt-?br|season|temporada|part|parte)\\b", RegexOption.IGNORE_CASE)
    private val HTML_BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val HTML_TAG = Regex("<[^>]+>")
    private val MULTI_NEWLINE = Regex("\\n{3,}")

    fun normalize(s: String): String {
        val nfd = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        return COMBINING.replace(nfd, "")
            .let { APOSTROPHES.replace(it, "") }
            .let { NON_ALNUM.replace(it, " ") }
            .trim()
    }

    fun similarity(a: String, b: String): Double {
        val na = normalize(a)
        val nb = normalize(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        fun bigrams(s: String): Set<String> {
            if (s.length < 2) return setOf(s)
            val set = HashSet<String>(s.length)
            for (i in 0 until s.length - 1) {
                set.add(s.substring(i, i + 2))
            }
            return set
        }
        val ga = bigrams(na)
        val gb = bigrams(nb)
        if (ga.isEmpty() || gb.isEmpty()) return 0.0
        var inter = 0
        for (g in ga) if (gb.contains(g)) inter++
        return (2.0 * inter) / (ga.size + gb.size)
    }

    fun cleanTitleForMatch(s: String): String {
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        return COMBINING.replace(nfd, "")
            .lowercase()
            .let { BRACKETS.replace(it, " ") }
            .let { NOISE_WORDS.replace(it, " ") }
            .let { NON_ALNUM.replace(it, " ") }
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun tomatoScore(query: String, candidate: String): Int {
        val qClean = cleanTitleForMatch(query)
        val cClean = cleanTitleForMatch(candidate)
        if (qClean.isEmpty() || cClean.isEmpty()) return 0
        if (qClean == cClean) return 100
        if (cClean.contains(qClean) || qClean.contains(cClean)) return 92
        val qTokens = qClean.split(" ").filter { it.length > 1 }.toSet()
        val cTokens = cClean.split(" ").filter { it.length > 1 }.toSet()
        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0
        val inter = qTokens.count { cTokens.contains(it) }
        return ((inter.toDouble() / max(qTokens.size, cTokens.size)) * 100.0).roundToInt()
    }

    fun cleanDescription(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return raw
            .let { HTML_BR.replace(it, "\n") }
            .let { HTML_TAG.replace(it, "") }
            .let { MULTI_NEWLINE.replace(it, "\n\n") }
            .trim()
            .takeIf { it.isNotEmpty() }
    }
}

class AniListClient(private val http: KairoHttpClient) {
    companion object {
        private const val API = "https://graphql.anilist.co"
        private const val MEDIA_FIELDS = """
            id
            idMal
            title { romaji english native }
            averageScore
            genres
            bannerImage
            coverImage { extraLarge large }
            description(asHtml: false)
            episodes
            status
            seasonYear
        """
    }

    private suspend fun gql(query: String, variables: JsonObject): JsonObject? {
        val body = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString()
        val raw = runCatching {
            http.postJson(API, body, timeoutMs = 6_000L)
        }.getOrNull() ?: return null
        val root = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        return root["data"] as? JsonObject
    }

    private fun parseMedia(obj: JsonObject?): AniListMedia? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return null
        val titleObj = obj["title"] as? JsonObject
        val coverObj = obj["coverImage"] as? JsonObject
        val genresArr = (obj["genres"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
        return AniListMedia(
            id = id,
            idMal = obj["idMal"]?.jsonPrimitive?.intOrNull,
            titleRomaji = titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull,
            titleEnglish = titleObj?.get("english")?.jsonPrimitive?.contentOrNull,
            titleNative = titleObj?.get("native")?.jsonPrimitive?.contentOrNull,
            averageScore = obj["averageScore"]?.jsonPrimitive?.intOrNull,
            genres = genresArr,
            bannerImage = obj["bannerImage"]?.jsonPrimitive?.contentOrNull,
            coverUrl = coverObj?.get("extraLarge")?.jsonPrimitive?.contentOrNull
                ?: coverObj?.get("large")?.jsonPrimitive?.contentOrNull,
            description = TitleMatcher.cleanDescription(obj["description"]?.jsonPrimitive?.contentOrNull),
            episodes = obj["episodes"]?.jsonPrimitive?.intOrNull,
            status = obj["status"]?.jsonPrimitive?.contentOrNull,
            seasonYear = obj["seasonYear"]?.jsonPrimitive?.intOrNull,
        )
    }

    private fun bestMatchScore(media: AniListMedia, wanted: String): Double {
        return listOfNotNull(media.titleRomaji, media.titleEnglish, media.titleNative)
            .maxOfOrNull { TitleMatcher.similarity(it, wanted) } ?: 0.0
    }

    suspend fun fetchTrendingAnime(perPage: Int = 12): List<AnimeItem> {
        return http.cached("anilist:trending:$perPage", 15 * 60_000L) {
            val data = gql(
                """
                query (${'$'}perPage: Int) {
                  Page(page: 1, perPage: ${'$'}perPage) {
                    media(type: ANIME, sort: TRENDING_DESC, isAdult: false) { $MEDIA_FIELDS }
                  }
                }
                """.trimIndent(),
                buildJsonObject { put("perPage", perPage) },
            ) ?: return@cached emptyList()
            val arr = (data["Page"] as? JsonObject)?.get("media") as? JsonArray ?: return@cached emptyList()
            arr.mapNotNull { el ->
                val m = parseMedia(el as? JsonObject) ?: return@mapNotNull null
                AnimeItem(
                    id = "al_${m.id}",
                    source = "anilist",
                    title = m.bestTitle,
                    titleEn = m.titleEnglish ?: m.titleRomaji,
                    year = m.seasonYear,
                    status = m.status,
                    synopsis = m.description,
                    posterUrl = m.coverUrl,
                    bannerUrl = m.bannerImage,
                    score = m.averageScore,
                    genres = m.genres,
                    malId = m.idMal,
                    anilistId = m.id,
                )
            }
        } ?: emptyList()
    }

    suspend fun enrichAnime(name: String, nameEn: String? = null): AniListMedia? {
        val queries = listOfNotNull(nameEn?.trim()?.takeIf { it.isNotEmpty() }, name.trim().takeIf { it.isNotEmpty() })
            .distinct()
            .take(2)
        if (queries.isEmpty()) return null
        val key = "anilist:enrich:${queries.joinToString("|").lowercase()}"
        return http.cached(key, 60 * 60_000L) {
            val varDefs = queries.indices.joinToString(", ") { "\$q$it: String" }
            val aliases = queries.indices.joinToString("\n") {
                "m$it: Media(search: \$q$it, type: ANIME, isAdult: false) { $MEDIA_FIELDS }"
            }
            val vars = buildJsonObject {
                queries.forEachIndexed { idx, q -> put("q$idx", q) }
            }
            val data = gql("query ($varDefs) { $aliases }", vars) ?: return@cached null
            var best: AniListMedia? = null
            var bestScore = 0.0
            queries.forEachIndexed { idx, wanted ->
                val m = parseMedia(data["m$idx"] as? JsonObject) ?: return@forEachIndexed
                val s = bestMatchScore(m, wanted) + if (idx == 0) 0.05 else 0.0
                if (s > bestScore) {
                    bestScore = s
                    best = m
                }
            }
            best?.takeIf { bestScore >= 0.35 }
        }
    }

    suspend fun fetchAnimeRecs(name: String, nameEn: String? = null): List<AniListMedia> {
        val q = nameEn?.trim()?.takeIf { it.isNotEmpty() } ?: name.trim()
        if (q.isEmpty()) return emptyList()
        return http.cached("anilist:recs:${q.lowercase()}", 60 * 60_000L) {
            val data = gql(
                """
                query (${'$'}q: String) {
                  Media(search: ${'$'}q, type: ANIME, isAdult: false) {
                    recommendations(perPage: 10, sort: RATING_DESC) {
                      nodes { mediaRecommendation { $MEDIA_FIELDS } }
                    }
                  }
                }
                """.trimIndent(),
                buildJsonObject { put("q", q) },
            ) ?: return@cached emptyList()
            val nodes = ((data["Media"] as? JsonObject)
                ?.get("recommendations") as? JsonObject)
                ?.get("nodes") as? JsonArray ?: return@cached emptyList()
            val seen = HashSet<Int>()
            nodes.mapNotNull { node ->
                val rec = (node as? JsonObject)?.get("mediaRecommendation") as? JsonObject
                val m = parseMedia(rec) ?: return@mapNotNull null
                if (seen.add(m.id)) m else null
            }
        } ?: emptyList()
    }

    suspend fun fetchCover(search: String?, alId: Int?, isManga: Boolean): String? {
        val key = "anilist:cover:${if (isManga) "m" else "a"}:${alId ?: search?.lowercase()}"
        return http.cached(key, 24 * 3600_000L) {
            val typeStr = if (isManga) "MANGA" else "ANIME"
            val data = if (alId != null && alId > 0) {
                gql(
                    "query (\$id: Int) { Media(id: \$id, type: $typeStr) { coverImage { extraLarge large } } }",
                    buildJsonObject { put("id", alId) },
                )
            } else if (!search.isNullOrBlank()) {
                gql(
                    "query (\$q: String) { Media(search: \$q, type: $typeStr) { title { romaji english native } coverImage { extraLarge large } } }",
                    buildJsonObject { put("q", search.trim()) },
                )
            } else null

            val media = data?.get("Media") as? JsonObject ?: return@cached null
            if (alId == null && !search.isNullOrBlank()) {
                val t = media["title"] as? JsonObject
                val ok = listOf(
                    t?.get("english")?.jsonPrimitive?.contentOrNull,
                    t?.get("romaji")?.jsonPrimitive?.contentOrNull,
                    t?.get("native")?.jsonPrimitive?.contentOrNull,
                ).any { it != null && TitleMatcher.similarity(search, it) >= 0.45 }
                if (!ok) return@cached null
            }
            val cov = media["coverImage"] as? JsonObject
            cov?.get("extraLarge")?.jsonPrimitive?.contentOrNull
                ?: cov?.get("large")?.jsonPrimitive?.contentOrNull
        }
    }

    suspend fun fetchMangaRelationTitles(name: String): List<String> {
        val wanted = name.trim()
        if (wanted.isEmpty()) return emptyList()
        return http.cached("anilist:mrel:${wanted.lowercase()}", 60 * 60_000L) {
            val data = gql(
                """
                query (${'$'}q: String) {
                  Media(search: ${'$'}q, type: MANGA, isAdult: false) {
                    relations {
                      edges {
                        node { type title { romaji english } }
                      }
                    }
                  }
                }
                """.trimIndent(),
                buildJsonObject { put("q", wanted) },
            ) ?: return@cached emptyList()
            val edges = ((data["Media"] as? JsonObject)
                ?.get("relations") as? JsonObject)
                ?.get("edges") as? JsonArray ?: return@cached emptyList()
            edges.mapNotNull { edge ->
                val node = (edge as? JsonObject)?.get("node") as? JsonObject ?: return@mapNotNull null
                if (node["type"]?.jsonPrimitive?.contentOrNull != "MANGA") return@mapNotNull null
                val titleObj = node["title"] as? JsonObject ?: return@mapNotNull null
                titleObj["english"]?.jsonPrimitive?.contentOrNull
                    ?: titleObj["romaji"]?.jsonPrimitive?.contentOrNull
            }.distinct()
        } ?: emptyList()
    }
}

class AniZipClient(private val http: KairoHttpClient) {
    suspend fun fetchMapping(anilistId: Int): AniZipMapping? {
        if (anilistId <= 0) return null
        return http.cached("anizip:$anilistId", 12 * 3600_000L) {
            val raw = runCatching {
                http.getText("https://api.ani.zip/mappings?anilist_id=$anilistId", timeoutMs = 5_500L)
            }.getOrNull() ?: return@cached null
            val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@cached null
            val titles = obj["titles"] as? JsonObject ?: return@cached null
            val titlePtBr = titles["pt-BR"]?.jsonPrimitive?.contentOrNull
                ?: titles["pt"]?.jsonPrimitive?.contentOrNull
                ?: titles["en"]?.jsonPrimitive?.contentOrNull
                ?: titles["x-jat"]?.jsonPrimitive?.contentOrNull
            val epsObj = obj["episodes"] as? JsonObject
            val epsMap = HashMap<String, AniZipEpisodeMeta>()
            epsObj?.forEach { (k, v) ->
                val ep = v as? JsonObject ?: return@forEach
                val epTitle = ep["title"] as? JsonObject
                val ptTitle = epTitle?.get("pt-BR")?.jsonPrimitive?.contentOrNull
                    ?: epTitle?.get("pt")?.jsonPrimitive?.contentOrNull
                    ?: epTitle?.get("en")?.jsonPrimitive?.contentOrNull
                    ?: epTitle?.get("x-jat")?.jsonPrimitive?.contentOrNull
                epsMap[k] = AniZipEpisodeMeta(
                    episodeNumber = ep["episodeNumber"]?.jsonPrimitive?.intOrNull,
                    absoluteEpisodeNumber = ep["absoluteEpisodeNumber"]?.jsonPrimitive?.intOrNull,
                    titlePtBr = ptTitle,
                    image = ep["image"]?.jsonPrimitive?.contentOrNull,
                    lengthMinutes = ep["length"]?.jsonPrimitive?.intOrNull,
                )
            }
            AniZipMapping(titlePtBr = titlePtBr, episodes = epsMap)
        }
    }
}

class AniSkipClient(private val http: KairoHttpClient) {
    suspend fun fetchSkipTimes(malId: Int, episode: Int, episodeLengthSec: Int = 1420): SkipTimes? {
        if (malId <= 0 || episode <= 0) return null
        val len = if (episodeLengthSec > 0) episodeLengthSec else 1420
        return http.cached("aniskip:$malId:$episode", 7 * 24 * 3600_000L) {
            val url = "https://api.aniskip.com/v2/skip-times/$malId/$episode?types=op&types=ed&episodeLength=$len"
            val raw = runCatching { http.getText(url, timeoutMs = 5_000L) }.getOrNull() ?: return@cached null
            val obj = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@cached null
            val found = (obj["found"] as? JsonPrimitive)?.contentOrNull == "true"
            if (!found) return@cached null
            val results = obj["results"] as? JsonArray ?: return@cached null
            var op: SkipInterval? = null
            var ed: SkipInterval? = null
            for (el in results) {
                val r = el as? JsonObject ?: continue
                val type = r["skipType"]?.jsonPrimitive?.contentOrNull ?: continue
                val interval = r["interval"] as? JsonObject ?: continue
                val start = interval["startTime"]?.jsonPrimitive?.doubleOrNull ?: continue
                val end = interval["endTime"]?.jsonPrimitive?.doubleOrNull ?: continue
                if (type == "op") op = SkipInterval(start, end)
                if (type == "ed") ed = SkipInterval(start, end)
            }
            if (op == null && ed == null) null else SkipTimes(op = op, ed = ed)
        }
    }
}

class KitsuClient(private val http: KairoHttpClient) {
    suspend fun fetchMangaCover(search: String): String? {
        val q = search.trim()
        if (q.isEmpty()) return null
        return http.cached("kitsu:mcover:${q.lowercase()}", 24 * 3600_000L) {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val raw = runCatching {
                http.getText(
                    "https://kitsu.io/api/edge/manga?filter[text]=$encoded&page[limit]=1",
                    headers = mapOf("Accept" to "application/vnd.api+json"),
                    timeoutMs = 5_000L,
                )
            }.getOrNull() ?: return@cached null
            val root = runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@cached null
            val attrs = (root["data"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("attributes") as? JsonObject }
                ?: return@cached null
            val canonical = attrs["canonicalTitle"]?.jsonPrimitive?.contentOrNull
            val titlesMap = (attrs["titles"] as? JsonObject)?.values?.mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull
            } ?: emptyList()
            val ok = (listOfNotNull(canonical) + titlesMap).any {
                TitleMatcher.similarity(q, it) >= 0.45
            }
            if (!ok) return@cached null
            val poster = attrs["posterImage"] as? JsonObject ?: return@cached null
            poster["medium"]?.jsonPrimitive?.contentOrNull
                ?: poster["small"]?.jsonPrimitive?.contentOrNull
                ?: poster["original"]?.jsonPrimitive?.contentOrNull
        }
    }
}
