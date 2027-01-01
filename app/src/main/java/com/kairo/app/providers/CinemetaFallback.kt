package com.kairo.app.providers

import com.kairo.app.core.KairoJson
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import com.kairo.app.model.CineSeason
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/**
 * Catálogo alternativo do Cine, independente do RedeCanais.
 *
 * Títulos vêm do Cinemeta (add-on público de metadados do Stremio, por ID do IMDb) e o vídeo
 * sai pelo Plenoflu → vaiquecol, que também é indexado por IMDb. Só entra em cena quando o
 * RedeCanais falha ou não tem o título buscado.
 *
 * Itens desse catálogo têm `id` com prefixo [ID_PREFIX] e `pageUrl` na página do IMDb, para que
 * favoritos e "continuar assistindo" consigam reabri-los mesmo sem o `imdbId` salvo.
 */
object CinemetaFallback {
    const val ID_PREFIX = "cm_"
    const val SOURCE_LABEL = "Catálogo alternativo"
    private const val BASE = "https://v3-cinemeta.strem.io"
    private const val IMDB_TITLE_BASE = "https://www.imdb.com/title/"
    private val IMDB_ID_REGEX = Regex("""^tt\d{5,10}$""")
    private val IMDB_PAGE_REGEX = Regex("""imdb\.com/title/(tt\d{5,10})""", RegexOption.IGNORE_CASE)
    private val YEAR_REGEX = Regex("""(\d{4})""")
    private val PLENO_TITLE_REGEX = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)

    data class CatalogRef(val type: String, val path: String)

    fun isCinemetaItem(id: String?): Boolean = id?.startsWith(ID_PREFIX) == true

    fun isCinemetaPage(url: String?): Boolean = url != null && IMDB_PAGE_REGEX.containsMatchIn(url)

    fun imdbIdFromPage(url: String?): String? = url?.let { IMDB_PAGE_REGEX.find(it)?.groupValues?.get(1) }

    fun pageUrlFor(imdbId: String): String = "$IMDB_TITLE_BASE$imdbId/"

    private val EPISODE_FRAGMENT_REGEX = Regex("""#s(\d{1,3})e(\d{1,4})$""")

    /** (temporada, episódio) gravados no fragmento `#sXeY` das URLs de episódio. */
    fun episodeFromPage(url: String?): Pair<Int, Int>? {
        val m = url?.let { EPISODE_FRAGMENT_REGEX.find(it) } ?: return null
        val season = m.groupValues[1].toIntOrNull() ?: return null
        val episode = m.groupValues[2].toIntOrNull() ?: return null
        return season to episode
    }

    /** Equivalente aproximado de cada categoria do RedeCanais no Cinemeta. */
    fun catalogsFor(categoryId: String): List<CatalogRef> = when (categoryId) {
        "filmes2026" -> listOf(CatalogRef("movie", "year/genre=2026"))
        "filmes2025" -> listOf(CatalogRef("movie", "year/genre=2025"))
        "netflix", "prime", "doramas" -> listOf(CatalogRef("series", "top"))
        "desenhos" -> listOf(
            CatalogRef("series", "top/genre=Animation"),
            CatalogRef("movie", "top/genre=Animation"),
        )
        "all" -> listOf(CatalogRef("movie", "top"), CatalogRef("series", "top"))
        else -> listOf(CatalogRef("movie", "top"))
    }

    /**
     * Escolhe no resultado da busca do RedeCanais o mesmo título do Cinemeta. Os nomes costumam
     * diferir (ex.: "Misery" × "Louca Obsessão"), então o critério é o ano exato, na ordem de
     * relevância da busca. Sem ano conhecido, não arrisca.
     */
    /**
     * Card do RedeCanais para o mesmo título. Com [titles], exige nome igual (ignorando acento,
     * caixa e "(Dublado)") e aceita ano ±1, porque o RedeCanais às vezes usa o ano de estreia no Brasil.
     * Sem [titles], cai no critério antigo: primeiro card do mesmo ano.
     */
    fun pickRedeCanaisMatch(cards: List<CineItem>, year: Int?, titles: List<String> = emptyList()): CineItem? {
        if (year == null) return null
        val pool = cards.filterNot { isCinemetaItem(it.id) }
        val keys = titles.flatMap { titleKeys(it) }.filter { it.length >= 2 }.toSet()
        if (keys.isEmpty()) return pool.firstOrNull { it.year == year }
        val sameTitle = pool.filter { card -> titleKeys(card.title).any { it in keys } }
        return sameTitle.firstOrNull { it.year == year }
            ?: sameTitle.firstOrNull { y -> y.year != null && kotlin.math.abs(y.year - year) <= 1 }
    }

    /** Nome normalizado e, quando houver subtítulo ("Pulp Fiction: Tempo de Violência"), só a parte principal. */
    fun titleKeys(raw: String): List<String> {
        val clean = YouTubeMovieMatcher.cleanTitle(raw)
        val full = YouTubeMovieMatcher.key(clean)
        val main = YouTubeMovieMatcher.key(clean.substringBefore(':').substringBefore(" - "))
        return listOf(full, main).filter { it.isNotBlank() }.distinct()
    }

    private val GENRES_PT = mapOf(
        "action" to "Ação", "adventure" to "Aventura", "animation" to "Animação", "biography" to "Biografia",
        "comedy" to "Comédia", "crime" to "Crime", "documentary" to "Documentário", "drama" to "Drama",
        "family" to "Família", "fantasy" to "Fantasia", "film-noir" to "Noir", "history" to "História",
        "horror" to "Terror", "music" to "Música", "musical" to "Musical", "mystery" to "Mistério",
        "romance" to "Romance", "sci-fi" to "Ficção científica", "science fiction" to "Ficção científica",
        "short" to "Curta", "sport" to "Esporte", "thriller" to "Suspense", "war" to "Guerra",
        "western" to "Faroeste", "reality-tv" to "Reality", "talk-show" to "Talk show", "game-show" to "Game show",
        "news" to "Notícias", "adult" to "Adulto",
        // Séries (TMDB / TVMaze)
        "action & adventure" to "Ação e aventura", "sci-fi & fantasy" to "Ficção científica e fantasia",
        "war & politics" to "Guerra e política", "kids" to "Infantil", "soap" to "Novela", "reality" to "Reality",
        "talk" to "Talk show", "science-fiction" to "Ficção científica",
        // Anime e mangá (AniList / MangaDex)
        "slice of life" to "Cotidiano", "supernatural" to "Sobrenatural", "psychological" to "Psicológico",
        "sports" to "Esporte", "magic" to "Magia", "martial arts" to "Artes marciais", "school life" to "Vida escolar",
        "school" to "Escola", "monsters" to "Monstros", "award winning" to "Premiado", "long strip" to "Tira longa",
        "web comic" to "Webcomic", "full color" to "Colorido", "historical" to "Histórico", "military" to "Militar",
        "post-apocalyptic" to "Pós-apocalíptico", "reincarnation" to "Reencarnação", "time travel" to "Viagem no tempo",
        "video games" to "Videogames", "survival" to "Sobrevivência", "tragedy" to "Tragédia", "medical" to "Médico",
        "cooking" to "Culinária", "demons" to "Demônios", "ghosts" to "Fantasmas", "vampires" to "Vampiros",
        "zombies" to "Zumbis", "villainess" to "Vilã", "harem" to "Harém", "superhero" to "Super-herói",
        "crossdressing" to "Crossdressing", "delinquents" to "Delinquentes", "police" to "Policial",
        "samurai" to "Samurai", "ninja" to "Ninja", "office workers" to "Escritório", "aliens" to "Alienígenas",
        "animals" to "Animais", "philosophical" to "Filosófico", "official colored" to "Colorido oficial",
        "4-koma" to "4-koma", "oneshot" to "One-shot", "adaptation" to "Adaptação", "anthology" to "Antologia",
    )

    /** Gênero do Cinemeta (inglês) em português; desconhecido fica como veio. */
    fun genrePt(raw: String): String = GENRES_PT[raw.trim().lowercase()] ?: raw.trim()

    /** A página do Plenoflu lista servidores (filmes: `data-id="dyn:..."`; séries: `TVSHOW_TOKEN`)? */
    fun plenofluPageHasPlayers(html: String?): Boolean {
        if (html.isNullOrBlank()) return false
        return html.contains("player_token") || html.contains("TVSHOW_TOKEN") || html.contains("data-id=\"dyn:")
    }

    /** Título em português que o Plenoflu mostra na `<title>` ("Louca Obsessão (1990) - SuperCDN"). */
    fun parsePlenofluTitle(html: String): String? {
        val raw = PLENO_TITLE_REGEX.find(html)?.groupValues?.get(1) ?: return null
        val title = raw.replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"")
            .replace(Regex("""\s*-\s*SuperCDN\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\((19|20)\d{2}\)\s*$"""), "")
            .trim()
        return title.takeIf { it.length >= 2 && !it.contains("404") && !it.equals("SuperCDN", ignoreCase = true) }
    }

    fun catalogUrl(ref: CatalogRef): String = "$BASE/catalog/${ref.type}/${ref.path}.json"

    fun searchUrls(encodedQuery: String): List<String> = listOf(
        "$BASE/catalog/movie/top/search=$encodedQuery.json",
        "$BASE/catalog/series/top/search=$encodedQuery.json",
    )

    fun metaUrl(imdbId: String, isMovie: Boolean): String =
        "$BASE/meta/${if (isMovie) "movie" else "series"}/$imdbId.json"

    fun parseCatalogJson(rawJson: String): List<CineItem> {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val metas = root["metas"] as? JsonArray ?: return emptyList()
        return metas.mapNotNull { el -> (el as? JsonObject)?.let(::itemFromMeta) }
    }

    /** Intercala as listas (filme, série, filme...) sem repetir títulos. */
    fun interleave(lists: List<List<CineItem>>, limit: Int): List<CineItem> {
        val out = LinkedHashMap<String, CineItem>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (list in lists) {
                val item = list.getOrNull(i) ?: continue
                out.putIfAbsent(item.id, item)
                if (out.size >= limit) return out.values.toList()
            }
        }
        return out.values.toList()
    }

    /** ID do TMDB que o vaiquecol usa nas URLs de série (`embed2/{tmdb}-{t}-{e}`). */
    fun parseTmdbId(rawJson: String): Int? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val meta = root["meta"] as? JsonObject ?: return null
        return meta["moviedb_id"]?.jsonPrimitive?.intOrNull
            ?: meta["moviedb_id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
    }

    /**
     * Monta a ficha a partir do `/meta`. Filmes viram um único "episódio"; séries listam só episódios
     * já lançados (temporada 0, de especiais, fica de fora porque o Plenoflu não a indexa).
     */
    fun parseDetailJson(rawJson: String, fallback: CineItem, nowMs: Long = System.currentTimeMillis()): CineDetailData? {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val meta = root["meta"] as? JsonObject ?: return null
        val parsed = itemFromMeta(meta) ?: return null
        val item = parsed.copy(
            isMovie = fallback.isMovie,
            posterUrl = parsed.posterUrl ?: fallback.posterUrl,
            synopsis = parsed.synopsis ?: fallback.synopsis,
            castSummary = (meta["cast"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                ?.take(4)?.joinToString(", ")?.takeIf(String::isNotEmpty),
            director = (meta["director"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                ?.take(2)?.joinToString(", ")?.takeIf(String::isNotEmpty),
            runtimeMinutes = meta["runtime"]?.jsonPrimitive?.contentOrNull
                ?.let { Regex("""(\d{1,3})""").find(it)?.groupValues?.get(1)?.toIntOrNull() }
                ?.takeIf { it in 10..400 },
        )
        val imdbId = item.imdbId ?: return null

        if (item.isMovie) {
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

        val videos = (meta["videos"] as? JsonArray).orEmpty()
        val episodes = videos.mapNotNull { el ->
            val v = el as? JsonObject ?: return@mapNotNull null
            val season = v["season"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val number = (v["episode"] ?: v["number"])?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            if (season < 1 || number < 1) return@mapNotNull null
            val releasedMs = (v["released"] ?: v["firstAired"])?.jsonPrimitive?.contentOrNull
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            if (releasedMs != null && releasedMs > nowMs) return@mapNotNull null
            val name = (v["name"] ?: v["title"])?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
            CineEpisode(
                id = "${item.id}_s${season}e$number",
                seasonNumber = season,
                number = number,
                title = name,
                pageUrl = "${pageUrlFor(imdbId)}#s${season}e$number",
                audioType = null,
            )
        }
            .distinctBy { it.seasonNumber to it.number }
            .sortedWith(compareBy({ it.seasonNumber }, { it.number }))
        val seasons = episodes.map { it.seasonNumber }.distinct().map { CineSeason(it, "${it}ª Temporada") }
        return CineDetailData(item = item, seasons = seasons, episodes = episodes, isMetadataEnriched = true)
    }

    private fun itemFromMeta(meta: JsonObject): CineItem? {
        val imdbId = (meta["imdb_id"] ?: meta["id"])?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { IMDB_ID_REGEX.matches(it) } ?: return null
        val name = meta["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val type = meta["type"]?.jsonPrimitive?.contentOrNull
        val year = (meta["releaseInfo"] ?: meta["year"])?.jsonPrimitive?.contentOrNull
            ?.let { YEAR_REGEX.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val genres = ((meta["genres"] ?: meta["genre"]) as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            ?.map { genrePt(it) }?.distinct()
            ?.take(5).orEmpty()
        return CineItem(
            id = "$ID_PREFIX$imdbId",
            title = name,
            pageUrl = pageUrlFor(imdbId),
            posterUrl = meta["poster"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") },
            year = year,
            isMovie = type != "series",
            synopsis = meta["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length > 20 },
            genres = genres,
            rating = meta["imdbRating"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull(),
            platforms = listOf(SOURCE_LABEL),
            imdbId = imdbId,
        )
    }
}

/** Fluxo de séries do Plenoflu (`/tvshow/{imdb}/{t}/{e}` → `getOptions`), em vigor desde dez/2026. */
object PlenofluSeriesParser {
    data class TvShowPage(val token: String, val episodeContentId: Long)
    data class EmbedOption(val id: String, val url: String?, val isDubbed: Boolean)

    private val TOKEN_REGEX = Regex("""TVSHOW_TOKEN\s*=\s*['"]([0-9]+\.[0-9a-fA-F]+)['"]""")
    private val EPISODE_REGEX = Regex("""DIRECT_EPISODE_ID\s*=\s*(\d+)""")

    fun parseTvShowPage(html: String): TvShowPage? {
        val token = TOKEN_REGEX.find(html)?.groupValues?.get(1) ?: return null
        val episodeId = EPISODE_REGEX.find(html)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return TvShowPage(token, episodeId)
    }

    /** `type` 1 = dublado, 2 = legendado (mesmo critério do player do Plenoflu). */
    fun parseOptionsJson(rawJson: String): List<EmbedOption> {
        val root = runCatching { KairoJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
        val options = ((root["data"] as? JsonObject)?.get("options") as? JsonArray) ?: return emptyList()
        return options.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["ID"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val url = o["url"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.startsWith("https://") }
            EmbedOption(id = id, url = url, isDubbed = o["type"]?.jsonPrimitive?.intOrNull != 2)
        }
    }
}
