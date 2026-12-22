package com.kairo.app

import com.kairo.app.core.ActiveDownloadItem
import com.kairo.app.core.AudioRepeatMode
import com.kairo.app.core.CineOfflinePolicy
import com.kairo.app.core.DownloadNotificationFormatter
import com.kairo.app.core.DownloadQueuePolicy
import com.kairo.app.core.FavoritePolicy
import com.kairo.app.core.HttpException
import com.kairo.app.core.KairoBehaviorPolicy
import com.kairo.app.core.KairoCleartextPolicy
import com.kairo.app.core.KairoDnsPolicy
import com.kairo.app.core.KairoJson
import com.kairo.app.core.MediaSessionCoordinator
import com.kairo.app.core.OfflineTabPolicy
import com.kairo.app.core.SapisidAuth
import com.kairo.app.core.TomatoAuthHelper
import com.kairo.app.core.TtlMemoryCache
import com.kairo.app.core.YouTubeEjsParser
import com.kairo.app.core.YoutubeChunkRangePlanner
import java.net.Inet4Address
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetAddress
import com.kairo.app.model.AnimeAudioPref
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.AnimeSeason
import com.kairo.app.model.CineItem
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedAnimeEpisode
import com.kairo.app.model.DownloadedCineEpisode
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.KairoBehaviorProfile
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaItem
import com.kairo.app.model.MusicTrack
import com.kairo.app.providers.AnimeCoverHelper
import com.kairo.app.providers.AnimeEpisodeNumbering
import com.kairo.app.providers.AnimeFallbackParsers
import com.kairo.app.providers.DeezerMetaHelper
import com.kairo.app.providers.HifiMusicHelper
import com.kairo.app.providers.JioSaavnHelper
import com.kairo.app.providers.KakaMangaHelper
import com.kairo.app.providers.LrcParser
import com.kairo.app.providers.MusicPlaylistParser
import com.kairo.app.providers.PodcastParser
import com.kairo.app.providers.RedeCanaisParser
import com.kairo.app.providers.SfhdParser
import com.kairo.app.providers.TomatoParser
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
    fun `HifiMusicHelper reads millisecond durations from Monochrome-style search and still matches`() {
        // Formato real de apiv2.monochrome.st/default/search/tracks (duration em ms).
        val raw = """
            {"tracks":[
              {"artistNames":["Luis Fonsi","Daddy Yankee"],"duration":229360,"id":"156920592019402752",
               "isrc":"USUM71607007","playable":true,"title":"Despacito","trackId":"156920592019402752"},
              {"artistNames":["Luis Fonsi"],"duration":228546,"id":"166710136962748416","playable":false,
               "title":"Despacito","trackId":"166710136962748416"}
            ]}
        """.trimIndent()
        val songs = HifiMusicHelper.parseHifiRestSongs(raw)
        assertEquals(1, songs.size)
        assertEquals(229L, songs[0].durationSec)
        val best = HifiMusicHelper.pickBestMatch("Despacito", "Luis Fonsi", songs, targetDurationSec = 229L)
        assertEquals("156920592019402752", best?.id)

        assertEquals(0L, HifiMusicHelper.normalizeDurationSec(-5L))
        assertEquals(245L, HifiMusicHelper.normalizeDurationSec(245L))
        assertEquals(36_000L, HifiMusicHelper.normalizeDurationSec(36_000L))
        assertEquals(60L, HifiMusicHelper.normalizeDurationSec(60_000L))
    }

    @Test
    fun `KairoCleartextPolicy keeps LAN http and upgrades public hosts to https`() {
        assertTrue(KairoCleartextPolicy.isLocalHost("localhost"))
        assertTrue(KairoCleartextPolicy.isLocalHost("127.0.0.1"))
        assertTrue(KairoCleartextPolicy.isLocalHost("192.168.0.20"))
        assertTrue(KairoCleartextPolicy.isLocalHost("10.0.2.2"))
        assertTrue(KairoCleartextPolicy.isLocalHost("172.20.1.5"))
        assertTrue(KairoCleartextPolicy.isLocalHost("nas.local"))
        assertTrue(KairoCleartextPolicy.isLocalHost("[::1]"))
        assertFalse(KairoCleartextPolicy.isLocalHost("172.32.0.1"))
        assertFalse(KairoCleartextPolicy.isLocalHost("8.8.8.8"))
        assertFalse(KairoCleartextPolicy.isLocalHost("example.com"))
        assertFalse(KairoCleartextPolicy.isLocalHost("localhost.evil.com"))

        assertNull(KairoCleartextPolicy.upgradedUrlOrNull("http://192.168.0.20:8000/api/music".toHttpUrl()))
        assertNull(KairoCleartextPolicy.upgradedUrlOrNull("https://example.com/a".toHttpUrl()))
        assertEquals(
            "https://example.com/img.jpg?x=1",
            KairoCleartextPolicy.upgradedUrlOrNull("http://example.com/img.jpg?x=1".toHttpUrl()).toString(),
        )
        assertEquals(
            "https://cdn.example.com:8443/v.mp4",
            KairoCleartextPolicy.upgradedUrlOrNull("http://cdn.example.com:8443/v.mp4".toHttpUrl()).toString(),
        )
    }

    @Test
    fun `KairoDnsPolicy covers ISP-blocked MangaDex and Cine hosts while keeping YouTube direct`() {
        // MangaDex & RedeCanais/Cine use DoH when enabled
        assertTrue(KairoDnsPolicy.shouldUseDoh("api.mangadex.org", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("uploads.mangadex.org", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("cmdxd98sb0x3yprd.mangadex.network", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("www.redecanais.ca", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("www.redecanais.is", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("agenda-cultural-sul.pages.dev", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("plenoflu.com", dohEnabled = true))
        assertTrue(KairoDnsPolicy.shouldUseDoh("vaiquecol.com", dohEnabled = true))
        assertFalse(KairoDnsPolicy.shouldUseDoh("api.mangadex.org", dohEnabled = false))
        assertFalse(KairoDnsPolicy.shouldUseDoh("www.redecanais.ca", dohEnabled = false))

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

    @Test
    fun `KairoTab matches requested 5-tab layout with HOME centered`() {
        assertEquals(
            listOf(KairoTab.OTAKU, KairoTab.CINE, KairoTab.HOME, KairoTab.YOUTUBE, KairoTab.MUSIC),
            KairoTab.entries.toList(),
        )
        val counts = OfflineTabPolicy.tabCounts(0, 0, 1, 0, offlineCineCount = 0)
        assertTrue(OfflineTabPolicy.isTabDimmed(true, KairoTab.CINE, counts))
        assertEquals(KairoTab.HOME, OfflineTabPolicy.redirectTabIfEmpty(true, KairoTab.CINE, counts))
    }

    @Test
    fun `RedeCanaisParser excludes animes accurately and parses cards, episodes, and stream JSON`() {
        assertEquals("https://www.redecanais.ca", RedeCanaisParser.normalizeBaseUrl(""))
        assertEquals("https://redecanais.my", RedeCanaisParser.normalizeBaseUrl("redecanais.my/"))
        assertEquals(
            "https://www.redecanais.ca",
            RedeCanaisParser.extractOrigin("https://www.redecanais.ca/browse-filmes-lancamentos-videos-1-date.html"),
        )
        assertEquals(
            "https://redecanais.my/batman_123.html",
            RedeCanaisParser.rebaseToActiveHost("https://www.redecanais.ca/batman_123.html", "https://redecanais.my"),
        )

        // Exact token match for anime category (36/76), never substring match on 376
        assertTrue(RedeCanaisParser.isAnimeCategory("""var x = {category_str: "53,76,107"};"""))
        assertFalse(RedeCanaisParser.isAnimeCategory("""var x = {category_str: "35,376,369,53"};"""))
        assertFalse(RedeCanaisParser.isAnimeCategory("""var x = {category_str: "11,73"};"""))
        assertTrue(RedeCanaisParser.isAnimeCategory("""<dd><a href="/browse-animes-videos-1-date.html">Animes</a></dd>"""))
        // A <dd> sem link não pode "esticar" até o menu do site (que lista Animes) e marcar a série como anime
        assertFalse(
            RedeCanaisParser.isAnimeCategory(
                """<dl><dd>2017</dd></dl>
                   <nav><a href="/browse-animes-videos-1-date.html">Animes</a></nav>
                   <dl><dd>Temporada 1</dd></dl>""",
            ),
        )

        val searchHtml = """
            <ul>
              <li class="col-xs-6 col-sm-4 col-md-3">
                <a href="/breaking-bad_c54f5da35.html" title="Breaking Bad (Dublado) - 2008 - 1080p">
                  <img src="/tmdb/t/p/w342/bb.jpg" />
                </a>
              </li>
              <li class="col-xs-6 col-sm-4 col-md-3">
                <a href="/batman-o-cavaleiro-das-trevas-1080p_2473c9b74.html" title="Batman: O Cavaleiro das Trevas (Dublado) - 2008 - 1080p">
                  <img data-src="/tmdb/t/p/w342/dk.jpg" />
                </a>
              </li>
            </ul>
        """.trimIndent()
        val cards = RedeCanaisParser.parseCards(searchHtml, RedeCanaisParser.DEFAULT_BASE_URL)
        assertEquals(2, cards.size)
        assertEquals("Breaking Bad", cards[0].title)
        assertEquals("DUB", cards[0].audioLabel)
        assertEquals(2008, cards[0].year)
        assertEquals("1080p", cards[0].quality)
        assertEquals("https://image.tmdb.org/t/p/w342/dk.jpg", cards[1].posterUrl)

        val movieHtml = """
            <html><head>
              <style>#pm-related ul li { color: #fff; }</style>
              <meta property="og:image" content="https://www.redecanais.is/tmdb/t/p/w342/dk.jpg">
            </head>
            <body>
              <script>var pm_video_data = {category_str: "11,73"};</script>
              <script type="application/ld+json">{"description":"Gotham City sem limites."}</script>
              <div class="rc-watch-taxonomy"><dl><dt>Categoria</dt><dd><a href="/browse-amazon-prime-video-videos-1-date.html">Amazon Prime Video</a></dd></dl></div>
              <iframe id="rcPlayer" src="/x/v/abc123XYZ"></iframe>
              <div class="rc-watch-related">
                <ul class="row pm-ul-browse-videos" id="pm-grid">
                  <li class="col-xs-6 col-sm-4 col-md-3">
                    <a class="rc-recommendation-link" href="/coringa-dublado_1111aaaa2.html" title="Batman: O Cavaleiro das Trevas (Dublado) - 2008 - 1080p">
                      <img src="/tmdb/t/p/w342/joker.jpg" alt="Coringa (Dublado) - 2019 - 1080p" />
                    </a>
                    <div class="caption"><h3><a href="/coringa-dublado_1111aaaa2.html" title="Coringa (Dublado) - 2019 - 1080p">Coringa (Dublado) - 2019 - 1080p</a></h3></div>
                  </li>
                </ul>
              </div>
            </body></html>
        """.trimIndent()
        val movieDetail = RedeCanaisParser.parseDetail(movieHtml, RedeCanaisParser.DEFAULT_BASE_URL, cards[1])
        assertTrue(movieDetail.item.isMovie)
        assertFalse(movieDetail.isAnimeTagged)
        assertEquals("Gotham City sem limites.", movieDetail.item.synopsis)
        assertEquals("https://image.tmdb.org/t/p/w342/dk.jpg", movieDetail.item.posterUrl)
        assertEquals(listOf("Amazon Prime Video"), movieDetail.item.platforms)
        assertEquals(1, movieDetail.recommendations.size)
        assertEquals("Coringa", movieDetail.recommendations[0].title)
        assertEquals("https://image.tmdb.org/t/p/w342/joker.jpg", movieDetail.recommendations[0].posterUrl)
        assertEquals(1, movieDetail.episodes.size)
        assertEquals("/x/v/abc123XYZ", RedeCanaisParser.extractIframePath(movieHtml))

        val imdbMeta = RedeCanaisParser.parseImdbSuggestionJson(
            """{"d":[{"id":"tt33071426","l":"The Drama","qid":"movie","s":"Zendaya, Robert Pattinson","y":2026}]}""",
            title = "O Drama",
            year = 2026,
            isMovie = true,
        )
        assertEquals("The Drama", imdbMeta?.originalTitle)
        assertEquals("Zendaya, Robert Pattinson", imdbMeta?.castSummary)
        assertEquals("tt33071426", imdbMeta?.imdbId)

        assertEquals("Offred", RedeCanaisParser.cleanEpisodeTitle("Offred - Assistir Episódio Online"))
        assertEquals("Dia do Parto", RedeCanaisParser.cleanEpisodeTitle("Dia do Parto – Assistir Online Grátis"))
        assertEquals("Nolite Te Bastardes Carborundorum", RedeCanaisParser.cleanEpisodeTitle("Nolite Te Bastardes Carborundorum"))

        val today = java.time.LocalDate.of(2026, 12, 21)
        assertEquals("hoje", com.kairo.app.providers.YouTubeParser.friendlyPublished("2026-12-21", today))
        assertEquals("há 3 dias", com.kairo.app.providers.YouTubeParser.friendlyPublished("2026-12-18", today))
        assertEquals("há 1 mês", com.kairo.app.providers.YouTubeParser.friendlyPublished("2026-11-15", today))
        assertEquals("há 2 anos", com.kairo.app.providers.YouTubeParser.friendlyPublished("2024-12-01", today))
        assertEquals("há 2 dias", com.kairo.app.providers.YouTubeParser.friendlyPublished("há 2 dias", today))

        // Título brasileiro de série: o curta de nome parecido não pode ganhar da série certa
        val aiaJson = """{"d":[
            {"id":"tt5834204","l":"The Handmaid's Tale","qid":"tvSeries","s":"Elisabeth Moss, Yvonne Strahovski","y":2017},
            {"id":"tt34201893","l":"O Conto da Sereia","qid":"short","s":"Hissa de Urkiola","y":2020},
            {"id":"tt10727500","l":"O Conto da Perda","qid":"short","s":"Eduardo Lara, Lis Luciddi","y":2019}]}"""
        assertEquals("tt5834204", RedeCanaisParser.parseImdbSuggestionJson(aiaJson, "O Conto da Aia", 2017, isMovie = false)?.imdbId)
        assertEquals(null, RedeCanaisParser.parseImdbSuggestionJson(aiaJson, "O Conto da Aia", 2017, isMovie = true)?.imdbId)

        val itunesMeta = RedeCanaisParser.parseItunesMovieJson(
            """{"results":[{"trackName":"Coringa","releaseDate":"2019-10-03T07:00:00Z","primaryGenreName":"Drama","artistName":"Todd Phillips","trackTimeMillis":7320000,"longDescription":"Arthur Fleck trabalha como palhaço enquanto enfrenta o isolamento em Gotham City."}]}""",
            title = "Coringa",
            year = 2019,
        )
        assertEquals("Todd Phillips", itunesMeta?.director)
        assertEquals(122, itunesMeta?.runtimeMinutes)
        assertTrue(itunesMeta?.synopsis?.contains("Arthur Fleck") == true)

        val wikiMeta = RedeCanaisParser.parseWikiSummaryJson(
            """{"title":"O Drama","description":"filme de 2026 dirigido por Kristoffer Borgli","extract":"O Drama é um filme americano de romance estrelado por Zendaya e Robert Pattinson."}""",
            title = "O Drama",
            year = 2026,
            originalTitle = "The Drama",
        )
        assertTrue(wikiMeta?.synopsis?.contains("Zendaya") == true)

        val cinemeta = RedeCanaisParser.parseCinemetaJson(
            """{"meta":{"name":"The Drama","imdbRating":"7.6","runtime":"108 min","director":["Kristoffer Borgli"],"cast":["Zendaya","Robert Pattinson"],"genre":["Drama","Romance"],"description":"A couple faces surprises before the wedding."}}""",
        )
        assertEquals(7.6, cinemeta?.rating ?: 0.0, 0.01)
        assertEquals(108, cinemeta?.runtimeMinutes)
        assertEquals("Kristoffer Borgli", cinemeta?.director)
        assertTrue(cinemeta?.castSummary?.contains("Zendaya") == true)

        val seriesHtml = """
            <html><body>
              <script>var pm_video_data = {category_str: "35,53,363"};</script>
              <strong>1&ordf; Temporada</strong><br>
              <strong>Epis&oacute;dio 01 - Piloto - </strong><a href="/breaking-bad-1a-temporada-episodio-1-dublado_65088bb77.html">Assistir</a><br>
              <strong>Epis&oacute;dio 02 - Cat's in the Bag - </strong><a href="/breaking-bad-1a-temporada-episodio-2-legendado_dcf15c589.html">Assistir</a><br>
              <strong>2&ordf; Temporada</strong><br>
              <strong>Epis&oacute;dio 01 - Seven Thirty-Seven - </strong><a href="/breaking-bad-2a-temporada-episodio-1-dublado_aaa111bbb.html">Assistir</a>
            </body></html>
        """.trimIndent()
        val seriesDetail = RedeCanaisParser.parseDetail(
            seriesHtml,
            RedeCanaisParser.DEFAULT_BASE_URL,
            CineItem("rc_c54f5da35", "Breaking Bad", "https://www.redecanais.is/breaking-bad_c54f5da35.html"),
        )
        assertFalse(seriesDetail.item.isMovie)
        assertFalse(seriesDetail.isAnimeTagged)
        assertEquals(2, seriesDetail.seasons.size)
        assertEquals(3, seriesDetail.episodes.size)
        assertEquals("Piloto", seriesDetail.episodes[0].title)
        assertEquals("DUB", seriesDetail.episodes[0].audioType)
        assertEquals("LEG", seriesDetail.episodes[1].audioType)
        assertEquals(2, seriesDetail.episodes[2].seasonNumber)

        val tokenP = RedeCanaisParser.extractPlayTokenP("https://www.redecanais.is/x/p/xyz?p=tok123.sig&title=Teste")
        assertEquals("tok123.sig", tokenP)

        val playJson = """
            {
              "src": "https://cnn.radiogaucha.fun/media/dub.mp4?exp=1&sig=2",
              "sources": [
                {"audio": "DUB", "label": "PT-BR · DUB", "src": "https://cnn.radiogaucha.fun/media/dub.mp4?exp=1&sig=2"},
                {"audio": "LEG", "label": "ENG · LEG", "src": "https://cnn.radiogaucha.fun/media/leg.mp4?exp=1&sig=3"}
              ]
            }
        """.trimIndent()
        val legFirst = RedeCanaisParser.parsePlayApiJson(playJson, AnimeAudioPref.LEG)
        assertEquals(2, legFirst.size)
        assertEquals("ENG · LEG", legFirst[0].label)
        assertFalse(legFirst[0].isHls)
    }

    @Test
    fun `TomatoAuthHelper and TomatoParser parse auth, ban status, anime and manga DTOs`() {
        val refresh = TomatoAuthHelper.generateRefreshToken()
        assertEquals(43, refresh.length)
        assertFalse(refresh.contains("="))

        assertTrue(TomatoAuthHelper.isBannedResponse("""{"status":false,"message":"Banned user.","status_code":12}"""))
        assertFalse(TomatoAuthHelper.isBannedResponse("""{"status":true,"result":[]}"""))
        assertEquals("renato", TomatoAuthHelper.parseTokenLoginUser("""{"status_code":4,"user_name":"renato"}"""))

        val v3 = TomatoAuthHelper.parseV3Auth(
            """{"access_token":"tok123","expires_in":1800,"account":{"user_name":"Pato","user_email":"pato@kairo.app"}}""",
            nowMs = 1_000_000L,
        )
        assertNotNull(v3)
        assertEquals("tok123", v3!!.first)
        assertEquals(2_800_000L, v3.second)
        assertEquals("Pato", v3.third?.first)

        val animeSearchJson = """
            {"status":true,"result":[
              {"id":42,"name":"Frieren","image":"https://cdn.tomatoanimes.com/a.jpg","date":"2023-09-29","tags":"Fantasia, DUBLADO","type":"anime"},
              {"id":99,"name":"Manga Skip","image":"https://cdn.tomatoanimes.com/m.jpg","type":"manga"}
            ]}
        """.trimIndent()
        val animes = TomatoParser.parseSearchAnimes(animeSearchJson)
        assertEquals(1, animes.size)
        assertEquals("tom_42", animes[0].id)
        assertEquals("DUB", animes[0].audioMix)

        val animeDetailJson = """
            {
              "anime_details":{"anime_id":42,"anime_name":"Frieren","anime_synopsis":"<p>Jornada</p>","anime_year":2023},
              "anime_seasons":[
                {"season_id":101,"season_name":"Temporada 1","season_number":1,"season_dubbed":1},
                {"season_id":102,"season_name":"Temporada 1","season_number":1,"season_dubbed":0}
              ]
            }
        """.trimIndent()
        val (detailItem, seasons) = TomatoParser.parseAnimeDetail(animeDetailJson, animes[0])
        assertEquals("LEG/DUB", detailItem.audioMix)
        assertEquals(2, seasons.size)
        assertEquals("LEG", seasons[0].audioType)
        assertEquals(102, seasons[0].upstreamTid)

        val streamJson = """
            {"streams":{
              "fhd":"https://cdn.tomatoanimes.com/fhd.m3u8",
              "hd":"https://cdn.tomatoanimes.com/fhd.m3u8",
              "sd":"https://cdn.tomatoanimes.com/sd.mp4"
            }}
        """.trimIndent()
        val streams = TomatoParser.parseEpisodeStreams(streamJson, "LEG")
        assertEquals(2, streams.size)
        assertTrue(streams[0].isHls)
        assertFalse(streams[1].isHls)

        val mangaChaptersJson = """
            {"data":[
              {"id":"1","number":"1","name":"Início","source_url":"src_1","scanlator":"Scan A"},
              {"id":"2","number":"10","name":"Clímax","source_url":"","scanlator":"Scan B"}
            ]}
        """.trimIndent()
        val chs = TomatoParser.parseMangaChapters(mangaChaptersJson)
        assertEquals(2, chs.size)
        assertEquals("tom_ch_2", chs[0].id)
        assertEquals("tom_ch_src_1", chs[1].id)
        assertEquals("Scan A", chs[1].group)

        val pages = TomatoParser.parseMangaPages("""{"data":[{"page_url":"https://cdn.tomatoanimes.com/p1.webp"}]}""")
        assertEquals(listOf("https://cdn.tomatoanimes.com/p1.webp"), pages)
    }

    @Test
    fun `Music Hi-Fi addon, JioSaavn 320k, and Deezer ISRC helpers parse and validate strictly`() {
        assertEquals("Blinding Lights", JioSaavnHelper.cleanTrackTitle("The Weeknd - Blinding Lights (Official Video) [4K]", "The Weeknd - Topic"))
        assertEquals("The Weeknd", JioSaavnHelper.cleanTrackArtist("The Weeknd - Topic"))

        val saavnSearchJson = """
            {"results":[
              {"id":"bad1","song":"Blinding Lights (Techno)","primary_artists":"Error404","more_info":{"duration":"154"}},
              {"id":"good1","song":"Blinding Lights","primary_artists":"The Weeknd","more_info":{"duration":"200"}}
            ]}
        """.trimIndent()
        val cands = JioSaavnHelper.parseSearchCandidateIds(saavnSearchJson, "Blinding Lights", "The Weeknd", 200L)
        assertEquals(listOf("good1"), cands)

        val keySpec = javax.crypto.spec.SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")
        val cipher = javax.crypto.Cipher.getInstance("DES/ECB/PKCS5Padding").apply {
            init(javax.crypto.Cipher.ENCRYPT_MODE, keySpec)
        }
        val rawUrl = "https://aac.saavncdn.com/123/abc_96.mp4"
        val encB64 = java.util.Base64.getEncoder().encodeToString(cipher.doFinal(rawUrl.toByteArray(Charsets.UTF_8)))
        val saavnDetailJson = """
            {"good1":{"song":"Blinding Lights","primary_artists":"The Weeknd","duration":"200","320kbps":"true","encrypted_media_url":"$encB64"}}
        """.trimIndent()
        val saavnStream = JioSaavnHelper.parseSongDetail320(saavnDetailJson, "good1", "Blinding Lights", "The Weeknd", 200L)
        assertEquals("https://aac.saavncdn.com/123/abc_320.mp4", saavnStream?.url)
        assertEquals(320, saavnStream?.bitrateKbps)
        assertEquals("AAC", saavnStream?.codec)

        val dzJson = """
            {"data":[
              {"id":"99","title":"Blinding Lights","duration":120,"artist":{"name":"Cover Band"}},
              {"id":"908604612","title":"Blinding Lights","duration":200,"isrc":"USUG11904206","artist":{"name":"The Weeknd"}}
            ]}
        """.trimIndent()
        val dz = DeezerMetaHelper.parseSearchBestMatch(dzJson, "Blinding Lights", "The Weeknd", 200L)
        assertEquals("USUG11904206", dz?.isrc)
        assertEquals("908604612", dz?.id)

        val manifest = HifiMusicHelper.parseAddonManifest(
            """{"id":"dev.test.hires","name":"Test HiRes","resources":["search","stream"],"checkValidLossless":1,"settings":[{"key":"quality","options":[{"value":"lossless"},{"value":"hi_res"}]}]}""",
        )
        assertNotNull(manifest)
        assertTrue(manifest!!.checkValidLossless)
        assertEquals("hi_res", manifest.defaultParams["quality"])
        val addonUrl = HifiMusicHelper.buildAddonSearchUrl("https://addon.example.com/", "Blinding Lights", manifest, "USUG11904206")
        assertTrue(addonUrl.contains("isrc=USUG11904206"))
        assertTrue(HifiMusicHelper.isFlacSignature(byteArrayOf(0x66, 0x4C, 0x61, 0x43, 0x00)))
        assertFalse(HifiMusicHelper.isFlacSignature(byteArrayOf(0x49, 0x44, 0x33, 0x03)))
        val parsedAddonStream = HifiMusicHelper.parseAddonStreamJson(
            """{"url":"https://cdn.example.com/track.flac","mimeType":"audio/flac","bitDepth":24,"sampleRate":96000}""",
        )
        assertEquals("FLAC 24B", parsedAddonStream?.codec)
        assertEquals(2304, parsedAddonStream?.bitrateKbps)

        assertEquals(null, AnimeCoverHelper.sanitizePosterUrl("https://stg.gigaclass.top/images/"))
        assertEquals(null, AnimeCoverHelper.sanitizePosterUrl("https://stg.gigaclass.top/images"))
        assertEquals(
            "https://stg.gigaclass.top/images/0028_TheKingOfFightersDestiny.jpg",
            AnimeCoverHelper.sanitizePosterUrl("https://stg.gigaclass.top/images/0028_TheKingOfFightersDestiny.jpg"),
        )
        assertEquals(
            "https://static.tvmaze.com/uploads/images/medium_portrait/489/1224495.jpg",
            AnimeCoverHelper.parseTvMazeCoverJson(
                """{"name":"Os Under-Undergrounds","image":{"medium":"http://static.tvmaze.com/uploads/images/medium_portrait/489/1224495.jpg"}}""",
                "Os Under-Undergrounds",
            ),
        )

        val adSearch = AnimeFallbackParsers.parseAnimesDigitalSearch(
            """<div class="itemA"><a href="https://animesdigital.org/anime/a/frieren-dublado" title="Assistir Frieren Dublado Online em HD"><div class="thumb"><img src="x.jpg"/></div></a></div>""",
        )
        assertEquals(1, adSearch.size)
        assertEquals("Frieren", adSearch[0].second)
        assertTrue(adSearch[0].third)

        val adEps = AnimeFallbackParsers.parseAnimesDigitalEpisodes(
            """<div class="item_ep"><a class="b_flex" href="https://animesdigital.org/video/frieren-ep-3/"><div class="title_anime">Episódio 3</div></a></div>""",
        )
        assertEquals("https://animesdigital.org/video/frieren-ep-3/", adEps[3])

        val aoccSearch = AnimeFallbackParsers.parseAnimesOnlineCcSearch(
            """<article class="item"><a href="https://animesonlinecc.to/anime/frieren/"><img alt="Frieren"/></a></article>""",
        )
        assertEquals("Frieren", aoccSearch[0].second)
        val aoccEps = AnimeFallbackParsers.parseAnimesOnlineCcEpisodes(
            """<ul class="episodios"><li><div class="numerando">1 - 4</div><a href="/episodio/frieren-4/">Ep 4</a></li></ul>""",
        )
        assertEquals("/episodio/frieren-4/", aoccEps[4])

        val bloggerStreams = AnimeFallbackParsers.parseBloggerRpcStreams(
            """[[["w","[\"https:\\/\\/rr1.googlevideo.com\\/videoplayback?itag\\u003d22\\u0026id\\u003d1\"]"]]]""",
            provider = "animesonlinecc",
            labelPrefix = "AnimesOnlineCC",
        )
        assertEquals(1, bloggerStreams.size)
        assertTrue(bloggerStreams[0].label.contains("720p"))

        val nineSearch = AnimeFallbackParsers.parseNineAnimeSearchJson(
            """{"results":[{"id":125,"title":"Naruto","slug":"cfbttnb","type":"TV"}]}""",
        )
        assertEquals("cfbttnb" to "Naruto", nineSearch[0])
        assertEquals(
            "/watch/naruto-episode-12",
            AnimeFallbackParsers.parseNineAnimeEpisodePath("""<a href="/watch/naruto-episode-12">12</a>""", 12),
        )
        assertEquals(
            "https://cdn.9animez.to/v/yaNFdZjouDSZSHQ",
            AnimeFallbackParsers.parseNineAnimeEmbedUrl("""<iframe src="https://cdn.9animez.to/v/yaNFdZjouDSZSHQ" id="videoFrame"></iframe>"""),
        )
        val nineQ = AnimeFallbackParsers.parseNineAnimeQualities(
            """<script>var qualities = [{"name":"720p","url":"/stream/720/abc/__005","type":"auto"}];</script>""",
        )
        assertEquals(Triple("720p", "/stream/720/abc/__005", "auto"), nineQ[0])

        val pleno = RedeCanaisParser.parsePlenofluTokenAndIds(
            """<script>var player_token = "1797.abc";</script><li data-id="dyn:movie:1:vidsrc"></li><li data-id="dyn:movie:1:vaiquecol"></li>""",
        )
        assertNotNull(pleno)
        assertEquals("1797.abc", pleno!!.first)
        assertEquals("dyn:movie:1:vaiquecol", pleno.second[0])
        assertEquals(
            "a7308ceb6bfe23ec59af4c75cd8885ce",
            RedeCanaisParser.extractFirePlayerHash(
                """eval(function(p,a,c,k,e,d){return p}('0("1",{})',2,2,'FirePlayer|a7308ceb6bfe23ec59af4c75cd8885ce'.split('|'),0,{}))""",
            ),
        )
        val fpCandidate = RedeCanaisParser.parseFirePlayerGetVideoJson(
            """{"hls":true,"securedLink":"https://vaiquecol.com/cdn/hls/abc/master.m3u8?md5=1&expires=2"}""",
        )
        assertNotNull(fpCandidate)
        assertTrue(fpCandidate!!.isHls)
        assertEquals("plenoflu", fpCandidate.provider)

        val memCache = TtlMemoryCache()
        memCache.put("audio:stream:v1:abc:HIFI", "stream1", 60_000L)
        memCache.put("audio:stream:v1:abc:HIGH", "stream2", 60_000L)
        memCache.put("audio:stream:v1:xyz:HIFI", "stream3", 60_000L)
        memCache.removeByPrefix("audio:stream:v1:abc:")
        assertNull(memCache.get<String>("audio:stream:v1:abc:HIFI"))
        assertNull(memCache.get<String>("audio:stream:v1:abc:HIGH"))
        assertEquals("stream3", memCache.get<String>("audio:stream:v1:xyz:HIFI"))
    }

    @Test
    fun `KairoDnsPolicy orderAddresses prioritizes IPv4 while preserving IPv6 fallback`() {
        val v6a = InetAddress.getByName("2606:4700:4700::1111")
        val v4a = InetAddress.getByName("1.1.1.1")
        val v6b = InetAddress.getByName("2001:4860:4860::8888")
        val v4b = InetAddress.getByName("8.8.8.8")
        val input = listOf(v6a, v4a, v6b, v4b)

        val ordered = KairoDnsPolicy.orderAddresses(input, preferIpv4 = true)
        assertEquals(listOf(v4a, v4b, v6a, v6b), ordered)
        assertTrue(ordered[0] is Inet4Address)
        assertTrue(ordered[1] is Inet4Address)

        val untouched = KairoDnsPolicy.orderAddresses(input, preferIpv4 = false)
        assertEquals(input, untouched)
    }

    @Test
    fun `YouTubeEjsParser extracts player js, sts, cipher, and rewrites n and pot`() {
        val html = """<script src="/s/player/abc12345/player_ias.vflset/pt_BR/base.js"></script>"""
        assertEquals(
            "https://www.youtube.com/s/player/abc12345/player_ias.vflset/pt_BR/base.js",
            YouTubeEjsParser.extractPlayerJsUrl(html),
        )

        val playerJs = """
            var _yt_player={};(function(g){
            var cfg={signatureTimestamp:20123};
            var mySig=function(a){return a.split("").reverse().join("");};
            c&&d.set("alr","yes");c&&(c=mySig(decodeURIComponent(c)));
            var nFn=function(a){var b=a.split("");return b.join("")};
            a.get("n"))&&(b=nFn(b));
            })(_yt_player);
        """.trimIndent()
        assertEquals(20123, YouTubeEjsParser.extractSignatureTimestamp(playerJs))
        assertEquals("mySig", YouTubeEjsParser.extractSigFunctionName(playerJs))
        assertEquals("nFn", YouTubeEjsParser.extractNFunctionName(playerJs))

        val cipher = YouTubeEjsParser.parseCipherParams(
            "s=XYZ987&sp=sig&url=https%3A%2F%2Frr1.googlevideo.com%2Fvideoplayback%3Fn%3DoldN%26itag%3D251",
        )
        assertNotNull(cipher)
        assertEquals("XYZ987", cipher!!.signature)
        assertEquals("sig", cipher.sp)

        val finalUrl = YouTubeEjsParser.finalizeStreamUrl(
            baseUrl = cipher.url,
            decipheredSig = "DECODED_SIG",
            sigParamName = cipher.sp,
            transformedN = "newN",
            poToken = "PO_TOKEN_123",
        )
        assertTrue(finalUrl.contains("sig=DECODED_SIG"))
        assertTrue(finalUrl.contains("n=newN"))
        assertTrue(finalUrl.contains("pot=PO_TOKEN_123"))
    }

    @Test
    fun `CineOfflinePolicy generates stable prefixed cache keys`() {
        val k1 = CineOfflinePolicy.cacheKeyForEpisode("rc:ep:123")
        val k2 = CineOfflinePolicy.cacheKeyForEpisode("rc:ep:123")
        val k3 = CineOfflinePolicy.cacheKeyForEpisode("rc:ep:456")
        assertTrue(k1.startsWith("cine_"))
        assertEquals(k1, k2)
        assertTrue(k1 != k3)
    }

    @Test
    fun `DownloadNotificationFormatter formats single and multi item progress`() {
        val single = DownloadNotificationFormatter.format(
            listOf(
                ActiveDownloadItem(
                    id = "cine:1",
                    kind = "CINE · FILME",
                    title = "O Drama",
                    subtitle = "Filme Completo",
                    progressPercent = 45,
                ),
            ),
        )
        assertEquals("Baixando · O Drama", single.title)
        assertEquals("CINE · FILME · Filme Completo (45%)", single.text)
        assertEquals(45, single.progressPercent)

        val multi = DownloadNotificationFormatter.format(
            listOf(
                ActiveDownloadItem(id = "1", kind = "ANIME", title = "Ep 1", subtitle = "Ep. 01", progressPercent = 80),
                ActiveDownloadItem(id = "2", kind = "MANGÁ", title = "Cap 2", subtitle = "Cap. 2", progressPercent = 20),
            ),
        )
        assertEquals("Baixando 2 itens em segundo plano", multi.title)
        assertEquals(50, multi.progressPercent)
    }

    @Test
    fun `KairoBehaviorPolicy ranks tabs by habit, prioritizes covers, and respects guards`() {
        var profile = KairoBehaviorProfile()
        val now = 1_700_000_000_000L
        repeat(4) { profile = KairoBehaviorPolicy.recordTabOpen(profile, KairoTab.CINE, hour24 = 21, nowMs = now) }
        profile = KairoBehaviorPolicy.recordTabOpen(profile, KairoTab.OTAKU, hour24 = 10, nowMs = now - 86_400_000L)
        profile = KairoBehaviorPolicy.recordCategoryOpen(profile, "cine", "lancamentos", now)
        profile = KairoBehaviorPolicy.recordCategoryOpen(profile, "cine", "lancamentos", now)
        profile = KairoBehaviorPolicy.recordCategoryOpen(profile, "cine", "doramas", now)

        val rankedNight = KairoBehaviorPolicy.rankTabsByAffinity(profile, hour24 = 21, nowMs = now)
        assertEquals(KairoTab.CINE, rankedNight.first())
        assertEquals("lancamentos", KairoBehaviorPolicy.preferredCategory(profile, "cine"))

        assertTrue(
            KairoBehaviorPolicy.shouldRunPrefetch(
                smartPrefetchEnabled = true,
                offlineMode = false,
                isWifi = true,
                videoDataSaver = false,
                lowPowerMode = false,
            ),
        )
        assertTrue(
            !KairoBehaviorPolicy.shouldRunPrefetch(
                smartPrefetchEnabled = true,
                offlineMode = false,
                isWifi = false,
                videoDataSaver = false,
                lowPowerMode = false,
                requireWifi = true,
            ),
        )
        assertTrue(
            !KairoBehaviorPolicy.shouldRunPrefetch(
                smartPrefetchEnabled = true,
                offlineMode = false,
                isWifi = true,
                videoDataSaver = true,
                lowPowerMode = false,
            ),
        )

        val covers = KairoBehaviorPolicy.prioritizeCoverUrls(
            continueCovers = listOf("https://example.com/cont.jpg", " ", null),
            favoriteCovers = listOf("https://example.com/fav.jpg", "https://example.com/cont.jpg"),
            catalogCovers = listOf("https://example.com/cat1.jpg"),
        )
        assertEquals(
            listOf(
                "https://example.com/cont.jpg",
                "https://example.com/fav.jpg",
                "https://example.com/cat1.jpg",
            ),
            covers,
        )

        val mem = TtlMemoryCache()
        mem.put("md:item:manga-1", "keep-manga", 60_000L)
        mem.put("otk:detail:42:0", "keep-anime", 60_000L)
        mem.put("cine:detail:https://site/cine-7", "keep-cine", 60_000L)
        mem.put("otk:detail:999:0", "drop-cold-anime", 60_000L)
        mem.put("cine:detail:https://site/old", "drop-cold-cine", 60_000L)
        mem.put("random:cold:1", "drop", 60_000L)
        val snap = KairoLibrarySnapshot(
            continueItems = listOf(
                ContinueItem(
                    id = "c1",
                    mediaType = ContinueMediaType.MANGA,
                    title = "Manga 1",
                    subtitle = "Cap 1",
                    mangaId = "manga-1",
                ),
                ContinueItem(
                    id = "anime_otk_42",
                    mediaType = ContinueMediaType.ANIME,
                    title = "Anime 42",
                    subtitle = "Ep 1",
                    animeCid = 42,
                ),
                ContinueItem(
                    id = "c3",
                    mediaType = ContinueMediaType.CINE,
                    title = "Cine 7",
                    subtitle = "Filme",
                    cineId = "cine-7",
                ),
            ),
            favorites = listOf(FavoriteItem(id = "fav-9", mediaType = ContinueMediaType.ANIME, title = "Fav")),
        )
        val protectedPrefixes = KairoBehaviorPolicy.protectedCachePrefixes(snap)
        mem.evictColdEntries(protectedPrefixes)
        assertEquals("keep-manga", mem.get<String>("md:item:manga-1"))
        assertEquals("keep-anime", mem.get<String>("otk:detail:42:0"))
        assertEquals("keep-cine", mem.get<String>("cine:detail:https://site/cine-7"))
        assertNull(mem.get<String>("otk:detail:999:0"))
        assertNull(mem.get<String>("cine:detail:https://site/old"))
        assertNull(mem.get<String>("random:cold:1"))
    }

    @Test
    fun `DownloadQueuePolicy validates disk threshold, Wi-Fi guard, and HTTP errors`() {
        assertTrue(DownloadQueuePolicy.hasMinimumStorage(200L * 1024L * 1024L, isVideo = true))
        assertTrue(!DownloadQueuePolicy.hasMinimumStorage(100L * 1024L * 1024L, isVideo = true))
        assertTrue(DownloadQueuePolicy.hasMinimumStorage(50L * 1024L * 1024L, isVideo = false))
        assertTrue(!DownloadQueuePolicy.hasMinimumStorage(10L * 1024L * 1024L, isVideo = false))

        assertTrue(DownloadQueuePolicy.shouldBlockForWifiOnly(wifiOnlyEnabled = true, isWifi = false, isOnline = true))
        assertTrue(!DownloadQueuePolicy.shouldBlockForWifiOnly(wifiOnlyEnabled = true, isWifi = true, isOnline = true))
        assertTrue(!DownloadQueuePolicy.shouldBlockForWifiOnly(wifiOnlyEnabled = false, isWifi = false, isOnline = true))

        val http429 = HttpException(429, "Too many requests")
        assertEquals("Muitas requisições (429)", DownloadQueuePolicy.userFriendlyError(http429))
        assertTrue(DownloadQueuePolicy.isTransientFailure(http429))
        assertTrue(!DownloadQueuePolicy.isTransientFailure(HttpException(404, "Not found")))
    }

    @Test
    fun `FavoritePolicy detects offline downloads, progress labels, and filters cleanly`() {
        val favAnime = FavoriteItem(id = "otk_10", mediaType = ContinueMediaType.ANIME, title = "Frieren", subtitle = "ANIME")
        val favCine = FavoriteItem(id = "cine-20", mediaType = ContinueMediaType.CINE, title = "Interestelar", subtitle = "Filme", isMovie = true)
        val favManga = FavoriteItem(id = "md-30", mediaType = ContinueMediaType.MANGA, title = "Vagabond", subtitle = "MANGÁ")
        val library = KairoLibrarySnapshot(
            favorites = listOf(favAnime, favCine, favManga),
            continueItems = listOf(
                ContinueItem(
                    id = "anime_otk_10",
                    mediaType = ContinueMediaType.ANIME,
                    title = "Frieren",
                    subtitle = "Ep 12",
                    animeEpisodeNumber = 12,
                ),
                ContinueItem(
                    id = "cont-c",
                    mediaType = ContinueMediaType.CINE,
                    title = "Interestelar",
                    subtitle = "Filme",
                    cineId = "cine-20",
                    progressPercent = 48,
                ),
                ContinueItem(
                    id = "cont-m",
                    mediaType = ContinueMediaType.MANGA,
                    title = "Vagabond",
                    subtitle = "Cap 327",
                    mangaId = "md-30",
                    mangaChapterNumber = "327",
                ),
            ),
            downloadedAnimes = listOf(
                DownloadedAnimeEpisode(
                    episodeId = "ep-1",
                    animeId = "otk_10",
                    animeTitle = "Frieren",
                    label = "Ep 1",
                    streamUrl = "https://cdn.example/ep1.mp4",
                    cacheKey = "ep-1",
                ),
            ),
            downloadedCine = listOf(
                DownloadedCineEpisode(
                    episodeId = "ce-1",
                    cineId = "cine-20",
                    cineTitle = "Interestelar",
                    isMovie = true,
                    label = "Filme",
                    streamUrl = "https://cdn.example/cine.mp4",
                    cacheKey = "ce-1",
                ),
            ),
        )

        assertTrue(FavoritePolicy.hasOfflineDownload(favAnime, library))
        assertTrue(FavoritePolicy.hasOfflineDownload(favCine, library))
        assertTrue(!FavoritePolicy.hasOfflineDownload(favManga, library))

        assertEquals("Ep. 12", FavoritePolicy.continueProgressLabel(favAnime, library))
        assertEquals("48%", FavoritePolicy.continueProgressLabel(favCine, library))
        assertEquals("Cap. 327", FavoritePolicy.continueProgressLabel(favManga, library))

        assertEquals(3, FavoritePolicy.filterFavorites(library).size)
        assertEquals(listOf(favCine), FavoritePolicy.filterFavorites(library, filterType = ContinueMediaType.CINE))
        assertEquals(listOf(favManga), FavoritePolicy.filterFavorites(library, query = "vaga"))
        assertEquals(listOf(favAnime, favCine), FavoritePolicy.filterFavorites(library, offlineMode = true))
        assertEquals(listOf(favCine), FavoritePolicy.filterFavorites(library, filterType = ContinueMediaType.CINE, offlineMode = true))
    }

    @Test
    fun blockDetectorRecognisesChallengePagesButNotData() {
        val pow = "<!doctype html><html><head><title>MangaDex - Browser verification...</title></head><body>POWBlock</body></html>"
        val cf = "<html><head><title>Just a moment...</title></head></html>"
        assertTrue(com.kairo.app.core.KairoBlockDetector.looksLikeChallenge(pow))
        assertTrue(com.kairo.app.core.KairoBlockDetector.looksLikeChallenge(cf))
        assertFalse(com.kairo.app.core.KairoBlockDetector.looksLikeChallenge("<html><body>Catálogo normal</body></html>"))
        assertFalse(com.kairo.app.core.KairoBlockDetector.looksLikeChallenge("{\"result\":\"ok\",\"data\":[]}"))
        assertTrue(com.kairo.app.core.KairoBlockDetector.looksLikeHtml("  <html>"))
        assertFalse(com.kairo.app.core.KairoBlockDetector.looksLikeHtml("{\"a\":1}"))
    }

    @Test
    fun retryAfterIsClampedAndDefaulted() {
        val d = com.kairo.app.core.KairoBlockDetector
        assertEquals(30_000L, d.retryAfterMs(null))
        assertEquals(12_000L, d.retryAfterMs("12"))
        assertEquals(5_000L, d.retryAfterMs("1"))
        assertEquals(300_000L, d.retryAfterMs("99999"))
        assertEquals(30_000L, d.retryAfterMs("Wed, 21 Oct 2026 07:28:00 GMT"))
    }

    @Test
    fun hostCooldownBlocksUntilItExpiresOrIsCleared() {
        var now = 1_000L
        val c = com.kairo.app.core.HostCooldowns { now }
        assertNull(c.active("api.mangadex.org"))
        c.block("API.MangaDex.org", com.kairo.app.core.SourceIssueKind.BLOCKED, 120_000L)
        assertNotNull(c.active("api.mangadex.org"))
        assertEquals(1, c.issues.value.size)
        now += 121_000L
        assertNull(c.active("api.mangadex.org"))
        c.block("api.mangadex.org", com.kairo.app.core.SourceIssueKind.RATE_LIMITED, 10_000L)
        c.clear("api.mangadex.org")
        assertNull(c.active("api.mangadex.org"))
        assertTrue(c.issues.value.isEmpty())
    }

    @Test
    fun sourceMessagesNameTheSource() {
        val issue = com.kairo.app.core.SourceIssue("api.mangadex.org", com.kairo.app.core.SourceIssueKind.BLOCKED, 0L, 1L)
        assertTrue(com.kairo.app.core.KairoSourceMessages.userMessage(issue).startsWith("MangaDex"))
        assertEquals("exemplo.com", com.kairo.app.core.KairoSourceMessages.label("www.exemplo.com"))
    }
}
