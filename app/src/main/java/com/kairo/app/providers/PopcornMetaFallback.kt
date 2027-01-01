package com.kairo.app.providers

import com.kairo.app.core.KairoJson
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicReference

data class PopcornDetailMeta(
    val imdbId: String,
    val tmdbId: Int? = null,
    val titlePt: String? = null,
    val originalTitle: String? = null,
    val synopsisPt: String? = null,
    val synopsisEn: String? = null,
    val posterUrl: String? = null,
    val fanartUrl: String? = null,
    val year: Int? = null,
    val runtimeMinutes: Int? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
    val trailerUrl: String? = null,
)

/**
 * Pool de mirrors da API pública do Popcorn Time (`popcorn-ru` / `serv01`).
 *
 * No KAIRO ela NÃO é usada para BitTorrent (o player toca HTTP/HLS/MP4 via Media3),
 * e sim como:
 * 1) Fonte rápida de metadados em PT-BR (`?locale=pt` em `/movie/{imdb}` e `/show/{imdb}`),
 *    trazendo título, sinopse e pôsteres oficiais do TMDB sem exigir API key — substituindo
 *    o iTunes Search BR que passou a devolver 0 resultados.
 * 2) Redundância de `imdb_id -> tmdb_id` para montar URLs diretas do Vaiquecol (`embed2/{tmdb}-{t}-{e}`).
 * 3) Reserva de catálogo/busca caso `v3-cinemeta.strem.io` fique indisponível.
 */
object PopcornMetaFallback {

    val MIRRORS: List<String> = listOf(
        "https://fusme.link",
        "https://jfper.link",
        "https://uxert.link",
        "https://yrkde.link",
    )

    private val preferredMirror = AtomicReference<String?>(null)
    private val IMDB_ID_REGEX = Regex("""^tt\d{5,10}$""")
    private val YEAR_REGEX = Regex("""(19|20)\d{2}""")

    fun orderedMirrors(): List<String> {
        val preferred = preferredMirror.get() ?: return MIRRORS
        if (preferred !in MIRRORS) return MIRRORS
        return listOf(preferred) + MIRRORS.filterNot { it == preferred }
    }

    fun markHealthy(mirror: String) {
        if (mirror in MIRRORS) preferredMirror.set(mirror)
    }

    fun resetPreferredMirror() {
        preferredMirror.set(null)
    }

    /** Endpoint de detalhe com tradução PT-BR (título, sinopse e pôster do TMDB). */
    fun detailPath(imdbId: String, isMovie: Boolean): String =
        "/${if (isMovie) "movie" else "show"}/${imdbId.trim()}?locale=pt"

    /**
     * Caminhos de catálogo reserva (SEM `locale=pt`, porque em listagens o parâmetro filtra
     * apenas itens com torrent PT-BR e retorna quase sempre lista vazia).
     */
    fun catalogPathsFor(categoryId: String): List<Pair<Boolean, String>> = when (categoryId) {
        "desenhos" -> listOf(
            false to "/shows/1?sort=trending&genre=animation",
            true to "/movies/1?sort=trending&genre=animation",
        )
        "netflix", "prime", "doramas" -> listOf(
            false to "/shows/1?sort=trending",
        )
        "lancamentos", "filmes2026", "filmes2025" -> listOf(
            true to "/movies/1?sort=last%20added",
        )
        "all" -> listOf(
            true to "/movies/1?sort=trending",
            false to "/shows/1?sort=trending",
        )
        else -> listOf(
            true to "/movies/1?sort=trending",
        )
    }

    fun searchPaths(encodedQuery: String): List<Pair<Boolean, String>> = listOf(
        true to "/movies/1?keywords=$encodedQuery&sort=trending",
        false to "/shows/1?keywords=$encodedQuery&sort=trending",
    )

    fun upgradeHttps(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            clean.startsWith("https://", ignoreCase = true) -> clean
            clean.startsWith("http://", ignoreCase = true) -> "https://" + clean.substring(7)
            else -> null
        }
    }

    fun parseDetailMetadata(rawJson: String): PopcornDetailMeta? {
        val obj = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val imdbId = (obj["imdb_id"] ?: obj["_id"])?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { IMDB_ID_REGEX.matches(it) } ?: return null

        val locale = obj["locale"] as? JsonObject
        val images = obj["images"] as? JsonObject
        val ratingObj = obj["rating"] as? JsonObject

        val originalTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val titlePt = locale?.get("title")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length >= 2 }

        val synopsisPt = locale?.get("synopsis")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length > 15 }
        val synopsisEn = obj["synopsis"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length > 15 }

        val posterUrl = upgradeHttps(locale?.get("poster")?.jsonPrimitive?.contentOrNull)
            ?: upgradeHttps(images?.get("poster")?.jsonPrimitive?.contentOrNull)
        val fanartUrl = upgradeHttps(locale?.get("fanart")?.jsonPrimitive?.contentOrNull)
            ?: upgradeHttps(images?.get("fanart")?.jsonPrimitive?.contentOrNull)

        val tmdbId = obj["tmdb_id"]?.jsonPrimitive?.intOrNull
            ?: obj["tmdb_id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val year = obj["year"]?.jsonPrimitive?.contentOrNull
            ?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }
            ?: obj["year"]?.jsonPrimitive?.intOrNull
        val runtime = obj["runtime"]?.jsonPrimitive?.intOrNull
            ?: obj["runtime"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val runtimeOk = runtime?.takeIf { it in 10..400 }

        val ratingPct = ratingObj?.get("percentage")?.jsonPrimitive?.intOrNull
            ?: ratingObj?.get("percentage")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val rating = ratingPct?.takeIf { it in 1..100 }?.let { it / 10.0 }

        val genres = (obj["genres"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            ?.map { CinemetaFallback.genrePt(it) }
            ?.distinct()
            ?.take(5)
            .orEmpty()

        val trailerUrl = upgradeHttps(obj["trailer"]?.jsonPrimitive?.contentOrNull)
            ?.takeIf { it.contains("youtube.com", ignoreCase = true) || it.contains("youtu.be", ignoreCase = true) }

        return PopcornDetailMeta(
            imdbId = imdbId,
            tmdbId = tmdbId,
            titlePt = titlePt,
            originalTitle = originalTitle,
            synopsisPt = synopsisPt,
            synopsisEn = synopsisEn,
            posterUrl = posterUrl,
            fanartUrl = fanartUrl,
            year = year,
            runtimeMinutes = runtimeOk,
            rating = rating,
            genres = genres,
            trailerUrl = trailerUrl,
        )
    }

    fun parseCatalogJson(rawJson: String, isMovie: Boolean): List<CineItem> {
        val arr = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val imdbId = (obj["imdb_id"] ?: obj["_id"])?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { IMDB_ID_REGEX.matches(it) } ?: return@mapNotNull null
            val locale = obj["locale"] as? JsonObject
            val images = obj["images"] as? JsonObject
            val ratingObj = obj["rating"] as? JsonObject

            val originalTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val localizedTitle = locale?.get("title")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length >= 2 }
            val displayTitle = localizedTitle ?: originalTitle ?: return@mapNotNull null

            val year = obj["year"]?.jsonPrimitive?.contentOrNull
                ?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }
                ?: obj["year"]?.jsonPrimitive?.intOrNull
            val poster = upgradeHttps(locale?.get("poster")?.jsonPrimitive?.contentOrNull)
                ?: upgradeHttps(images?.get("poster")?.jsonPrimitive?.contentOrNull)
            val synopsis = locale?.get("synopsis")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length > 15 }
                ?: obj["synopsis"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length > 15 }
            val ratingPct = ratingObj?.get("percentage")?.jsonPrimitive?.intOrNull
                ?: ratingObj?.get("percentage")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val genres = (obj["genres"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                ?.map { CinemetaFallback.genrePt(it) }
                ?.distinct()
                ?.take(5)
                .orEmpty()

            CineItem(
                id = CinemetaFallback.ID_PREFIX + imdbId,
                title = displayTitle,
                pageUrl = CinemetaFallback.pageUrlFor(imdbId),
                posterUrl = poster,
                year = year,
                isMovie = isMovie,
                synopsis = synopsis,
                genres = genres,
                originalTitle = originalTitle?.takeIf { !it.equals(displayTitle, ignoreCase = true) },
                rating = ratingPct?.takeIf { it in 1..100 }?.let { it / 10.0 },
                imdbId = imdbId,
            )
        }
    }

    /** Aplica título, sinopse e pôster em PT-BR sobre uma ficha vinda do Cinemeta (em inglês). */
    fun applyLocalization(detail: CineDetailData, meta: PopcornDetailMeta?): CineDetailData {
        if (meta == null) return detail
        val cur = detail.item
        val ptTitle = meta.titlePt
        val newTitle = ptTitle ?: cur.title
        val newOriginal = cur.originalTitle
            ?: meta.originalTitle?.takeIf { !it.equals(newTitle, ignoreCase = true) }
            ?: cur.title.takeIf { !it.equals(newTitle, ignoreCase = true) }

        return detail.copy(
            item = cur.copy(
                title = newTitle,
                originalTitle = newOriginal,
                synopsis = meta.synopsisPt ?: cur.synopsis ?: meta.synopsisEn,
                posterUrl = cur.posterUrl ?: meta.posterUrl,
                year = cur.year ?: meta.year,
                runtimeMinutes = cur.runtimeMinutes ?: meta.runtimeMinutes,
                rating = cur.rating ?: meta.rating,
                genres = if (cur.genres.isNotEmpty()) cur.genres else meta.genres,
            ),
        )
    }

    /** Monta uma ficha de filme caso o Cinemeta falhe mas o pool Popcorn tenha respondido. */
    fun buildMovieDetailFallback(meta: PopcornDetailMeta, fallback: CineItem): CineDetailData {
        val displayTitle = meta.titlePt ?: meta.originalTitle ?: fallback.title
        val item = fallback.copy(
            id = CinemetaFallback.ID_PREFIX + meta.imdbId,
            title = displayTitle,
            originalTitle = meta.originalTitle?.takeIf { !it.equals(displayTitle, ignoreCase = true) }
                ?: fallback.originalTitle,
            pageUrl = CinemetaFallback.pageUrlFor(meta.imdbId),
            posterUrl = meta.posterUrl ?: fallback.posterUrl,
            year = meta.year ?: fallback.year,
            isMovie = true,
            synopsis = meta.synopsisPt ?: meta.synopsisEn ?: fallback.synopsis,
            genres = if (meta.genres.isNotEmpty()) meta.genres else fallback.genres,
            runtimeMinutes = meta.runtimeMinutes ?: fallback.runtimeMinutes,
            rating = meta.rating ?: fallback.rating,
            imdbId = meta.imdbId,
        )
        val ep = CineEpisode(
            id = "${item.id}_play",
            seasonNumber = 1,
            number = 1,
            title = "Filme Completo",
            pageUrl = item.pageUrl,
            audioType = null,
        )
        return CineDetailData(item = item, episodes = listOf(ep), isMetadataEnriched = true)
    }
}
