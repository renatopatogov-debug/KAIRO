package com.kairo.app

import com.kairo.app.core.MediaSessionCoordinator
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MusicTrack
import com.kairo.app.providers.KakaMangaHelper
import com.kairo.app.providers.SfhdParser
import com.kairo.app.providers.TitleMatcher
import com.kairo.app.providers.YouTubeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KairoCoreAndParsersTest {

    @Test
    fun `MediaSessionCoordinator enforces audio exclusivity when video starts`() {
        val coord = MediaSessionCoordinator()
        val tracks = listOf(
            MusicTrack("1", "Desligado", "Yago Oproprio"),
            MusicTrack("2", "Planos", "BK"),
        )
        coord.setQueueAndPlay(tracks, 0)
        assertTrue(coord.state.isPlaying)
        assertEquals("Desligado", coord.state.currentTrack?.title)

        // Starting a video pauses music and flags pausedByVideo
        coord.acquireVideoFocus("Fool Night Ep 8", "ANIME")
        assertFalse(coord.state.isPlaying)
        assertTrue(coord.state.pausedByVideo)
        assertEquals("Desligado", coord.state.currentTrack?.title)

        // Closing video keeps music ready to resume with 1 tap
        coord.releaseVideoFocus()
        assertFalse(coord.state.isPlaying)
        assertNull(coord.state.activeVideoTitle)
        coord.togglePlayPause()
        assertTrue(coord.state.isPlaying)
        assertFalse(coord.state.pausedByVideo)

        // Next and prev wrap around
        coord.nextTrack()
        assertEquals("Planos", coord.state.currentTrack?.title)
        coord.nextTrack()
        assertEquals("Desligado", coord.state.currentTrack?.title)
        coord.prevTrack()
        assertEquals("Planos", coord.state.currentTrack?.title)
    }

    @Test
    fun `OfflineTabPolicy dims empty tabs and redirects empty active tab to HOME`() {
        val counts = OfflineTabPolicy.tabCounts(
            offlineYoutubeCount = 0,
            offlineAnimeCount = 0,
            offlineMangaCount = 2,
            offlineMusicCount = 1,
        )
        assertTrue(OfflineTabPolicy.isTabDimmed(true, KairoTab.ANIMES, counts))
        assertFalse(OfflineTabPolicy.isTabDimmed(true, KairoTab.MANGAS, counts))
        assertFalse(OfflineTabPolicy.isTabDimmed(true, KairoTab.HOME, counts))
        assertFalse(OfflineTabPolicy.isTabDimmed(false, KairoTab.ANIMES, counts))

        assertEquals(KairoTab.HOME, OfflineTabPolicy.redirectTabIfEmpty(true, KairoTab.YOUTUBE, counts))
        assertEquals(KairoTab.MANGAS, OfflineTabPolicy.redirectTabIfEmpty(true, KairoTab.MANGAS, counts))
    }

    @Test
    fun `SfhdParser quotes 15+ digit IDs and converts ASS to WebVTT`() {
        val raw = """{"id": 4321896233282591, "episode_number": 12}"""
        val sanitized = SfhdParser.quoteLargeIds(raw)
        assertTrue(sanitized.contains("\"id\":\"4321896233282591\""))
        assertTrue(sanitized.contains("\"episode_number\": 12"))

        val ass = """
            [Script Info]
            Title: Test
            [Events]
            Dialogue: 0,0:01:02.50,0:01:05.00,Default,,0,0,0,,{\i1}Olá\NMundo
        """.trimIndent()
        val vtt = SfhdParser.assToVtt(ass)
        assertNotNull(vtt)
        assertTrue(vtt!!.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:01:02.500 --> 00:01:05.000"))
        assertTrue(vtt.contains("Olá\nMundo"))
        assertFalse(vtt.contains("\\i1"))
    }

    @Test
    fun `TitleMatcher normalizes accented titles and scores Tomato candidates`() {
        assertEquals(1.0, TitleMatcher.similarity("Frieren: Beyond Journey's End", "Frieren Beyond Journeys End"), 0.01)
        assertTrue(TitleMatcher.similarity("Dungeon Meshi", "Attack on Titan") < 0.35)
        assertEquals(100, TitleMatcher.tomatoScore("Dungeon Meshi", "Dungeon Meshi (Dublado) [PT-BR]"))
        assertEquals("Linha 1\nLinha 2", TitleMatcher.cleanDescription("Linha 1<br/><b>Linha 2</b>"))
    }

    @Test
    fun `KakaMangaHelper slugifies and sorts deduplicated pages`() {
        assertEquals("sousou-no-frieren", KakaMangaHelper.slugifyTitle("Sousou no Frieren!"))
        val parsed = KakaMangaHelper.parseKakaChapterId("kaka__blame__log-34")
        assertEquals("blame" to "log-34", parsed)

        val html = """
            <img src="https://imgs-1.2xstorage.com/blame/34/10.webp">
            <img src="https://img-r1.2xstorage.com/blame/34/2.webp">
            <img src="https://img-r1.2xstorage.com/blame/34/10.webp">
            <img src="https://img-r1.2xstorage.com/blame/34/1.webp">
        """.trimIndent()
        val pages = KakaMangaHelper.extractPagesFromHtml(html)
        assertEquals(
            listOf(
                "https://img-r1.2xstorage.com/blame/34/1.webp",
                "https://img-r1.2xstorage.com/blame/34/2.webp",
                "https://img-r1.2xstorage.com/blame/34/10.webp",
            ),
            pages,
        )
    }

    @Test
    fun `YouTubeParser extracts IDs and parses Atom XML feed`() {
        assertEquals("dQw4w9WgXcQ", YouTubeParser.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=12"))
        assertEquals("dQw4w9WgXcQ", YouTubeParser.extractVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeParser.extractVideoId("https://youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("UC_x5XG1OV2P6uZZ5FSM9Ttw", YouTubeParser.extractChannelId("https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw"))

        val xml = """
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015">
              <yt:channelId>UC1234567890123456789012</yt:channelId>
              <author><name>Design Archive</name></author>
              <entry>
                <yt:videoId>abcDEF12345</yt:videoId>
                <title>Teenage Engineering &amp; UI</title>
                <published>2026-11-28T10:00:00+00:00</published>
                <author><name>Design Archive</name></author>
              </entry>
            </feed>
        """.trimIndent()
        val (chName, videos) = YouTubeParser.parseChannelAtomXml(xml)
        assertEquals("Design Archive", chName)
        assertEquals(1, videos.size)
        assertEquals("abcDEF12345", videos[0].videoId)
        assertEquals("Teenage Engineering & UI", videos[0].title)
        assertEquals("https://i.ytimg.com/vi/abcDEF12345/hqdefault.jpg", videos[0].thumbnailUrl)
        assertEquals("2026-11-28", videos[0].publishedText)
    }
}
