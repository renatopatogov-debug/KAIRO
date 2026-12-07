package com.kairo.app

import com.kairo.app.providers.AnimeFireHelper
import com.kairo.app.providers.AnimesTvsHelper
import com.kairo.app.providers.HifiMusicHelper
import com.kairo.app.providers.WpMangaHelper
import com.kairo.app.providers.YouTubeParser
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Testes de contrato HTTP com MockWebServer validando o ciclo completo
 * Requisição HTTP (headers/rotas/status) -> Parsing dos adapters do KAIRO.
 */
class ProviderContractTests {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        client = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun getString(path: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val rb = Request.Builder().url(server.url(path)).get()
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { res ->
            return res.code to res.body?.string().orEmpty()
        }
    }

    @Test
    fun animesTvsAndAnimeFire_contractFixtures_parseOverHttp() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""[{"id":7,"titulo":"Frieren","imagem":"https://cdn.animestvs.org/7.jpg","ano":2023}]"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"af_12","titles":{"BR":"Frieren","EN":"Frieren: Beyond Journey's End"},"audio":"Legendado"}]}"""),
        )

        val (atvsCode, atvsBody) = getString("/animes-legendados")
        assertEquals(200, atvsCode)
        val atvsItems = AnimesTvsHelper.parseCatalog(atvsBody, "legendados")
        assertEquals(1, atvsItems.size)
        assertEquals("atvs_legendados_frieren", atvsItems[0].id)

        val (afCode, afBody) = getString("/animes/pesquisar?q=Frieren")
        assertEquals(200, afCode)
        val afItems = AnimeFireHelper.parseSearch(afBody)
        assertEquals(1, afItems.size)
        assertEquals("af_af_12", afItems[0].id)
        assertEquals("LEG", afItems[0].audioMix)

        assertEquals("/animes-legendados", server.takeRequest().path)
        assertEquals("/animes/pesquisar?q=Frieren", server.takeRequest().path)
    }

    @Test
    fun wpManga_contractFixture_parsesSearchChaptersAndPagesOverHttp() {
        val site = WpMangaHelper.siteBySource("mangalivre")!!
        server.enqueue(
            MockResponse().setBody(
                """[{"slug":"solo-leveling","title":{"rendered":"Solo Leveling &#8211; PT"},"content":{"rendered":"<p>Sinopse</p>"},"_embedded":{"wp:featuredmedia":[{"source_url":"https://mangalivre.blog/cover.webp"}]}}]""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                <a href="https://mangalivre.blog/capitulo/solo-leveling-capitulo-1/">Iniciar Leitura</a>
                <a href="https://mangalivre.blog/capitulo/solo-leveling-capitulo-2/">Capítulo 2: Despertar</a>
                <a href="https://mangalivre.blog/capitulo/solo-leveling-capitulo-2/">Ler</a>
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                <div class="chapter-content">
                  <img src="https://cdn.example/page-1.webp" />
                  <img data-src="/uploads/page-2.jpg" />
                </div>
                """.trimIndent(),
            ),
        )

        val (_, searchJson) = getString("/wp-json/wp/v2/manga?search=solo&_embed=1")
        val items = WpMangaHelper.parseSearchJson(searchJson, site)
        assertEquals(1, items.size)
        assertEquals("wpmg_item__mlblog__solo-leveling", items[0].id)

        val (_, detailHtml) = getString("/manga/solo-leveling/", mapOf("Referer" to site.baseUrl))
        val chapters = WpMangaHelper.parseChaptersFromHtml(detailHtml, site)
        assertEquals(2, chapters.size)
        assertEquals("2", chapters[0].number)
        assertEquals("Despertar", chapters[0].title)

        val (_, readerHtml) = getString("/capitulo/solo-leveling-capitulo-2/")
        val pages = WpMangaHelper.extractPagesFromHtml(readerHtml, site.baseUrl)
        assertEquals(
            listOf("https://cdn.example/page-1.webp", "https://mangalivre.blog/uploads/page-2.jpg"),
            pages,
        )

        server.takeRequest()
        val detailReq = server.takeRequest()
        assertEquals(site.baseUrl, detailReq.getHeader("Referer"))
    }

    @Test
    fun youtubeAtomAndHifiRest_contractFixtures_workOverHttpAndSurfaceErrors() {
        val atomXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed>
              <title>Kairo Tech</title>
              <yt:channelId>UCtest123</yt:channelId>
              <entry>
                <yt:videoId>dQw4w9WgXcQ</yt:videoId>
                <title>Review Android &amp; Compose</title>
                <published>2026-12-01T10:00:00+00:00</published>
              </entry>
            </feed>
        """.trimIndent()
        server.enqueue(MockResponse().setBody(atomXml))
        server.enqueue(
            MockResponse().setBody(
                """{"tracks":[{"id":"99","title":"HiFi Track","artistNames":["Band"],"playable":true}]}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(503).setBody("Service Unavailable"))

        val (_, xmlBody) = getString("/feeds/videos.xml?channel_id=UCtest123")
        val (chanName, videos) = YouTubeParser.parseChannelAtomXml(xmlBody, "UCtest123")
        assertEquals("Kairo Tech", chanName)
        assertEquals(1, videos.size)
        assertEquals("Review Android & Compose", videos[0].title)

        val (_, hifiBody) = getString("/search/tracks?q=Band&limit=6")
        val tracks = HifiMusicHelper.parseHifiRestSongs(hifiBody)
        assertEquals(1, tracks.size)
        assertEquals("HiFi Track", tracks[0].title)

        val (errCode, errBody) = getString("/broken")
        assertEquals(503, errCode)
        assertFalse(errBody.isEmpty())
        assertTrue(HifiMusicHelper.buildSearchUrls("https://tracks.monochrome.st", "Band").first().contains("/search/tracks"))
    }
}
