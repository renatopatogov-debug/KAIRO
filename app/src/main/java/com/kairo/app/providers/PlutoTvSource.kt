package com.kairo.app.providers

import com.kairo.app.core.KairoJson
import com.kairo.app.model.CineCategory
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.CineSeason
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URLEncoder

/**
 * Pluto TV Brasil: catálogo gratuito e legal (com anúncios do próprio serviço), quase todo dublado.
 *
 * A sessão vem do `boot.pluto.tv` (sem conta) e o vídeo é o HLS padrão do stitcher deles, o mesmo
 * que o player web toca. Itens têm `id` com prefixo [ID_PREFIX] e `pageUrl` em `pluto.tv/br/on-demand`,
 * para favoritos e "continuar assistindo" reabrirem sem depender de nada salvo além da URL.
 */
object PlutoTvSource {
    const val ID_PREFIX = "pl_"
    const val SOURCE_LABEL = "Pluto TV"
    const val CATEGORY_ID = "pluto"
    val CATEGORY = CineCategory(CATEGORY_ID, "Pluto TV · Grátis", "")

    private const val PAGE_BASE = "https://pluto.tv/br/on-demand"
    private const val VOD_BASE = "https://service-vod.clusters.pluto.tv/v4/vod"
    private const val SEARCH_BASE = "https://service-media-search.clusters.pluto.tv/v1/search"
    private val PAGE_REGEX = Regex("""pluto\.tv/br/on-demand/(movies|series)/([0-9a-f]{24})(?:/episode/([0-9a-f]{24}))?""")
    private val OBJECT_ID_REGEX = Regex("""^[0-9a-f]{24}$""")
    private const val DEFAULT_SESSION_MS = 4 * 60 * 60_000L

    data class Session(
        val token: String,
        val stitcherBase: String,
        val stitcherParams: String,
        val expiresAtMs: Long,
    )

    /** Episódio (ou filme) a tocar, tirado da `pageUrl`. */
    data class PageRef(val isMovie: Boolean, val contentId: String, val episodeId: String?)

    fun isPlutoItem(id: String?): Boolean = id?.startsWith(ID_PREFIX) == true

    fun isPlutoPage(url: String?): Boolean = url != null && PAGE_REGEX.containsMatchIn(url)

    fun pageRef(url: String?): PageRef? {
        val m = url?.let { PAGE_REGEX.find(it) } ?: return null
        return PageRef(
            isMovie = m.groupValues[1] == "movies",
            contentId = m.groupValues[2],
            episodeId = m.groupValues[3].takeIf { it.isNotEmpty() },
        )
    }

    fun moviePage(id: String) = "$PAGE_BASE/movies/$id"
    fun seriesPage(id: String) = "$PAGE_BASE/series/$id"
    fun episodePage(seriesId: String, episodeId: String) = "$PAGE_BASE/series/$seriesId/episode/$episodeId"

    fun bootUrl(clientId: String): String =
        "https://boot.pluto.tv/v4/start?appName=web&appVersion=9.10.0&deviceVersion=133.0.0" +
            "&deviceModel=web&deviceMake=chrome&deviceType=web&clientID=$clientId" +
            "&clientModelNumber=1.0.0&serverSideAds=false&drmCapabilities="

    fun categoriesUrl(): String = "$VOD_BASE/categories?includeItems=true&offset=1000&page=1&sort=number%3Aasc"

    fun searchUrl(query: String): String = "$SEARCH_BASE?q=${URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")}&limit=30"

    fun itemsUrl(ids: List<String>): String = "$VOD_BASE/items?ids=${ids.joinToString(",")}"

    fun seasonsUrl(seriesId: String): String = "$VOD_BASE/series/$seriesId/seasons?offset=1000&page=1"

    fun authHeaders(session: Session): Map<String, String> = mapOf("Authorization" to "Bearer ${session.token}")

    fun streamUrl(session: Session, episodeId: String): String =
        "${session.stitcherBase}/v2/stitch/hls/episode/$episodeId/master.m3u8?${session.stitcherParams}" +
            "&jwt=${session.token}&masterJWTPassthrough=true"

    fun parseBoot(raw: String, nowMs: Long = System.currentTimeMillis()): Session? {
        val root = runCatching { KairoJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val token = root.str("sessionToken") ?: return null
        val stitcher = (root["servers"] as? JsonObject)?.str("stitcher")?.trimEnd('/') ?: return null
        val params = root.str("stitcherParams") ?: return null
        if (!stitcher.startsWith("https://")) return null
        val refreshMs = (root["refreshInSec"]?.jsonPrimitive?.longOrNull?.times(1000))
            ?.coerceIn(10 * 60_000L, 8 * 60 * 60_000L) ?: DEFAULT_SESSION_MS
        // Renova com folga para não entregar um JWT prestes a vencer ao player.
        return Session(token, stitcher, params, nowMs + refreshMs * 3 / 4)
    }

    /** Itens das prateleiras do Pluto, alternando entre elas para a vitrine não ficar só de um gênero. */
    fun parseCategoriesItems(raw: String, limit: Int = 60): List<CineItem> {
        val root = runCatching { KairoJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
        val shelves = (root["categories"] as? JsonArray).orEmpty().mapNotNull { shelf ->
            ((shelf as? JsonObject)?.get("items") as? JsonArray)?.mapNotNull { itemFromJson(it) }
        }
        return CinemetaFallback.interleave(shelves, limit)
    }

    /** Busca → ids de filmes/séries, na ordem de relevância do Pluto. */
    fun parseSearchIds(raw: String): List<String> {
        val root = runCatching { KairoJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
        return (root["data"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val type = o.str("type")
            val id = o.str("id")
            id.takeIf { (type == "movie" || type == "series") && it != null && OBJECT_ID_REGEX.matches(it) }
        }.distinct()
    }

    fun parseItems(raw: String): List<CineItem> {
        val arr = runCatching { KairoJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { itemFromJson(it) }
    }

    fun itemFromJson(el: JsonElement): CineItem? {
        val o = el as? JsonObject ?: return null
        val id = o.str("_id")?.takeIf { OBJECT_ID_REGEX.matches(it) } ?: return null
        val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return null
        val isMovie = when (o.str("type")) {
            "movie" -> true
            "series" -> false
            else -> return null
        }
        val durationMs = o["duration"]?.jsonPrimitive?.longOrNull
        return CineItem(
            id = ID_PREFIX + id,
            title = name,
            pageUrl = if (isMovie) moviePage(id) else seriesPage(id),
            posterUrl = coverUrl(o),
            audioLabel = "Dublado",
            isMovie = isMovie,
            synopsis = o.str("description") ?: o.str("summary"),
            genres = listOfNotNull(o.str("genre")),
            runtimeMinutes = durationMs?.takeIf { isMovie && it > 0 }?.let { (it / 60_000L).toInt() },
            platforms = listOf(SOURCE_LABEL),
        )
    }

    /** Filme: um único "episódio" apontando para o próprio filme. */
    fun movieDetail(item: CineItem): CineDetailData? {
        val ref = pageRef(item.pageUrl)?.takeIf { it.isMovie } ?: return null
        val ep = CineEpisode(
            id = "${item.id}_play",
            seasonNumber = 1,
            number = 1,
            title = "Filme Completo",
            pageUrl = moviePage(ref.contentId),
            audioType = "Dublado",
        )
        return CineDetailData(item = item, episodes = listOf(ep), isMetadataEnriched = true)
    }

    fun parseSeriesDetail(raw: String, fallback: CineItem): CineDetailData? {
        val ref = pageRef(fallback.pageUrl)?.takeIf { !it.isMovie } ?: return null
        val root = runCatching { KairoJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val episodes = (root["seasons"] as? JsonArray).orEmpty().flatMap { s ->
            val season = s as? JsonObject ?: return@flatMap emptyList<CineEpisode>()
            val seasonNo = season["number"]?.jsonPrimitive?.intOrNull ?: return@flatMap emptyList<CineEpisode>()
            (season["episodes"] as? JsonArray).orEmpty().mapNotNull { e ->
                val ep = e as? JsonObject ?: return@mapNotNull null
                val epId = ep.str("_id")?.takeIf { OBJECT_ID_REGEX.matches(it) } ?: return@mapNotNull null
                val number = ep["number"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                CineEpisode(
                    id = "${fallback.id}_s${seasonNo}e$number",
                    seasonNumber = ep["season"]?.jsonPrimitive?.intOrNull ?: seasonNo,
                    number = number,
                    title = ep.str("name"),
                    pageUrl = episodePage(ref.contentId, epId),
                    audioType = "Dublado",
                )
            }
        }.distinctBy { it.seasonNumber to it.number }
            .sortedWith(compareBy({ it.seasonNumber }, { it.number }))
        if (episodes.isEmpty()) return null
        val item = fallback.copy(
            title = root.str("name") ?: fallback.title,
            synopsis = root.str("description") ?: fallback.synopsis,
            posterUrl = fallback.posterUrl ?: coverUrl(root),
            genres = fallback.genres.ifEmpty { listOfNotNull(root.str("genre")) },
        )
        val seasons = episodes.map { it.seasonNumber }.distinct().map { CineSeason(it, "${it}ª Temporada") }
        return CineDetailData(item = item, seasons = seasons, episodes = episodes, isMetadataEnriched = true)
    }

    private fun coverUrl(o: JsonObject): String? {
        val covers = (o["covers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val poster = covers.firstOrNull { it.str("aspectRatio") == "347:500" }
            ?: covers.firstOrNull()
        return poster?.str("url")?.takeIf { it.startsWith("https://") }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
}
