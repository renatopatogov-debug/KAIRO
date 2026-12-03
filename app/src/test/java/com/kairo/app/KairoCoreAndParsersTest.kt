package com.kairo.app

import com.kairo.app.core.AudioRepeatMode
import com.kairo.app.core.KairoDnsPolicy
import com.kairo.app.core.KairoJson
import com.kairo.app.core.MediaSessionCoordinator
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.core.SapisidAuth
import com.kairo.app.core.YoutubeChunkRangePlanner
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MusicTrack
import com.kairo.app.providers.AnimeEpisodeNumbering
import com.kairo.app.providers.KakaMangaHelper
import com.kairo.app.providers.LrcParser
import com.kairo.app.providers.MusicPlaylistParser
import com.kairo.app.providers.PodcastParser
import com.kairo.app.providers.SfhdParser
import com.kairo.app.providers.TitleMatcher
import com.kairo.app.providers.YouTubeParser
import com.kairo.app.providers.YouTubeProvider
import kotlinx.serialization.json.jsonObject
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
        assertTrue(OfflineTabPolicy.isTabDimmed(true, KairoTab.YOUTUBE, counts))
        assertFalse(OfflineTabPolicy.isTabDimmed(true, KairoTab.OTAKU, counts))
        assertFalse(OfflineTabPolicy.isTabDimmed(true, KairoTab.HOME, counts))
        assertFalse(OfflineTabPolicy.isTabDimmed(false, KairoTab.YOUTUBE, counts))

        assertEquals(KairoTab.HOME, OfflineTabPolicy.redirectTabIfEmpty(true, KairoTab.YOUTUBE, counts))
        assertEquals(KairoTab.OTAKU, OfflineTabPolicy.redirectTabIfEmpty(true, KairoTab.OTAKU, counts))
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

    @Test
    fun `KairoDnsPolicy isolates DoH strictly to MangaDex and keeps YouTube and Animes direct`() {
        // MangaDex uses DoH when enabled
        assertTrue(KairoDnsPolicy.shouldUseDoh("api.mangadex.org", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("uploads.mangadex.org", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("cmdxd98sb0x3yprd.mangadex.network", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("api.mangadex.org", dohEnabled = false))

        // YouTube / Music / googlevideo MUST ALWAYS be direct
        assertTrue(KairoDnsPolicy.isStrictDirectHost("music.youtube.com"))
        assertTrue(KairoDnsPolicy.isStrictDirectHost("youtubei.googleapis.com"))
        assertTrue(KairoDnsPolicy.isStrictDirectHost("rr2---sn-4g5ednsz.googlevideo.com"))
        assertFalse(KairoDnsPolicy.shouldUseDoh("music.youtube.com", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("youtubei.googleapis.com", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("rr2---sn-4g5ednsz.googlevideo.com", dohEnabled = true))

        // Non-blocked anime/manga APIs use system DNS directly (no DoH overhead)
        assertFalse(KairoDnsPolicy.shouldUseDoh("api.otakulogia.com", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("animesfhd.net", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("www.kakamanga.com", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("img-r1.2xstorage.com", dohEnabled = true))
    }

    @Test
    fun `LrcParser parses synced timestamps and resolves active line index`() {
        val lrc = """
            [00:18.50] O tempo passa devagar
            [00:38.00] Sem notificacao
            [01:02.25] So o grave batendo limpo
        """.trimIndent()
        val lines = LrcParser.parseSyncedLrc(lrc)
        assertEquals(3, lines.size)
        assertEquals(18_500L, lines[0].timeMs)
        assertEquals(62_250L, lines[2].timeMs)
        assertEquals(0, LrcParser.activeLineIndex(lines, 20_000L))
        assertEquals(1, LrcParser.activeLineIndex(lines, 40_000L))
        assertEquals(2, LrcParser.activeLineIndex(lines, 90_000L))
    }

    @Test
    fun `MediaSessionCoordinator handles repeat shuffle sleep timer and queue jump`() {
        val coord = MediaSessionCoordinator()
        val tracks = listOf(
            MusicTrack("1", "Track 1", "A"),
            MusicTrack("2", "Track 2", "B"),
            MusicTrack("3", "Track 3", "C"),
        )
        coord.setQueueAndPlay(tracks, 0)
        coord.selectQueueIndex(2)
        assertEquals("3", coord.state.currentTrack?.id)

        coord.toggleShuffle()
        assertTrue(coord.state.shuffleEnabled)
        coord.nextTrack { 0 }
        assertEquals("1", coord.state.currentTrack?.id)

        assertEquals(AudioRepeatMode.OFF, coord.state.repeatMode)
        coord.cycleRepeatMode()
        assertEquals(AudioRepeatMode.ALL, coord.state.repeatMode)
        coord.cycleRepeatMode()
        assertEquals(AudioRepeatMode.ONE, coord.state.repeatMode)
        coord.cycleRepeatMode()
        assertEquals(AudioRepeatMode.OFF, coord.state.repeatMode)

        coord.setSleepTimer(15, 1000L)
        assertEquals(15, coord.state.sleepTimerMinutes)
        assertEquals(901_000L, coord.state.sleepTimerEndsAtMs)
    }

    @Test
    fun `SapisidAuth extracts SAPISID and computes deterministic SAPISIDHASH header`() {
        val cookie = "SID=abc; SAPISID=test_sapisid_value/123; HSID=xyz"
        assertTrue(SapisidAuth.hasValidGoogleSession(cookie))
        assertEquals("test_sapisid_value/123", SapisidAuth.extractSapisid(cookie))

        val headers = SapisidAuth.buildAuthHeaders(cookie, "https://music.youtube.com", epochSeconds = 1700000000L)
        assertEquals(cookie, headers["Cookie"])
        assertEquals("https://music.youtube.com", headers["X-Origin"])
        val auth = headers["Authorization"].orEmpty()
        assertTrue(auth.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals("SAPISIDHASH 1700000000_".length + 40, auth.length)

        assertFalse(SapisidAuth.hasValidGoogleSession("PREF=tz=America.Sao_Paulo"))
    }

    @Test
    fun `MusicPlaylistParser extracts browseId from YT Music URLs and raw IDs`() {
        assertEquals(
            "VLPL1234567890abcdef",
            MusicPlaylistParser.extractPlaylistBrowseId("https://music.youtube.com/playlist?list=PL1234567890abcdef"),
        )
        assertEquals(
            "VLOLAK5uy_abc123",
            MusicPlaylistParser.extractPlaylistBrowseId("https://www.youtube.com/playlist?list=OLAK5uy_abc123&si=xyz"),
        )
        assertEquals(
            "VLLM",
            MusicPlaylistParser.extractPlaylistBrowseId("VLLM"),
        )
        assertNull(MusicPlaylistParser.extractPlaylistBrowseId("https://example.com/not-a-playlist"))
    }

    @Test
    fun `YoutubeChunkRangePlanner chunks videoplayback URLs and resolves client User-Agent`() {
        val adaptiveUrl = "https://rr2.googlevideo.com/videoplayback?expire=1&c=VISIONOS&clen=4779174&itag=251"
        val hlsUrl = "https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/1/file/index.m3u8"
        assertTrue(YoutubeChunkRangePlanner.shouldChunkVideoPlayback(adaptiveUrl))
        assertFalse(YoutubeChunkRangePlanner.shouldChunkVideoPlayback(hlsUrl))
        assertFalse(YoutubeChunkRangePlanner.shouldChunkVideoPlayback("$adaptiveUrl&range=0-100"))

        assertEquals(4_779_174L, YoutubeChunkRangePlanner.extractClen(adaptiveUrl))
        assertEquals(4_779_174L, YoutubeChunkRangePlanner.parseContentRangeTotal("bytes 0-524287/4779174"))
        assertEquals(524_287L, YoutubeChunkRangePlanner.computeChunkEnd(0L, -1L, 4_779_174L))
        assertEquals(4_779_173L, YoutubeChunkRangePlanner.computeChunkEnd(4_700_000L, -1L, 4_779_174L))

        val chunkUrl = YoutubeChunkRangePlanner.buildChunkUrl(adaptiveUrl, 0L, 524_287L, 3)
        assertTrue(chunkUrl.contains("&range=0-524287"))
        assertTrue(chunkUrl.contains("&rn=3"))

        assertEquals(
            YouTubeProvider.VISIONOS_USER_AGENT,
            YoutubeChunkRangePlanner.resolveUserAgentForUrl(adaptiveUrl),
        )
        assertEquals(
            YouTubeProvider.ANDROID_USER_AGENT,
            YoutubeChunkRangePlanner.resolveUserAgentForUrl("https://rr2.googlevideo.com/videoplayback?c=ANDROID&itag=18"),
        )
    }

    @Test
    fun `AnimeEpisodeNumbering recovers true episode numbers when Otakulogia repeats total count`() {
        // Otakulogia often puts total season episode count (12) on every row
        assertEquals(1, AnimeEpisodeNumbering.extractEpisodeNumber("T01 EP. 01 - April 1X", 12, 1, allRawSame = true))
        assertEquals(12, AnimeEpisodeNumbering.extractEpisodeNumber("T01 EP. 12 - Final", 12, 12, allRawSame = true))
        assertEquals(41, AnimeEpisodeNumbering.extractEpisodeNumber("T02 EP. 41 - Deus", 10, 1, allRawSame = true))
        assertEquals(4, AnimeEpisodeNumbering.extractEpisodeNumber("Episódio 4", 50, 4, allRawSame = true))
        assertEquals(3, AnimeEpisodeNumbering.extractEpisodeNumber("Prólogo Especial", 50, 3, allRawSame = true))

        val sorted = AnimeEpisodeNumbering.sortSeasons(
            listOf(
                AnimeSeason("s5", 1134, "Temporada 05 | Legendado", "LEG"),
                AnimeSeason("s1d", 2574, "Temporada 01 | Dublado", "DUB"),
                AnimeSeason("s1l", 2573, "Temporada 01 | Legendado", "LEG"),
                AnimeSeason("ova", 9000, "Especiais - OVAs | Legendado", "LEG"),
            ),
        )
        assertEquals(listOf("s1l", "s1d", "s5", "ova"), sorted.map { it.id })
    }

    @Test
    fun `MediaSessionCoordinator setPlayingState keeps explicit play state synced`() {
        val coord = MediaSessionCoordinator()
        coord.setQueueAndPlay(listOf(MusicTrack("vid12345678", "Ep 1", "Podcast")), 0)
        assertTrue(coord.state.isPlaying)

        // Calling setPlayingState(true) twice keeps it true instead of flipping back to false
        coord.setPlayingState(true)
        assertTrue(coord.state.isPlaying)

        coord.setPlayingState(false)
        assertFalse(coord.state.isPlaying)
        coord.setPlayingState(false)
        assertFalse(coord.state.isPlaying)
    }

    @Test
    fun `PodcastParser parses shows and episodes from YT Music JSON`() {
        val raw = """
            {
              "contents": {
                "twoRow": {
                  "musicTwoRowItemRenderer": {
                    "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPPL12345"}},
                    "title": {"runs": [{"text": "PodDev BR"}]},
                    "subtitle": {"runs": [{"text": "Tech Talks"}]},
                    "thumbnailRenderer": {
                      "musicThumbnailRenderer": {
                        "thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/abc=w120-h120-rj"}]}
                      }
                    }
                  }
                },
                "epRow": {
                  "musicMultiRowListItemRenderer": {
                    "onTap": {"watchEndpoint": {"videoId": "epVid123456"}},
                    "title": {"runs": [{"text": "Kotlin no Android"}]},
                    "secondTitle": {"runs": [{"text": "PodDev BR", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPPL12345"}}}]},
                    "subtitle": {"runs": [{"text": "há 2 dias"}]},
                    "playbackProgress": {"musicPlaybackProgressRenderer": {"durationText": {"runs": [{"text": "• 42 min"}]}}}
                  }
                }
              }
            }
        """.trimIndent()
        val obj = KairoJson.parseToJsonElement(raw).jsonObject
        val shows = PodcastParser.showsIn(obj)
        assertEquals(1, shows.size)
        assertEquals("MPSPPL12345", shows[0].browseId)
        assertEquals("PodDev BR", shows[0].title)
        assertEquals("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", shows[0].thumbnailUrl)

        val eps = PodcastParser.episodesIn(obj)
        assertEquals(1, eps.size)
        assertEquals("epVid123456", eps[0].videoId)
        assertEquals("42 min", eps[0].durationText)
        assertEquals("podcast", eps[0].toMusicTrack().source)
    }
}
