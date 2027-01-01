package com.kairo.app.providers

import com.kairo.app.model.YouTubeVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CineFallbackFixTest {

    @Test
    fun imdbLookupQueries_extractsMainTitleBeforeSubtitle() {
        val queries = RedeCanaisParser.imdbLookupQueries("Gravity Falls: Um Verão de Mistérios (Dublado)")
        assertEquals(
            listOf("Gravity Falls: Um Verão de Mistérios", "Gravity Falls"),
            queries,
        )
    }

    @Test
    fun imdbLookupQueries_prioritizesOriginalTitle() {
        val queries = RedeCanaisParser.imdbLookupQueries(
            title = "Gravity Falls: Um Verão de Mistérios",
            originalTitle = "Gravity Falls",
        )
        assertEquals("Gravity Falls", queries.first())
        assertTrue(queries.contains("Gravity Falls: Um Verão de Mistérios"))
    }

    @Test
    fun parseImdbSuggestionJson_matchesSeriesWithPortugueseSubtitleWithoutYear() {
        val json = """
            {
              "d": [
                {
                  "id": "tt1865718",
                  "l": "Gravity Falls",
                  "qid": "tvSeries",
                  "y": 2012,
                  "s": "Jason Ritter, Kristen Schaal"
                }
              ]
            }
        """.trimIndent()

        val meta = RedeCanaisParser.parseImdbSuggestionJson(
            rawJson = json,
            title = "Gravity Falls: Um Verão de Mistérios",
            year = null,
            isMovie = false,
        )
        assertNotNull(meta)
        assertEquals("tt1865718", meta?.imdbId)
        assertEquals("Gravity Falls", meta?.originalTitle)
        assertEquals(2012, meta?.year)
    }

    @Test
    fun parseTvMazeShowJson_extractsImdbIdFromExternals() {
        val json = """
            {
              "name": "Gravity Falls",
              "premiered": "2012-06-15",
              "averageRuntime": 23,
              "genres": ["Comedy", "Adventure"],
              "rating": { "average": 8.9 },
              "externals": { "tvrage": 31807, "thetvdb": 259972, "imdb": "tt1865718" },
              "summary": "<p>Twin siblings Dipper and Mabel spend the summer in Gravity Falls.</p>"
            }
        """.trimIndent()

        val meta = RedeCanaisParser.parseTvMazeShowJson(
            rawJson = json,
            title = "Gravity Falls: Um Verão de Mistérios",
            year = null,
        )
        assertNotNull(meta)
        assertEquals("tt1865718", meta?.imdbId)
        assertEquals(2012, meta?.year)
    }

    @Test
    fun cinemetaDesenhos_includesSeriesAndMovies() {
        val refs = CinemetaFallback.catalogsFor("desenhos")
        assertTrue(refs.any { it.type == "series" && it.path.contains("Animation") })
        assertTrue(refs.any { it.type == "movie" && it.path.contains("Animation") })
    }

    @Test
    fun youtubeFallback_matchesMainTitleWithoutPortugueseSubtitle() {
        val titles = RedeCanaisParser.imdbLookupQueries("Gravity Falls: Um Verão de Mistérios")
        val pick = YouTubeMovieMatcher.pick(
            videos = listOf(
                YouTubeVideo(
                    videoId = "abc12345678",
                    title = "Gravity Falls S01E01 Dublado Completo",
                    channel = "Desenhos BR",
                    durationSec = 22 * 60L,
                ),
            ),
            titles = titles,
            year = null,
            isMovie = false,
            runtimeMinutes = null,
            season = 1,
            episode = 1,
        )
        assertNotNull(pick)
        assertEquals("abc12345678", pick?.videoId)
    }
}
