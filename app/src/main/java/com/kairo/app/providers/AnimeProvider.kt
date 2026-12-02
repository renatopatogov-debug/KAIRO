package com.kairo.app.providers

import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.VideoStreamCandidate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import java.net.URLEncoder
import kotlin.math.floor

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
)

object SfhdParser {
    private val LARGE_INT_REGEX = Regex("\"([A-Za-z_]\\w*)\":\\s*(\\d{15,})\\b")
    private val ASS_TIME_REGEX = Regex("^(\\d+):(\\d{1,2}):(\\d{1,2})[.,](\\d{1,3})$")
    private val ASS_OVERRIDE_REGEX = Regex("\\{[^}]*\\}")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")

    /**
     * Preserva IDs de 15+ dígitos como Strings antes do JSON.parse
     * (mesma regra de src/lib/animesfhd.ts).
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

class AnimeProvider(
    private val http: KairoHttpClient,
    val anilist: AniListClient = AniListClient(http),
    private val aniZip: AniZipClient = AniZipClient(http),
    val aniSkip: AniSkipClient = AniSkipClient(http),
) {
    companion object {
        private const val OTAKULOGIA_API = "https://api.otakulogia.com/graphql"
        private const val SFHD_BASE = "https://animesfhd.net"
        private val TOMATO_BASES = listOf(
            "https://prod-api.tomatoanimes.com",
            "https://edge.betomato.com",
        )
        private const val TOMATO_TOKEN =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpZCI6MTYwNjA4NjUsInV1aWQiOiJkYTljZTViZi1jODU1LTQ2NTAtYTc0MC05NGNiZTAwM2YzZTEiLCJpYXQiOjE3ODgzMDI3NzJ9.MmkgEfO3S3HNvmYfHIS1PsTqb5uJmpBAPfTuyesLYO0"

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
    }

    /* ==================== Otakulogia ==================== */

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
            posterUrl = obj["posterUrl"]?.jsonPrimitive?.contentOrNull,
            audioMix = obj["audioMix"]?.jsonPrimitive?.contentOrNull,
            hasNewEpisode = obj["hasNewEpisode"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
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
                arr.mapNotNull { (it as? JsonObject)?.let(::parseOtakulogiaItem) }
            }.getOrElse {
                // Fallback to AniList Trending if Otakulogia is momentarily down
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
                arr.mapNotNull { (it as? JsonObject)?.let(::parseOtakulogiaItem) }
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    suspend fun searchAnimes(query: String, limit: Int = 24): List<AnimeItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return http.cached("anime:search:${q.lowercase()}", 15 * 60_000L) {
            coroutineScope {
                val otkTask = async {
                    runCatching {
                        val data = otakuGql(
                            "query Search(\$query: String, \$offset: Int, \$limit: Int) { searchAnimes(input: { query: \$query, offset: \$offset, limit: \$limit }) { items { $ANIME_FIELDS } } }",
                            buildJsonObject { put("query", q); put("offset", 0); put("limit", limit) },
                        ) ?: return@runCatching emptyList()
                        val arr = (data["searchAnimes"] as? JsonObject)?.get("items") as? JsonArray ?: return@runCatching emptyList()
                        arr.mapNotNull { (it as? JsonObject)?.let(::parseOtakulogiaItem) }
                    }.getOrDefault(emptyList())
                }
                val sfhdTask = async { sfhdSearch(q).take(8) }
                val otk = otkTask.await()
                val sfhd = sfhdTask.await()
                if (otk.isNotEmpty()) {
                    // Add SFHD items whose titles aren't already in Otakulogia
                    val seenTitles = otk.map { TitleMatcher.normalize(it.title) }.toSet()
                    otk + sfhd.filterNot { seenTitles.contains(TitleMatcher.normalize(it.title)) }
                } else {
                    sfhd
                }
            }
        } ?: emptyList()
    }

    suspend fun fetchAnimeDetail(
        item: AnimeItem,
        upstreamTid: Int? = null,
    ): AnimeDetailData = coroutineScope {
        if (item.source == "sfhd" && !item.sfhdSeriesId.isNullOrBlank()) {
            return@coroutineScope fetchSfhdDetailFull(item.sfhdSeriesId, item)
        }
        val cid = item.upstreamCid
        if (cid > 0) {
            val detailTask = async {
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
                            if (upstreamTid != null) put("upstreamTid", upstreamTid) else put("upstreamTid", JsonNull)
                        },
                    )
                    data?.get("animeCatalogDetail") as? JsonObject
                }.getOrNull()
            }
            val enrichTask = async { anilist.enrichAnime(item.title, item.titleEn) }

            val detailObj = detailTask.await()
            val alMedia = enrichTask.await()
            val aniZipMap = alMedia?.id?.let { aniZip.fetchMapping(it) }

            val baseAnime = (detailObj?.get("anime") as? JsonObject)?.let(::parseOtakulogiaItem) ?: item
            val enrichedAnime = baseAnime.copy(
                title = aniZipMap?.titlePtBr ?: baseAnime.title,
                synopsis = baseAnime.synopsis ?: alMedia?.description,
                posterUrl = baseAnime.posterUrl ?: alMedia?.coverUrl,
                bannerUrl = alMedia?.bannerImage ?: baseAnime.bannerUrl,
                score = alMedia?.averageScore ?: baseAnime.score,
                genres = alMedia?.genres ?: baseAnime.genres,
                malId = alMedia?.idMal ?: baseAnime.malId,
                anilistId = alMedia?.id ?: baseAnime.anilistId,
            )

            val seasons = (detailObj?.get("seasons") as? JsonArray)?.mapNotNull { el ->
                val s = el as? JsonObject ?: return@mapNotNull null
                AnimeSeason(
                    id = s["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    upstreamTid = s["upstreamTid"]?.jsonPrimitive?.intOrNull ?: 0,
                    name = s["name"]?.jsonPrimitive?.contentOrNull ?: "Temporada",
                    audioType = s["audioType"]?.jsonPrimitive?.contentOrNull,
                    year = s["year"]?.jsonPrimitive?.intOrNull,
                )
            } ?: emptyList()

            val episodes = (detailObj?.get("episodes") as? JsonArray)?.mapNotNull { el ->
                val e = el as? JsonObject ?: return@mapNotNull null
                val epNum = e["episodeNumber"]?.jsonPrimitive?.intOrNull ?: 0
                val zipEp = aniZipMap?.episodes?.get(epNum.toString())
                    ?: aniZipMap?.episodes?.values?.firstOrNull { it.absoluteEpisodeNumber == epNum }
                AnimeEpisode(
                    id = e["id"]?.jsonPrimitive?.contentOrNull ?: "ep_$epNum",
                    number = epNum,
                    title = zipEp?.titlePtBr ?: e["title"]?.jsonPrimitive?.contentOrNull,
                    description = e["description"]?.jsonPrimitive?.contentOrNull,
                    thumbnailUrl = e["thumbnailLarge"]?.jsonPrimitive?.contentOrNull
                        ?: e["thumbnailSmall"]?.jsonPrimitive?.contentOrNull
                        ?: zipEp?.image,
                    audioType = e["audioType"]?.jsonPrimitive?.contentOrNull,
                    videoUrlFhd = e["videoUrlFhd"]?.jsonPrimitive?.contentOrNull,
                    videoUrl = e["videoUrl"]?.jsonPrimitive?.contentOrNull,
                    videoUrlSd = e["videoUrlSd"]?.jsonPrimitive?.contentOrNull,
                    isNew = e["isNew"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            }?.sortedBy { it.number } ?: emptyList()

            val recs = anilist.fetchAnimeRecs(enrichedAnime.title, enrichedAnime.titleEn).map { m ->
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
            return@coroutineScope AnimeDetailData(enrichedAnime, seasons, episodes, recs)
        }

        // AniList-only item -> bridge via Otakulogia search or SFHD search
        val matched = searchAnimes(item.titleEn ?: item.title, limit = 5).firstOrNull { it.source != "anilist" }
        if (matched != null) {
            return@coroutineScope fetchAnimeDetail(matched, upstreamTid)
        }
        AnimeDetailData(item, emptyList(), emptyList())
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

        val anime = fallbackItem.copy(
            title = s?.get("title")?.jsonPrimitive?.contentOrNull ?: fallbackItem.title,
            synopsis = s?.get("description")?.jsonPrimitive?.contentOrNull ?: fallbackItem.synopsis,
            posterUrl = s?.get("cover_image")?.jsonPrimitive?.contentOrNull ?: fallbackItem.posterUrl,
            bannerUrl = s?.get("backdrop_image")?.jsonPrimitive?.contentOrNull ?: fallbackItem.bannerUrl,
            malId = malId ?: fallbackItem.malId,
        )
        return AnimeDetailData(anime, emptyList(), epMap.values.sortedBy { it.number })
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

        // Convert ASS subtitle to WebVTT once if present
        val firstSubUrl = parsed.firstNotNullOfOrNull { it.second }
        val vttText = firstSubUrl?.let { subUrl ->
            runCatching {
                val txt = http.getText(subUrl, headers = mapOf("Referer" to "$SFHD_BASE/"), timeoutMs = 6_000L)
                if (txt.startsWith("WEBVTT")) txt else if (txt.contains("[Script Info]")) SfhdParser.assToVtt(txt) else null
            }.getOrNull()
        }

        return parsed.map { (_, _, cand) -> cand.copy(subtitleVttText = vttText) }
    }

    /* ==================== Tomato 1080p Failover ==================== */

    private suspend fun tomatoRequest(endpoint: String, bodyJson: String? = null): JsonObject? {
        for (base in TOMATO_BASES) {
            val url = "$base/${endpoint.trimStart('/')}"
            val headers = mapOf(
                "Authorization" to "Bearer $TOMATO_TOKEN",
                "Accept" to "application/json, text/plain, */*",
                "User-Agent" to "okhttp/4.11.0",
                "request-time" to System.currentTimeMillis().toString(),
            )
            val raw = runCatching {
                if (bodyJson != null) http.postJson(url, bodyJson, headers, 4_500L)
                else http.getText(url, headers, 4_500L)
            }.getOrNull()
            if (!raw.isNullOrBlank()) {
                return runCatching { KairoJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            }
        }
        return null
    }

    private suspend fun resolveTomatoStreams(
        title: String,
        epNumber: Int,
        wantDub: Boolean,
    ): List<VideoStreamCandidate> {
        if (title.isBlank() || epNumber <= 0) return emptyList()
        return http.cached("tomato:ep:${TitleMatcher.cleanTitleForMatch(title)}:$epNumber:$wantDub", 12 * 60_000L) {
            val searchBody = buildJsonObject {
                put("token", TOMATO_TOKEN)
                put("search", title.trim())
                put("content_type", "anime")
                put("page", 0)
            }.toString()
            val searchRes = tomatoRequest("/v2/content/search", searchBody) ?: return@cached emptyList()
            val list = (searchRes["result"] as? JsonArray) ?: (searchRes["data"] as? JsonArray) ?: return@cached emptyList()
            val bestId = list.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val id = o["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                id to TitleMatcher.tomatoScore(title, name)
            }.filter { it.second >= 55 }.maxByOrNull { it.second }?.first ?: return@cached emptyList()

            val animeRes = tomatoRequest("/v2/anime/$bestId") ?: return@cached emptyList()
            val seasons = (animeRes["anime_seasons"] as? JsonArray)
                ?: ((animeRes["data"] as? JsonObject)?.get("anime_seasons") as? JsonArray)
                ?: return@cached emptyList()

            val parsedSeasons = seasons.mapNotNull { el ->
                val s = el as? JsonObject ?: return@mapNotNull null
                Triple(
                    s["season_id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null,
                    s["season_number"]?.jsonPrimitive?.intOrNull ?: 1,
                    s["season_dubbed"]?.jsonPrimitive?.intOrNull == 1,
                )
            }
            val chosenSeasonId = parsedSeasons.firstOrNull { it.second == 1 && it.third == wantDub }?.first
                ?: parsedSeasons.firstOrNull { it.second == 1 }?.first
                ?: parsedSeasons.firstOrNull()?.first
                ?: return@cached emptyList()

            val targetPage = floor((epNumber - 1) / 25.0).toInt().coerceAtLeast(0)
            val epsBody = buildJsonObject {
                put("token", TOMATO_TOKEN)
                put("page", targetPage)
                put("order", "ASC")
            }.toString()
            val epsRes = tomatoRequest("/season/$chosenSeasonId/episodes", epsBody) ?: return@cached emptyList()
            val epsArr = epsRes["data"] as? JsonArray ?: return@cached emptyList()
            val epId = epsArr.mapNotNull { it as? JsonObject }
                .firstOrNull { it["ep_number"]?.jsonPrimitive?.intOrNull == epNumber }
                ?.get("ep_id")?.jsonPrimitive?.intOrNull ?: return@cached emptyList()

            val streamRes = tomatoRequest("/v2/anime/episode/$epId/stream") ?: return@cached emptyList()
            val streamsObj = streamRes["streams"] as? JsonObject ?: return@cached emptyList()

            listOf(
                "fhd" to "Tomato FHD 1080p",
                "hd" to "Tomato HD 1080p",
                "mhd" to "Tomato HD 720p",
                "shd" to "Tomato SD 480p",
                "sd" to "Tomato SD 480p",
            ).mapNotNull { (key, label) ->
                val url = streamsObj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                VideoStreamCandidate(
                    label = label,
                    provider = "Tomato",
                    url = url,
                    isHls = url.contains(".m3u8", ignoreCase = true),
                )
            }.distinctBy { it.url }
        } ?: emptyList()
    }

    /* ==================== Unified Failover Stream Resolver ==================== */

    suspend fun resolveEpisodeStreams(
        anime: AnimeItem,
        episode: AnimeEpisode,
    ): List<VideoStreamCandidate> = coroutineScope {
        val out = ArrayList<VideoStreamCandidate>()

        // 1. Direct Otakulogia streams if present
        episode.videoUrlFhd?.takeIf { it.isNotBlank() }?.let {
            out.add(VideoStreamCandidate("Otakulogia FHD", "Otakulogia", it, isHls = it.contains(".m3u8", true)))
        }
        episode.videoUrl?.takeIf { it.isNotBlank() && it != episode.videoUrlFhd }?.let {
            out.add(VideoStreamCandidate("Otakulogia HD", "Otakulogia", it, isHls = it.contains(".m3u8", true)))
        }
        episode.videoUrlSd?.takeIf { it.isNotBlank() }?.let {
            out.add(VideoStreamCandidate("Otakulogia SD", "Otakulogia", it, isHls = it.contains(".m3u8", true)))
        }

        // 2. If SFHD episode directly
        if (!episode.sfhdEpisodeId.isNullOrBlank()) {
            out.addAll(sfhdEpisodeStreams(episode.sfhdEpisodeId))
        }

        // 3. Parallel failover: Tomato 1080p + animesfhd match by title/MAL
        val wantDub = episode.audioType.equals("DUB", ignoreCase = true) ||
            anime.audioMix.equals("DUB", ignoreCase = true)

        val tomatoTask = async { resolveTomatoStreams(anime.titleEn ?: anime.title, episode.number, wantDub) }
        val sfhdTask = async {
            if (!episode.sfhdEpisodeId.isNullOrBlank()) return@async emptyList()
            val cands = sfhdSearch(anime.titleEn ?: anime.title).take(4)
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

        out.addAll(tomatoTask.await())
        out.addAll(sfhdTask.await())
        out.distinctBy { it.url }
    }
}
