package com.kairo.app

import com.kairo.app.model.CineItem
import com.kairo.app.providers.PlutoTvSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlutoTvSourceTest {

    private val movieId = "6aac16f1e92f4736339b3d85"
    private val seriesId = "6af6fb0000000000000000aa"
    private val epId = "6af70708279ae4d93c85b4e2"

    @Test
    fun parsesBootSession() {
        val raw = """{"sessionToken":"abc.def.ghi","refreshInSec":28800,
            "servers":{"stitcher":"https://cfd-v4-service-channel-stitcher-use1-1.prd.pluto.tv/"},
            "stitcherParams":"appName=web&country=BR"}"""
        val s = PlutoTvSource.parseBoot(raw, nowMs = 1_000L)
        assertNotNull(s)
        assertEquals("https://cfd-v4-service-channel-stitcher-use1-1.prd.pluto.tv", s!!.stitcherBase)
        assertEquals(1_000L + 28_800_000L * 3 / 4, s.expiresAtMs)
        val url = PlutoTvSource.streamUrl(s, movieId)
        assertTrue(url.startsWith("https://cfd-v4-service-channel-stitcher-use1-1.prd.pluto.tv/v2/stitch/hls/episode/$movieId/master.m3u8?appName=web"))
        assertTrue(url.endsWith("&jwt=abc.def.ghi&masterJWTPassthrough=true"))
    }

    @Test
    fun rejectsBootWithoutTokenOrHttps() {
        assertNull(PlutoTvSource.parseBoot("""{"servers":{"stitcher":"https://x"},"stitcherParams":"a=1"}"""))
        assertNull(PlutoTvSource.parseBoot("""{"sessionToken":"t","servers":{"stitcher":"http://x"},"stitcherParams":"a=1"}"""))
        assertNull(PlutoTvSource.parseBoot("not json"))
    }

    @Test
    fun parsesShelvesInterleavedAndSkipsUnknownTypes() {
        val raw = """{"categories":[
            {"name":"Ação","items":[
              {"_id":"$movieId","name":"Aniquilação","type":"movie","duration":8100000,"genre":"Sci-Fi",
               "covers":[{"aspectRatio":"16:9","url":"https://images.pluto.tv/wide.jpg"},{"aspectRatio":"347:500","url":"https://images.pluto.tv/poster.jpg"}]},
              {"_id":"bad","name":"Sem id","type":"movie"}]},
            {"name":"Séries","items":[
              {"_id":"$seriesId","name":"Todo Mundo Odeia o Chris","type":"series"},
              {"_id":"6af6fb0000000000000000bb","name":"Canal","type":"channel"}]}
        ]}"""
        val items = PlutoTvSource.parseCategoriesItems(raw)
        assertEquals(listOf("Aniquilação", "Todo Mundo Odeia o Chris"), items.map { it.title })
        val movie = items[0]
        assertEquals("pl_$movieId", movie.id)
        assertTrue(movie.isMovie)
        assertEquals(135, movie.runtimeMinutes)
        assertEquals("https://images.pluto.tv/poster.jpg", movie.posterUrl)
        assertFalse(items[1].isMovie)
        assertTrue(PlutoTvSource.isPlutoPage(items[1].pageUrl))
    }

    @Test
    fun searchKeepsOnlyMoviesAndSeries() {
        val raw = """{"data":[{"id":"$seriesId","type":"series"},{"id":"6adb6e0000000000000000cc","type":"channel"},
            {"id":"$movieId","type":"movie"},{"id":"$movieId","type":"movie"}]}"""
        assertEquals(listOf(seriesId, movieId), PlutoTvSource.parseSearchIds(raw))
    }

    @Test
    fun movieDetailPlaysTheMovieItself() {
        val item = CineItem(id = "pl_$movieId", title = "Aniquilação", pageUrl = PlutoTvSource.moviePage(movieId), isMovie = true)
        val detail = PlutoTvSource.movieDetail(item)!!
        assertEquals(1, detail.episodes.size)
        val ref = PlutoTvSource.pageRef(detail.episodes[0].pageUrl)!!
        assertTrue(ref.isMovie)
        assertEquals(movieId, ref.contentId)
    }

    @Test
    fun seriesDetailBuildsEpisodePages() {
        val item = CineItem(id = "pl_$seriesId", title = "Chris", pageUrl = PlutoTvSource.seriesPage(seriesId))
        val raw = """{"name":"Todo Mundo Odeia o Chris","description":"Sitcom.","seasons":[
            {"number":2,"episodes":[{"_id":"6af70708279ae4d93c85b4f0","name":"Ep 1","number":1,"season":2}]},
            {"number":1,"episodes":[{"_id":"$epId","name":"Todo Mundo Odeia o Piloto","number":1,"season":1},
                                    {"_id":"zzz","number":2}]}]}"""
        val detail = PlutoTvSource.parseSeriesDetail(raw, item)!!
        assertEquals(listOf(1 to 1, 2 to 1), detail.episodes.map { it.seasonNumber to it.number })
        assertEquals(listOf(1, 2), detail.seasons.map { it.number })
        assertEquals("Todo Mundo Odeia o Chris", detail.item.title)
        val ref = PlutoTvSource.pageRef(detail.episodes[0].pageUrl)!!
        assertFalse(ref.isMovie)
        assertEquals(seriesId, ref.contentId)
        assertEquals(epId, ref.episodeId)
    }

    @Test
    fun ignoresNonPlutoPages() {
        assertNull(PlutoTvSource.pageRef("https://www.imdb.com/title/tt0816692/"))
        assertFalse(PlutoTvSource.isPlutoItem("cm_tt0816692"))
    }
}
