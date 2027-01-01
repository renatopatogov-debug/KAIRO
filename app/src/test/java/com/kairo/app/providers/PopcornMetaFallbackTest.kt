package com.kairo.app.providers

import com.kairo.app.core.KairoDnsPolicy
import com.kairo.app.model.CineDetailData
import com.kairo.app.model.CineEpisode
import com.kairo.app.model.CineItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PopcornMetaFallbackTest {

    @After
    fun tearDown() {
        PopcornMetaFallback.resetPreferredMirror()
    }

    @Test
    fun `parses Gravity Falls show payload with locale pt and upgrades TMDB images to HTTPS`() {
        val raw = """
            {
              "_id": "tt1865718",
              "imdb_id": "tt1865718",
              "tmdb_id": 40075,
              "title": "Gravity Falls",
              "year": "2012",
              "runtime": "22",
              "images": {
                "poster": "http://image.tmdb.org/t/p/w500/my3IKg5kSCn1Swf07hewcZKJS3K.jpg",
                "fanart": "http://image.tmdb.org/t/p/w500/lhg7eA6CTOCL10QNVdKiyxkgPsL.jpg"
              },
              "rating": {"percentage": 86, "votes": 9970},
              "locale": {
                "title": "Gravity Falls: Um Verão de Mistérios",
                "synopsis": "Os gêmeos Dipper e Mabel ficam desapontados ao ter que passar o verão com seu tio-avô.",
                "poster": "http://image.tmdb.org/t/p/w500/1ZHc3N5f6vtcda57VVobvKwCzAG.jpg",
                "fanart": "http://image.tmdb.org/t/p/w500/gIfsi9LzjmQn3VVkRDyVNwVD66Y.jpg"
              },
              "synopsis": "Twin brother and sister Dipper and Mabel Pines are in for an unexpected adventure.",
              "genres": ["action & adventure", "animation", "comedy", "mystery"]
            }
        """.trimIndent()

        val meta = PopcornMetaFallback.parseDetailMetadata(raw)
        assertNotNull(meta)
        meta!!
        assertEquals("tt1865718", meta.imdbId)
        assertEquals(40075, meta.tmdbId)
        assertEquals("Gravity Falls: Um Verão de Mistérios", meta.titlePt)
        assertEquals("Gravity Falls", meta.originalTitle)
        assertTrue(meta.synopsisPt!!.startsWith("Os gêmeos Dipper e Mabel"))
        assertEquals("https://image.tmdb.org/t/p/w500/1ZHc3N5f6vtcda57VVobvKwCzAG.jpg", meta.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w500/gIfsi9LzjmQn3VVkRDyVNwVD66Y.jpg", meta.fanartUrl)
        assertEquals(2012, meta.year)
        assertEquals(22, meta.runtimeMinutes)
        assertEquals(8.6, meta.rating!!, 0.001)
        assertEquals(listOf("Ação e aventura", "Animação", "Comédia", "Mistério"), meta.genres)
    }

    @Test
    fun `parses movie payload with trailer and builds fallback detail when Cinemeta fails`() {
        val raw = """
            {
              "_id": "tt0133093",
              "imdb_id": "tt0133093",
              "tmdb_id": 603,
              "title": "The Matrix",
              "year": "1999",
              "runtime": "136",
              "trailer": "http://www.youtube.com/watch?v=d0XTFAMmhrE",
              "genres": ["action", "science fiction"],
              "images": {"poster": "http://image.tmdb.org/t/p/w500/en.jpg"},
              "rating": {"percentage": 82},
              "locale": {
                "title": "Matrix",
                "synopsis": "O jovem programador Thomas Anderson descobre a verdade sobre a realidade.",
                "poster": "http://image.tmdb.org/t/p/w500/pt.jpg"
              }
            }
        """.trimIndent()

        val meta = PopcornMetaFallback.parseDetailMetadata(raw)!!
        assertEquals(603, meta.tmdbId)
        assertEquals("Matrix", meta.titlePt)
        assertEquals("https://www.youtube.com/watch?v=d0XTFAMmhrE", meta.trailerUrl)

        val stub = CineItem(
            id = "cm_tt0133093",
            title = "The Matrix",
            pageUrl = "https://www.imdb.com/title/tt0133093/",
            isMovie = true,
            imdbId = "tt0133093",
        )
        val detail = PopcornMetaFallback.buildMovieDetailFallback(meta, stub)
        assertEquals("Matrix", detail.item.title)
        assertEquals("The Matrix", detail.item.originalTitle)
        assertEquals("https://image.tmdb.org/t/p/w500/pt.jpg", detail.item.posterUrl)
        assertEquals(1, detail.episodes.size)
        assertEquals("cm_tt0133093_play", detail.episodes.single().id)
    }

    @Test
    fun `applyLocalization enriches English Cinemeta detail with PT-BR title and synopsis`() {
        val enItem = CineItem(
            id = "cm_tt1865718",
            title = "Gravity Falls",
            pageUrl = "https://www.imdb.com/title/tt1865718/",
            posterUrl = "https://images.metahub.space/poster/small/tt1865718/img",
            year = 2012,
            isMovie = false,
            synopsis = "English synopsis from Cinemeta.",
            imdbId = "tt1865718",
        )
        val detail = CineDetailData(
            item = enItem,
            episodes = listOf(
                CineEpisode(
                    id = "cm_tt1865718_s1e1",
                    seasonNumber = 1,
                    number = 1,
                    title = "Tourist Trapped",
                    pageUrl = "https://www.imdb.com/title/tt1865718/#s1e1",
                ),
            ),
            isMetadataEnriched = true,
        )
        val meta = PopcornDetailMeta(
            imdbId = "tt1865718",
            tmdbId = 40075,
            titlePt = "Gravity Falls: Um Verão de Mistérios",
            originalTitle = "Gravity Falls",
            synopsisPt = "Sinopse oficial em português do TMDB.",
            posterUrl = "https://image.tmdb.org/t/p/w500/pt.jpg",
        )

        val localized = PopcornMetaFallback.applyLocalization(detail, meta)
        assertEquals("Gravity Falls: Um Verão de Mistérios", localized.item.title)
        assertEquals("Gravity Falls", localized.item.originalTitle)
        assertEquals("Sinopse oficial em português do TMDB.", localized.item.synopsis)
        // Mantém pôster existente do Cinemeta se já houver um válido
        assertEquals("https://images.metahub.space/poster/small/tt1865718/img", localized.item.posterUrl)
        assertEquals(1, localized.episodes.size)
    }

    @Test
    fun `parses Popcorn catalog array into Cinemeta-compatible CineItems`() {
        val raw = """
            [
              {
                "_id": "tt0468569",
                "imdb_id": "tt0468569",
                "tmdb_id": 155,
                "title": "The Dark Knight",
                "year": "2008",
                "synopsis": "Batman raises the stakes in his war on crime.",
                "genres": ["action", "crime"],
                "images": {"poster": "http://image.tmdb.org/t/p/w500/dk.jpg"},
                "rating": {"percentage": 85}
              },
              {
                "_id": "invalid_id",
                "title": "Ignorar"
              }
            ]
        """.trimIndent()

        val items = PopcornMetaFallback.parseCatalogJson(raw, isMovie = true)
        assertEquals(1, items.size)
        assertEquals("cm_tt0468569", items[0].id)
        assertEquals("tt0468569", items[0].imdbId)
        assertEquals("https://www.imdb.com/title/tt0468569/", items[0].pageUrl)
        assertEquals("https://image.tmdb.org/t/p/w500/dk.jpg", items[0].posterUrl)
        assertEquals(8.5, items[0].rating!!, 0.001)
        assertEquals(listOf("Ação", "Crime"), items[0].genres)
        assertTrue(PopcornMetaFallback.parseCatalogJson("not-json", isMovie = true).isEmpty())
    }

    @Test
    fun `mirror pool prioritizes last healthy mirror across all four Popcorn endpoints`() {
        assertEquals(
            listOf("https://fusme.link", "https://jfper.link", "https://uxert.link", "https://yrkde.link"),
            PopcornMetaFallback.orderedMirrors(),
        )
        PopcornMetaFallback.markHealthy("https://uxert.link")
        assertEquals("https://uxert.link", PopcornMetaFallback.orderedMirrors().first())
        assertEquals(4, PopcornMetaFallback.orderedMirrors().distinct().size)

        // Listagens/buscas nunca devem incluir locale=pt (filtraria torrents PT e devolveria vazio)
        assertTrue(PopcornMetaFallback.catalogPathsFor("all").none { it.second.contains("locale=pt") })
        assertTrue(PopcornMetaFallback.searchPaths("matrix").none { it.second.contains("locale=pt") })
        assertTrue(PopcornMetaFallback.detailPath("tt0133093", isMovie = true).endsWith("?locale=pt"))
        assertNull(PopcornMetaFallback.parseDetailMetadata("{}"))
    }

    @Test
    fun `updated mirrors, manga domains, embed gateways, and DoH policy stay aligned`() {
        assertEquals("https://www.redecanais.am", RedeCanaisParser.DEFAULT_BASE_URL)
        assertEquals("https://www.redecanais.am", RedeCanaisParser.MIRROR_BASE_URLS.first())

        val mlSite = WpMangaHelper.siteBySource("mangaler")!!
        assertEquals("mlsite", mlSite.key)
        assertEquals("https://mangaonline.plus", mlSite.baseUrl)

        val gwNames = EmbedGatewayHelper.GATEWAYS.map { it.name }
        assertFalse("myembed.biz morto deve ficar fora", "myembed.biz" in gwNames)
        assertTrue("superflixapi.today" in gwNames)
        assertTrue(KairoDnsPolicy.shouldUseDoh("www.redecanais.am", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("vidsrc.sh", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("superflixapi.today", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("cinesrc.st", dohEnabled = true))
    }
}
