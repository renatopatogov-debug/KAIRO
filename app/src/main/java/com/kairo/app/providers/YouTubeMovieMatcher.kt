package com.kairo.app.providers

import com.kairo.app.model.YouTubeVideo
import java.text.Normalizer
import kotlin.math.abs

/**
 * Reserva do Cine pelo YouTube: muitos canais publicam filmes e episódios inteiros (dublados).
 * O casamento é estrito para não tocar trailer, crítica ou resumo no lugar do título.
 */
object YouTubeMovieMatcher {
    private const val MIN_MOVIE_SEC = 60 * 60L
    private const val MIN_EPISODE_SEC = 15 * 60L
    private const val RUNTIME_TOLERANCE = 0.10
    private val BLOCKED = listOf(
        "trailer", "teaser", "resumo", "review", "critica", "explicado", "explicacao", "reacao", "react",
        "analise", "cortes", "cena", "cenas", "bastidores", "making of", "curiosidades", "resenha",
        "gameplay", "podcast", "ao vivo", "live", "parodia", "fan film", "fanfilm",
    )
    private val YEAR_REGEX = Regex("""\b(19[2-9]\d|20[0-4]\d)\b""")

    fun queries(titles: List<String>, year: Int?, isMovie: Boolean, season: Int, episode: Int): List<String> =
        titles.map { cleanTitle(it) }.filter { it.isNotBlank() }.distinct().map { t ->
            if (isMovie) listOfNotNull(t, "filme completo dublado", year?.toString()).joinToString(" ")
            else "$t temporada $season episódio $episode dublado"
        }

    /** Melhor vídeo ou `null` quando nenhum é confiável. */
    fun pick(
        videos: List<YouTubeVideo>,
        titles: List<String>,
        year: Int?,
        isMovie: Boolean,
        runtimeMinutes: Int?,
        season: Int = 1,
        episode: Int = 1,
    ): YouTubeVideo? {
        val keys = titles.map { key(cleanTitle(it)) }.filter { it.length >= 3 }.distinct()
        if (keys.isEmpty()) return null
        return videos.filter { v ->
            val vk = key(v.title)
            val minSec = if (isMovie) MIN_MOVIE_SEC else MIN_EPISODE_SEC
            v.durationSec >= minSec &&
                keys.any { containsWords(vk, it) && !looksLikeSequel(vk, it) } &&
                BLOCKED.none { b -> containsWords(vk, key(b)) && keys.none { containsWords(it, key(b)) } } &&
                yearOk(v.title, year) &&
                runtimeOk(v.durationSec, runtimeMinutes) &&
                (isMovie || episodeOk(vk, season, episode))
        }.maxByOrNull { v ->
            val vk = key(v.title)
            var score = 0
            if ("completo" in vk) score += 2
            if ("dublado" in vk) score += 2
            if (year != null && v.title.contains(year.toString())) score += 1
            score
        }
    }

    fun cleanTitle(raw: String): String =
        raw.replace(Regex("""\((dublado|legendado|nacional|dual[^)]*)\)""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s-\s(19|20)\d{2}.*$"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun key(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()

    private val SEQUEL_TOKENS = setOf("2", "3", "4", "5", "6", "7", "8", "9", "ii", "iii", "iv", "v", "vi", "parte", "part", "capitulo")

    /** "Tropa de Elite 2" não é "Tropa de Elite": número ou "parte" logo depois do título indica continuação. */
    fun looksLikeSequel(videoKey: String, titleKey: String): Boolean {
        val after = " $videoKey ".substringAfter(" $titleKey ", "").trim().split(' ').firstOrNull().orEmpty()
        return after in SEQUEL_TOKENS
    }

    private fun containsWords(haystack: String, needle: String): Boolean =
        " $haystack ".contains(" $needle ")

    /** Um ano diferente no título do vídeo indica outro filme (remake, sequência). */
    private fun yearOk(videoTitle: String, year: Int?): Boolean {
        if (year == null) return true
        val years = YEAR_REGEX.findAll(videoTitle).map { it.value.toInt() }.toList()
        return years.isEmpty() || years.any { abs(it - year) <= 1 }
    }

    private fun runtimeOk(durationSec: Long, runtimeMinutes: Int?): Boolean {
        val expected = runtimeMinutes?.takeIf { it > 0 }?.times(60L) ?: return true
        return abs(durationSec - expected) <= expected * RUNTIME_TOLERANCE
    }

    private fun episodeOk(videoKey: String, season: Int, episode: Int): Boolean {
        val patterns = listOf(
            "s${season.toString().padStart(2, '0')}e${episode.toString().padStart(2, '0')}",
            "s${season}e$episode",
            "${season}x${episode.toString().padStart(2, '0')}",
            "episodio $episode",
            "ep $episode",
            "ep${episode.toString().padStart(2, '0')}",
        )
        return patterns.any { containsWords(videoKey, it) }
    }
}
