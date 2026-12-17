package com.kairo.app

import com.kairo.app.model.YouTubeVideo
import com.kairo.app.providers.YouTubeMovieMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeMovieMatcherTest {

    private fun v(id: String, title: String, minutes: Int) =
        YouTubeVideo(videoId = id, title = title, channel = "canal", durationSec = minutes * 60L)

    @Test
    fun picksFullMovieAndRejectsSequelTrailerAndShortVideos() {
        val videos = listOf(
            v("seq", "Tropa de elite 2 | Filme completo dublado", 114),
            v("trl", "Tropa de Elite - Trailer oficial", 2),
            v("rev", "Tropa de Elite review completo", 70),
            v("ok", "FILME COMPLETO, TROPA DE ELITE (2007)", 114),
        )
        val pick = YouTubeMovieMatcher.pick(videos, listOf("Tropa de Elite"), 2007, isMovie = true, runtimeMinutes = 115)
        assertEquals("ok", pick?.videoId)
    }

    @Test
    fun rejectsWrongYearAndRuntime() {
        val videos = listOf(
            v("remake", "Sexta-Feira 13 (2009) filme completo dublado", 97),
            v("short", "Sexta Feira 13 - Jason volta ao Crystal Lake - filme completo", 81),
        )
        assertNull(YouTubeMovieMatcher.pick(videos, listOf("Sexta-Feira 13"), 1980, isMovie = true, runtimeMinutes = 95))
    }

    @Test
    fun seriesNeedsMatchingEpisode() {
        val videos = listOf(
            v("e2", "Chaves - Temporada 1 Episódio 2 dublado", 22),
            v("e1", "Chaves S01E01 dublado completo", 22),
        )
        val pick = YouTubeMovieMatcher.pick(videos, listOf("Chaves"), null, isMovie = false, runtimeMinutes = null, season = 1, episode = 1)
        assertEquals("e1", pick?.videoId)
    }

    @Test
    fun cleansRedeCanaisTitlesForQueries() {
        val q = YouTubeMovieMatcher.queries(listOf("Louca Obsessão (Dublado) - 1990 - 1080p"), 1990, true, 1, 1)
        assertEquals(listOf("Louca Obsessão filme completo dublado 1990"), q)
        assertTrue(YouTubeMovieMatcher.looksLikeSequel("tropa de elite 2 filme", "tropa de elite"))
    }
}
