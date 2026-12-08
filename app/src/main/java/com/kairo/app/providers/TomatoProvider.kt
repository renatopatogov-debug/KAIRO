package com.kairo.app.providers

import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoJson
import com.kairo.app.core.TomatoAuthHelper
import com.kairo.app.core.TomatoAuthManager
import com.kairo.app.core.TomatoBannedException
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeEpisode
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.MangaChapter
import com.kairo.app.model.MangaItem
import com.kairo.app.model.VideoStreamCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Pure-Kotlin Tomato API JSON parser & ID codec (JVM-tested).
 */
object TomatoParser {
    const val ANIME_PREFIX = "tom_"
    const val SEASON_PREFIX = "tom_s_"
    const val EPISODE_PREFIX = "tom_ep_"
    const val MANGA_PREFIX = "tom_mg_"
    const val CHAPTER_PREFIX = "tom_ch_"

    fun isTomatoAnimeId(id: String): Boolean = id.startsWith(ANIME_PREFIX) && !id.startsWith(MANGA_PREFIX)
    fun isTomatoEpisodeId(id: String): Boolean = id.startsWith(EPISODE_PREFIX)
    fun isTomatoMangaId(id: String): Boolean = id.startsWith(MANGA_PREFIX)
    fun isTomatoChapterId(id: String): Boolean = id.startsWith(CHAPTER_PREFIX)

    fun extractRawAnimeId(id: String): Int? = id.removePrefix(ANIME_PREFIX).toIntOrNull()
    fun extractRawEpisodeId(id: String): Int? = id.removePrefix(EPISODE_PREFIX).toIntOrNull()
    fun extractRawMangaId(id: String): String = id.removePrefix(MANGA_PREFIX)
    fun extractRawChapterId(id: String): String = id.removePrefix(CHAPTER_PREFIX)

    fun invalidateCaches(http: KairoHttpClient) {
        http.cache.clear()
    }

    fun parseCategories(rawJson: String): List<AnimeCategory> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["categories"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val c = el as? JsonObject ?: return@mapNotNull null
            val name = c["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            AnimeCategory(id = "tomcat:$name", name = name, slug = name, count = 0)
        }
    }

    fun parseSearchAnimes(rawJson: String): List<AnimeItem> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["result"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val type = o["type"]?.jsonPrimitive?.contentOrNull?.lowercase()
            if (type != null && type != "anime") return@mapNotNull null
            val numId = o["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val tagsRaw = o["tags"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val genres = tagsRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val hasDub = genres.any { it.contains("dublado", ignoreCase = true) }
            val year = o["date"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
                ?: o["date"]?.jsonPrimitive?.intOrNull
            AnimeItem(
                id = "$ANIME_PREFIX$numId",
                source = "tomato",
                upstreamCid = numId,
                title = name,
                year = year,
                posterUrl = o["image"]?.jsonPrimitive?.contentOrNull,
                audioMix = if (hasDub) "DUB" else "LEG",
                genres = genres.filterNot { it.equals("dublado", ignoreCase = true) }.take(6),
            )
        }
    }

    fun parseAnimeDetail(
        rawJson: String,
        fallback: AnimeItem,
    ): Pair<AnimeItem, List<AnimeSeason>> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return fallback to emptyList()
        val d = obj["anime_details"] as? JsonObject
        val seasonsArr = obj["anime_seasons"] as? JsonArray ?: JsonArray(emptyList())

        val seasons = seasonsArr.mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val sid = s["season_id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val num = s["season_number"]?.jsonPrimitive?.intOrNull ?: 1
            val rawName = s["season_name"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() } ?: "Temporada $num"
            val dubbed = s["season_dubbed"]?.jsonPrimitive?.intOrNull == 1
            val audio = if (dubbed) "DUB" else "LEG"
            val label = if (rawName.contains("Dub", true) || rawName.contains("Leg", true)) {
                rawName
            } else {
                "$rawName · $audio"
            }
            AnimeSeason(
                id = "$SEASON_PREFIX$sid",
                upstreamTid = sid,
                name = label,
                audioType = audio,
            )
        }.sortedWith(compareBy<AnimeSeason> { it.audioType != "LEG" }.thenBy { it.upstreamTid })

        val animeId = d?.get("anime_id")?.jsonPrimitive?.intOrNull ?: fallback.upstreamCid
        val hasDub = seasons.any { it.audioType == "DUB" }
        val hasLeg = seasons.any { it.audioType == "LEG" }
        val mix = when {
            hasDub && hasLeg -> "LEG/DUB"
            hasDub -> "DUB"
            else -> fallback.audioMix ?: "LEG"
        }
        val updated = fallback.copy(
            id = if (animeId > 0) "$ANIME_PREFIX$animeId" else fallback.id,
            source = "tomato",
            upstreamCid = animeId,
            title = d?.get("anime_name")?.jsonPrimitive?.contentOrNull ?: fallback.title,
            synopsis = TitleMatcher.cleanDescription(d?.get("anime_synopsis")?.jsonPrimitive?.contentOrNull) ?: fallback.synopsis,
            posterUrl = d?.get("anime_cover")?.jsonPrimitive?.contentOrNull ?: fallback.posterUrl,
            year = d?.get("anime_year")?.jsonPrimitive?.intOrNull ?: fallback.year,
            audioMix = mix,
        )
        return updated to seasons
    }

    fun parseSeasonEpisodes(rawJson: String, audioType: String?): Pair<Int, List<AnimeEpisode>> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return 0 to emptyList()
        val total = obj["episodes"]?.jsonPrimitive?.intOrNull ?: 0
        val data = obj["data"] as? JsonArray ?: return total to emptyList()
        val eps = data.mapNotNull { el ->
            val e = el as? JsonObject ?: return@mapNotNull null
            val epId = e["ep_id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val epNum = e["ep_number"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            AnimeEpisode(
                id = "$EPISODE_PREFIX$epId",
                number = epNum,
                title = e["ep_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                thumbnailUrl = e["ep_thumbnail"]?.jsonPrimitive?.contentOrNull,
                audioType = audioType,
            )
        }
        return total to eps
    }

    fun parseEpisodeStreams(rawJson: String, audioType: String? = null): List<VideoStreamCandidate> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val streamsObj = obj["streams"] as? JsonObject ?: obj
        val order = listOf(
            "fhd" to "Tomato FHD · 1080p",
            "hd" to "Tomato HD · 1080p",
            "mhd" to "Tomato 720p",
            "shd" to "Tomato 480p",
            "sd" to "Tomato SD",
        )
        val prefix = audioType?.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
        val seen = HashSet<String>()
        val out = ArrayList<VideoStreamCandidate>()
        for ((key, label) in order) {
            val url = streamsObj[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (url.startsWith("http") && seen.add(url)) {
                out.add(
                    VideoStreamCandidate(
                        label = "$prefix$label",
                        provider = "tomato",
                        url = url,
                        isHls = url.contains(".m3u8", ignoreCase = true),
                    ),
                )
            }
        }
        return out
    }

    fun parseMangaFeed(rawJson: String): List<MangaItem> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val groups = obj["data"] as? JsonArray ?: return emptyList()
        val out = LinkedHashMap<String, MangaItem>()
        for (gEl in groups) {
            val g = gEl as? JsonObject ?: continue
            val items = g["data"] as? JsonArray ?: continue
            for (itemEl in items) {
                val m = itemEl as? JsonObject ?: continue
                val id = m["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val name = m["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val fullId = "$MANGA_PREFIX$id"
                if (!out.containsKey(fullId)) {
                    out[fullId] = MangaItem(
                        id = fullId,
                        title = name,
                        altTitlePtBr = name,
                        coverUrl = m["thumbnail"]?.jsonPrimitive?.contentOrNull,
                        originalLanguage = "pt-br",
                    )
                }
            }
        }
        return out.values.toList()
    }

    fun parseSearchMangas(rawJson: String): List<MangaItem> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["result"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val type = o["type"]?.jsonPrimitive?.contentOrNull?.lowercase()
            if (type != null && type != "manga") return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            MangaItem(
                id = "$MANGA_PREFIX$id",
                title = name,
                altTitlePtBr = name,
                coverUrl = o["image"]?.jsonPrimitive?.contentOrNull,
                originalLanguage = "pt-br",
            )
        }
    }

    fun parseMangaDetail(rawJson: String, fallback: MangaItem): Pair<MangaItem, String?> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return fallback to null
        val d = obj["details"] as? JsonObject ?: return fallback to null
        val id = d["id"]?.jsonPrimitive?.contentOrNull ?: extractRawMangaId(fallback.id)
        val rawGenre = d["genre"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val tags = rawGenre.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(8)
        val statusRaw = d["status"]?.jsonPrimitive?.contentOrNull?.lowercase()
        val author = d["author"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val updated = fallback.copy(
            id = if (id.startsWith(MANGA_PREFIX)) id else "$MANGA_PREFIX$id",
            title = d["name"]?.jsonPrimitive?.contentOrNull ?: fallback.title,
            altTitlePtBr = d["name"]?.jsonPrimitive?.contentOrNull ?: fallback.altTitlePtBr,
            description = TitleMatcher.cleanDescription(d["description"]?.jsonPrimitive?.contentOrNull) ?: fallback.description,
            coverUrl = d["cover"]?.jsonPrimitive?.contentOrNull ?: fallback.coverUrl,
            status = statusRaw ?: fallback.status,
            tags = tags.ifEmpty { fallback.tags },
            originalLanguage = "pt-br",
        )
        return updated to author
    }

    fun parseMangaChapters(rawJson: String): List<MangaChapter> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["data"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val c = el as? JsonObject ?: return@mapNotNull null
            val sourceUrl = c["source_url"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val rawId = sourceUrl ?: c["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val num = c["number"]?.jsonPrimitive?.contentOrNull?.trim()
            val name = c["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            MangaChapter(
                id = "$CHAPTER_PREFIX$rawId",
                number = num,
                title = name,
                lang = "pt-br",
                pagesCount = 0,
                group = c["scanlator"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Tomato",
                publishAt = c["date_upload"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                source = "tomato",
            )
        }.sortedByDescending { it.number?.toDoubleOrNull() ?: 0.0 }
    }

    fun parseMangaPages(rawJson: String): List<String> {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val arr = obj["data"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            p["page_url"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
        }
    }
}

class TomatoProvider(
    private val http: KairoHttpClient,
    private val auth: TomatoAuthManager,
) {
    private val rateMutex = Mutex()
    private var lastCallMs = 0L
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = http.directOkHttp.newBuilder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .build()

    fun isReady(): Boolean = auth.isUsable()

    private suspend fun paceRateLimit() = rateMutex.withLock {
        val now = System.currentTimeMillis()
        val waitMs = 340L - (now - lastCallMs)
        if (waitMs > 0L) delay(waitMs)
        lastCallMs = System.currentTimeMillis()
    }

    private suspend fun authedRequest(
        path: String,
        postBodyBuilder: ((token: String) -> String)? = null,
        preferEdgeFirst: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        var token = auth.getValidAccessToken(forceRefresh = false)
            ?: throw IllegalStateException("Conta Tomato não conectada ou suspensa.")

        val bases = if (preferEdgeFirst) {
            listOf(TomatoAuthHelper.BASES[1], TomatoAuthHelper.BASES[0], TomatoAuthHelper.BASES[2])
        } else {
            TomatoAuthHelper.BASES
        }

        var finalErr: Throwable? = null
        for (attempt in 0..1) {
            var lastErr: Throwable? = null
            var authRejected = false

            for (base in bases) {
                paceRateLimit()
                val reqBuilder = Request.Builder()
                    .url("$base$path")
                    .header("Authorization", "Bearer $token")
                    .header("User-Agent", TomatoAuthHelper.TOMATO_UA)
                    .header("request-time", System.currentTimeMillis().toString())
                    .header("Accept", "application/json")

                if (postBodyBuilder != null) {
                    reqBuilder.post(postBodyBuilder(token).toRequestBody(jsonMedia))
                } else {
                    reqBuilder.get()
                }

                try {
                    client.newCall(reqBuilder.build()).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (TomatoAuthHelper.isBannedResponse(body)) {
                            auth.markBanned()
                            throw TomatoBannedException()
                        }
                        if (res.code == 401 || res.code == 403) {
                            authRejected = true
                            lastErr = HttpException(res.code, "HTTP ${res.code} em $base$path", body)
                            return@use
                        }
                        if (res.code >= 500) {
                            lastErr = HttpException(res.code, "HTTP ${res.code} em $base$path", body)
                            return@use
                        }
                        if (!res.isSuccessful) {
                            throw HttpException(res.code, "HTTP ${res.code} em $base$path", body)
                        }
                        return@withContext body
                    }
                } catch (b: TomatoBannedException) {
                    throw b
                } catch (t: Throwable) {
                    lastErr = t
                    KairoDiagnosticLog.record("TOMATO", "Falha $base$path", t)
                }
                if (authRejected) break
            }

            finalErr = lastErr
            if (authRejected && attempt == 0) {
                val refreshed = auth.getValidAccessToken(forceRefresh = true)
                if (!refreshed.isNullOrBlank() && refreshed != token) {
                    token = refreshed
                    continue
                }
            }
            break
        }
        throw (finalErr ?: IllegalStateException("Falha ao consultar API Tomato."))
    }

    /* ==================== Animes ==================== */

    suspend fun fetchPublicCategories(): List<AnimeCategory> {
        return http.cached("tom:cats", 60 * 60_000L) {
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url("${TomatoAuthHelper.BASES[0]}/v2/content/categories")
                        .get()
                        .header("User-Agent", TomatoAuthHelper.TOMATO_UA)
                        .header("Accept", "application/json")
                        .build()
                    client.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) throw HttpException(res.code, "HTTP ${res.code}")
                        res.body?.string().orEmpty()
                    }
                }
                TomatoParser.parseCategories(raw)
            }.getOrDefault(emptyList())
        }.orEmpty()
    }

    suspend fun searchAnimes(query: String, categoryTag: String? = null, limit: Int = 24): List<AnimeItem> {
        if (!isReady()) return emptyList()
        val q = query.trim()
        if (q.isBlank() && categoryTag.isNullOrBlank()) return emptyList()
        val key = "tom:an:search:${q.lowercase()}:${categoryTag.orEmpty().lowercase()}"
        return http.cached(key, 30 * 60_000L) {
            val body = authedRequest(
                path = "/v2/content/search",
                postBodyBuilder = { tok ->
                    buildJsonObject {
                        put("token", tok)
                        put("search", q)
                        put("content_type", "anime")
                        put("page", 0)
                        if (!categoryTag.isNullOrBlank()) {
                            put("tags", buildJsonArray { add(JsonPrimitive(categoryTag)) })
                        }
                    }.toString()
                },
            )
            TomatoParser.parseSearchAnimes(body).take(limit)
        }.orEmpty()
    }

    suspend fun fetchAnimeDetail(item: AnimeItem, requestedSeasonId: Int? = null): AnimeDetailData {
        val rawId = TomatoParser.extractRawAnimeId(item.id) ?: item.upstreamCid
        require(rawId > 0) { "ID Tomato inválido para ${item.id}" }

        val detailKey = "tom:an:detail:$rawId"
        val (updatedAnime, seasons) = http.cached(detailKey, 60 * 60_000L) {
            val raw = authedRequest("/v2/anime/$rawId")
            TomatoParser.parseAnimeDetail(raw, item)
        } ?: (item to emptyList())

        val selectedSeason = requestedSeasonId?.let { tid -> seasons.firstOrNull { it.upstreamTid == tid } }
            ?: seasons.firstOrNull { it.audioType == "LEG" }
            ?: seasons.firstOrNull()

        val episodes = if (selectedSeason != null) {
            fetchSeasonEpisodes(selectedSeason.upstreamTid, selectedSeason.audioType)
        } else {
            emptyList()
        }

        return AnimeDetailData(
            anime = updatedAnime,
            seasons = seasons,
            episodes = episodes,
            selectedSeasonTid = selectedSeason?.upstreamTid,
        )
    }

    private suspend fun fetchSeasonEpisodes(seasonId: Int, audioType: String?): List<AnimeEpisode> {
        val key = "tom:an:eps:$seasonId"
        return http.cached(key, 60 * 60_000L) {
            val all = ArrayList<AnimeEpisode>()
            var page = 0
            while (page < 5) {
                val raw = authedRequest(
                    path = "/season/$seasonId/episodes",
                    postBodyBuilder = { tok ->
                        buildJsonObject {
                            put("token", tok)
                            put("page", page)
                            put("order", "ASC")
                        }.toString()
                    },
                )
                val (total, chunk) = TomatoParser.parseSeasonEpisodes(raw, audioType)
                if (chunk.isEmpty()) break
                all.addAll(chunk)
                if (all.size >= total || chunk.size < 25) break
                page++
            }
            all.distinctBy { it.id }
        }.orEmpty()
    }

    suspend fun resolveEpisodeStreams(episodeId: String, audioType: String? = null): List<VideoStreamCandidate> {
        if (!isReady()) return emptyList()
        val rawEpId = TomatoParser.extractRawEpisodeId(episodeId) ?: episodeId.toIntOrNull() ?: return emptyList()
        val key = "tom:an:stream:$rawEpId"
        return http.cached(key, 12 * 60_000L) {
            val raw = authedRequest("/v2/anime/episode/$rawEpId")
            TomatoParser.parseEpisodeStreams(raw, audioType)
        }.orEmpty()
    }

    /* ==================== Mangás ==================== */

    suspend fun fetchMangaFeed(): List<MangaItem> {
        if (!isReady()) return emptyList()
        return http.cached("tom:mg:feed", 20 * 60_000L) {
            val raw = authedRequest("/v2/manga/feed", preferEdgeFirst = true)
            TomatoParser.parseMangaFeed(raw)
        }.orEmpty()
    }

    suspend fun searchMangas(query: String, limit: Int = 20): List<MangaItem> {
        if (!isReady()) return emptyList()
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val key = "tom:mg:search:${q.lowercase()}"
        return http.cached(key, 30 * 60_000L) {
            val raw = authedRequest(
                path = "/v2/content/search",
                postBodyBuilder = { tok ->
                    buildJsonObject {
                        put("token", tok)
                        put("search", q)
                        put("content_type", "manga")
                        put("page", 0)
                    }.toString()
                },
                preferEdgeFirst = true,
            )
            TomatoParser.parseSearchMangas(raw).take(limit)
        }.orEmpty()
    }

    suspend fun fetchMangaDetail(manga: MangaItem): MangaDetailData = coroutineScope {
        val rawId = TomatoParser.extractRawMangaId(manga.id)
        val detailKey = "tom:mg:detail:$rawId"
        val (item, author) = http.cached(detailKey, 60 * 60_000L) {
            val metaTask = async {
                authedRequest(
                    path = "/manga/query/",
                    postBodyBuilder = { tok ->
                        buildJsonObject {
                            rawId.toIntOrNull()?.let { put("id", it) } ?: put("id", rawId)
                            put("token", tok)
                        }.toString()
                    },
                    preferEdgeFirst = true,
                )
            }
            TomatoParser.parseMangaDetail(metaTask.await(), manga)
        } ?: (manga to null)

        val chapters = http.cached("tom:mg:ch:$rawId", 30 * 60_000L) {
            val rawCh = authedRequest("/manga/chapters/query/$rawId", preferEdgeFirst = true)
            TomatoParser.parseMangaChapters(rawCh)
        }.orEmpty()

        MangaDetailData(
            manga = item,
            author = author,
            chapters = chapters,
            source = "tomato",
            loadedLang = "pt-br",
            langTotals = emptyMap(),
            recommendations = emptyList(),
        )
    }

    suspend fun fetchMangaChaptersByTitle(manga: MangaItem): List<MangaChapter> {
        if (!isReady()) return emptyList()
        val candidates = listOfNotNull(manga.altTitlePtBr, manga.title, manga.altTitleEn).distinct()
        for (title in candidates.take(2)) {
            val hits = runCatching { searchMangas(title, 5) }.getOrDefault(emptyList())
            val best = hits.firstOrNull { WpMangaHelper.titlesMatch(it.title, title) } ?: continue
            val detail = runCatching { fetchMangaDetail(best) }.getOrNull()
            if (detail != null && detail.chapters.isNotEmpty()) {
                return detail.chapters
            }
        }
        return emptyList()
    }

    suspend fun fetchChapterPages(chapterId: String): List<String> {
        val rawId = TomatoParser.extractRawChapterId(chapterId)
        val key = "tom:mg:pages:$rawId"
        return http.cached(key, 30 * 60_000L) {
            val raw = authedRequest("/manga/pages/query/$rawId", preferEdgeFirst = true)
            TomatoParser.parseMangaPages(raw)
        }.orEmpty()
    }
}
