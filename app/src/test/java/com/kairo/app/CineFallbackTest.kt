package com.kairo.app

import com.kairo.app.model.CineItem
import com.kairo.app.providers.CinemetaFallback
import com.kairo.app.providers.HifiMusicHelper
import com.kairo.app.providers.PlenofluSeriesParser
import com.kairo.app.providers.RedeCanaisParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CineFallbackTest {

    // Formato real de v3-cinemeta.strem.io/catalog/movie/top.json (campos relevantes).
    private val catalogJson = """
        {"metas":[
          {"id":"tt0816692","imdb_id":"tt0816692","type":"movie","name":"Interstellar","releaseInfo":"2014",
           "poster":"https://images.metahub.space/poster/small/tt0816692/img","imdbRating":"8.7",
           "genres":["Adventure","Drama","Sci-Fi"],"description":"A team of explorers travel through a wormhole in space."},
          {"id":"tt0944947","type":"series","name":"Game of Thrones","releaseInfo":"2011–2019",
           "poster":"http://insecure.example/poster.jpg"},
          {"id":"kitsu:123","type":"series","name":"Sem IMDb"},
          {"id":"tt1234567","type":"movie"}
        ]}
    """.trimIndent()

    @Test
    fun `Cinemeta catalog becomes CineItems keyed by IMDb`() {
        val items = CinemetaFallback.parseCatalogJson(catalogJson)
        assertEquals(2, items.size)

        val movie = items[0]
        assertEquals("cm_tt0816692", movie.id)
        assertEquals("tt0816692", movie.imdbId)
        assertEquals("https://www.imdb.com/title/tt0816692/", movie.pageUrl)
        assertTrue(movie.isMovie)
        assertEquals(2014, movie.year)
        assertEquals(8.7, movie.rating!!, 0.001)
        assertEquals(listOf("Aventura", "Drama", "Ficção científica"), movie.genres)
        assertTrue(CinemetaFallback.isCinemetaItem(movie.id))

        val series = items[1]
        assertFalse(series.isMovie)
        assertEquals(2011, series.year)
        assertNull("pôster sem HTTPS é descartado", series.posterUrl)

        assertTrue(CinemetaFallback.parseCatalogJson("not json").isEmpty())
    }

    @Test
    fun `Cinemeta page helpers survive favorites and continue-watching`() {
        assertTrue(CinemetaFallback.isCinemetaPage("https://www.imdb.com/title/tt0903747/#s2e3"))
        assertFalse(CinemetaFallback.isCinemetaPage("https://www.redecanais.ca/breaking-bad_abc123.html"))
        assertEquals("tt0903747", CinemetaFallback.imdbIdFromPage("https://www.imdb.com/title/tt0903747/#s2e3"))
        assertEquals(2 to 3, CinemetaFallback.episodeFromPage("https://www.imdb.com/title/tt0903747/#s2e3"))
        assertNull(CinemetaFallback.episodeFromPage("https://www.imdb.com/title/tt0816692/"))
        assertFalse(CinemetaFallback.isCinemetaItem("rc_abc123"))
    }

    @Test
    fun `Cinemeta series detail lists only aired regular episodes in order`() {
        val now = Instant.parse("2026-12-17T00:00:00Z").toEpochMilli()
        val raw = """
            {"meta":{"id":"tt0903747","imdb_id":"tt0903747","type":"series","name":"Breaking Bad","releaseInfo":"2008–2013",
             "cast":["Bryan Cranston","Aaron Paul"],"runtime":"49 min","moviedb_id":1396,
             "videos":[
               {"season":1,"episode":2,"number":2,"name":"Cat's in the Bag...","released":"2008-01-27T05:00:00.000Z"},
               {"season":1,"episode":1,"number":1,"name":"Pilot","released":"2008-01-20T05:00:00.000Z"},
               {"season":0,"episode":1,"number":1,"name":"Special","released":"2009-02-17T05:00:00.000Z"},
               {"season":2,"episode":1,"number":1,"name":"Seven Thirty-Seven","released":"2009-03-08T05:00:00.000Z"},
               {"season":3,"episode":1,"number":1,"name":"Not Yet","released":"2027-05-01T05:00:00.000Z"}
             ]}}
        """.trimIndent()
        val fallback = CineItem(id = "cm_tt0903747", title = "Breaking Bad", pageUrl = "https://www.imdb.com/title/tt0903747/", isMovie = false)
        val detail = CinemetaFallback.parseDetailJson(raw, fallback, nowMs = now)
        assertNotNull(detail)
        detail!!
        assertEquals(listOf(1, 2), detail.seasons.map { it.number })
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), detail.episodes.map { it.seasonNumber to it.number })
        assertEquals("Pilot", detail.episodes.first().title)
        assertEquals("https://www.imdb.com/title/tt0903747/#s1e2", detail.episodes[1].pageUrl)
        assertEquals("Bryan Cranston, Aaron Paul", detail.item.castSummary)
        assertEquals(49, detail.item.runtimeMinutes)
        assertTrue(detail.isMetadataEnriched)
        assertEquals(1396, CinemetaFallback.parseTmdbId(raw))
    }

    @Test
    fun `Cinemeta movie detail becomes a single playable episode`() {
        val raw = """{"meta":{"id":"tt0816692","type":"movie","name":"Interstellar","releaseInfo":"2014"}}"""
        val fallback = CineItem(id = "cm_tt0816692", title = "Interstellar", pageUrl = "https://www.imdb.com/title/tt0816692/", isMovie = true)
        val detail = CinemetaFallback.parseDetailJson(raw, fallback)!!
        assertEquals(1, detail.episodes.size)
        assertEquals("cm_tt0816692_play", detail.episodes[0].id)
        assertEquals("https://www.imdb.com/title/tt0816692/", detail.episodes[0].pageUrl)
        assertTrue(detail.seasons.isEmpty())
    }

    @Test
    fun `Cinemeta category mapping and interleave keep movies and series mixed without repeats`() {
        assertEquals(2, CinemetaFallback.catalogsFor("all").size)
        assertEquals("https://v3-cinemeta.strem.io/catalog/movie/year/genre=2026.json",
            CinemetaFallback.catalogUrl(CinemetaFallback.catalogsFor("filmes2026").single()))
        assertEquals("series", CinemetaFallback.catalogsFor("netflix").single().type)
        assertEquals("movie", CinemetaFallback.catalogsFor("categoria-desconhecida").single().type)

        fun item(id: String) = CineItem(id = id, title = id, pageUrl = "https://www.imdb.com/title/$id/")
        val merged = CinemetaFallback.interleave(
            listOf(listOf(item("a"), item("b"), item("c")), listOf(item("x"), item("a"))),
            limit = 4,
        )
        assertEquals(listOf("a", "x", "b", "c"), merged.map { it.id })
    }

    @Test
    fun `Plenoflu series page and getOptions are parsed from the December 2026 format`() {
        val html = """
            <script> var HOME_URL = 'https://plenoflu.com'; var TVSHOW_ID = 26798;
            var TVSHOW_TOKEN = '1797606653.92c6fa60ac16ed50eb603debafc800e62b2430fd2317de5a5a9ea21c986ee0c9';
            var DIRECT_EPISODE_ID = 58258; </script>
        """.trimIndent()
        val page = PlenofluSeriesParser.parseTvShowPage(html)
        assertNotNull(page)
        assertEquals(58258L, page!!.episodeContentId)
        assertTrue(page.token.startsWith("1797606653."))
        assertNull(PlenofluSeriesParser.parseTvShowPage("<html>Método 'tt0944947' não encontrado</html>"))
        assertNull(PlenofluSeriesParser.parseTvShowPage(html.replace("58258", "0")))

        val options = PlenofluSeriesParser.parseOptionsJson(
            """{"errors":"0","message":"success","data":{"options":[
              {"ID":"dyn:episode:58258:vaiquecol","contentid":58258,"type":1,"url":"https:\/\/vaiquecol.com\/embed2\/1396-2-3"},
              {"ID":"dyn:episode:58258:superflix","contentid":58258,"type":1,"url":"https:\/\/superflixapi.boats\/serie\/1396\/2\/3#noEpList"},
              {"ID":"dyn:episode:58258:vidsrc","contentid":58258,"type":2,"url":"https:\/\/vidsrc.sh\/embed\/tv\/1396\/2\/3?ds_lang=pt"}
            ]}}""",
        )
        assertEquals(3, options.size)
        assertEquals("https://vaiquecol.com/embed2/1396-2-3", options[0].url)
        assertTrue(options[0].isDubbed)
        assertFalse(options[2].isDubbed)
        assertTrue(PlenofluSeriesParser.parseOptionsJson("{}").isEmpty())
    }

    @Test
    fun `FirePlayer hash comes from the unpacked call, not the video file id in the dictionary`() {
        // Formato real do vaiquecol (dez/2026): o dicionário traz o ID do arquivo antes do hash do player.
        val fileId = "5fcb2624c06b6f8ee2b97804fe2f1d7d"
        val realHash = "331456f017370d9aa0750cc86bb8ceb3"
        val html = "<script>eval(function(p,a,c,k,e,d){e=function(c){return c};return p}" +
            "('3(\"2\",{\"4\":\"1/1.jpg\"})',62,5,'|$fileId|$realHash|FirePlayer|thumb'.split('|'),0,{}))</script>"
        assertEquals(realHash, RedeCanaisParser.extractFirePlayerHash(html))
        assertEquals(listOf(realHash, fileId), RedeCanaisParser.extractFirePlayerHashes(html))

        // Em base 62, "a" = 10 e "b" = 11.
        val dict = List(10) { "" } + listOf("FirePlayer", "x")
        assertEquals("FirePlayer(\"x\")", RedeCanaisParser.unpackDeanEdwards("a(\"b\")", 62, dict))
        assertNull(RedeCanaisParser.unpackDeanEdwards("0", 99, listOf("x")))
        assertTrue(RedeCanaisParser.extractFirePlayerHashes("<html>sem player</html>").isEmpty())
    }

    @Test
    fun `Dead public HiFi host is no longer a default`() {
        assertTrue(HifiMusicHelper.DEFAULT_PUBLIC_HIFI_HOSTS.none { it.contains("monochrome") })
    }
}
