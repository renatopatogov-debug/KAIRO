package com.kairo.app

import androidx.media3.common.C
import com.kairo.app.core.AnimeOfflinePolicy
import com.kairo.app.core.AppUpdateVersionPolicy
import com.kairo.app.core.AudioRepeatMode
import com.kairo.app.core.GitHubReleaseAssetDto
import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoJson
import com.kairo.app.core.KairoSecretVault
import com.kairo.app.core.LibraryBackupPolicy
import com.kairo.app.core.LowRamPolicy
import com.kairo.app.core.MediaSessionCoordinator
import com.kairo.app.core.PodcastProgressPolicy
import com.kairo.app.core.ReleaseAlertPolicy
import com.kairo.app.core.SmartCachePolicy
import com.kairo.app.core.YoutubeChunkRangePlanner
import com.kairo.app.model.AudioQuality
import com.kairo.app.model.CachePreset
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.DownloadedMangaChapter
import com.kairo.app.model.FavoriteItem
import com.kairo.app.model.FollowedChannel
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.VideoStreamCandidate
import com.kairo.app.providers.AnimeEpisodeNumbering
import com.kairo.app.providers.AnimeFireHelper
import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.AnimesTvsHelper
import com.kairo.app.providers.HifiMusicHelper
import com.kairo.app.providers.KakaMangaHelper
import com.kairo.app.providers.SfhdParser
import com.kairo.app.providers.WpMangaHelper
import com.kairo.app.providers.SpotifyPlaylistParser
import com.kairo.app.providers.TidalDecodedManifest
import com.kairo.app.providers.TitleMatcher
import com.kairo.app.providers.YouTubeParser
import com.kairo.app.providers.YouTubeProvider
import com.kairo.app.providers.YouTubeQualityPolicy
import com.kairo.app.providers.YtmCatalogParser
import com.kairo.app.ui.overlays.WebtoonPagePolicy
import com.kairo.app.core.KairoJson
import java.util.Base64
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KairoSlice3UnitTests {

    // ==================== AppUpdateVersionPolicy ====================

    @Test
    fun `AppUpdateVersionPolicy parses semver tags and rejects invalid formats`() {
        assertEquals("1.0.1", AppUpdateVersionPolicy.normalizeTag("  v1.0.1 "))
        assertEquals("2.1.0", AppUpdateVersionPolicy.normalizeTag("V2.1.0"))

        val v = AppUpdateVersionPolicy.parseSemVer("v1.2.3-beta.1")
        assertNotNull(v)
        assertEquals(1, v?.major)
        assertEquals(2, v?.minor)
        assertEquals(3, v?.patch)
        assertEquals("beta.1", v?.preRelease)

        assertNull(AppUpdateVersionPolicy.parseSemVer(""))
        assertNull(AppUpdateVersionPolicy.parseSemVer("main"))
        assertNull(AppUpdateVersionPolicy.parseSemVer("1.2.3.4"))
    }

    @Test
    fun `AppUpdateVersionPolicy detects newer releases and ignores debug suffix on same version`() {
        assertTrue(AppUpdateVersionPolicy.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdateVersionPolicy.isNewerVersion("1.0.1", "1.0.0-debug"))
        assertTrue(AppUpdateVersionPolicy.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(AppUpdateVersionPolicy.isNewerVersion("1.0.1", "1.0.1-beta.1"))

        assertFalse(AppUpdateVersionPolicy.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateVersionPolicy.isNewerVersion("v1.0.0", "1.0.0-debug"))
        assertFalse(AppUpdateVersionPolicy.isNewerVersion("1.0.0", "v1.0.1"))
        assertFalse(AppUpdateVersionPolicy.isNewerVersion("1.0.1-beta.1", "1.0.1"))
    }

    @Test
    fun `AppUpdateVersionPolicy selects release APK asset over debug and metadata files`() {
        val assets = listOf(
            GitHubReleaseAssetDto(
                name = "KAIRO-v1.0.1-release.apk.sha256",
                size = 96L,
                browserDownloadUrl = "https://github.com/example/KAIRO/releases/download/v1.0.1/KAIRO-v1.0.1-release.apk.sha256",
            ),
            GitHubReleaseAssetDto(
                name = "app-debug.apk",
                size = 20_000_000L,
                browserDownloadUrl = "https://github.com/example/KAIRO/releases/download/v1.0.1/app-debug.apk",
            ),
            GitHubReleaseAssetDto(
                name = "KAIRO-v1.0.1-release.apk",
                size = 18_500_000L,
                browserDownloadUrl = "https://github.com/example/KAIRO/releases/download/v1.0.1/KAIRO-v1.0.1-release.apk",
            ),
        )
        val picked = AppUpdateVersionPolicy.selectApkAsset(assets)
        assertNotNull(picked)
        assertEquals("KAIRO-v1.0.1-release.apk", picked?.name)

        assertNull(AppUpdateVersionPolicy.selectApkAsset(emptyList()))
        assertNull(
            AppUpdateVersionPolicy.selectApkAsset(
                listOf(GitHubReleaseAssetDto("notes.txt", 120L, "https://example.com/notes.txt")),
            ),
        )
    }

    @Test
    fun `AppUpdateVersionPolicy validates checksum assets, sha256 text and download origin`() {
        val apk = GitHubReleaseAssetDto(
            name = "KAIRO-v1.0.1-release.apk",
            size = 18_500_000L,
            browserDownloadUrl = "${AppUpdateVersionPolicy.TRUSTED_DOWNLOAD_PREFIX}v1.0.1/KAIRO-v1.0.1-release.apk",
        )
        val sha = GitHubReleaseAssetDto(
            name = "KAIRO-v1.0.1-release.apk.sha256",
            size = 96L,
            browserDownloadUrl = "${AppUpdateVersionPolicy.TRUSTED_DOWNLOAD_PREFIX}v1.0.1/KAIRO-v1.0.1-release.apk.sha256",
        )
        assertEquals(sha, AppUpdateVersionPolicy.selectChecksumAsset(listOf(apk, sha), apk.name))
        assertNull(AppUpdateVersionPolicy.selectChecksumAsset(listOf(apk), apk.name))

        val hash = "A".repeat(64)
        assertEquals("a".repeat(64), AppUpdateVersionPolicy.parseSha256("$hash  KAIRO-v1.0.1-release.apk\n"))
        assertNull(AppUpdateVersionPolicy.parseSha256("not a hash"))
        assertNull(AppUpdateVersionPolicy.parseSha256("abc123"))

        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            AppUpdateVersionPolicy.sha256Hex(ByteArray(0)),
        )

        assertTrue(AppUpdateVersionPolicy.isTrustedDownloadUrl(apk.browserDownloadUrl))
        assertFalse(AppUpdateVersionPolicy.isTrustedDownloadUrl("https://evil.example/KAIRO.apk"))
        assertFalse(AppUpdateVersionPolicy.isTrustedDownloadUrl("http://github.com/renatopatogov-debug/KAIRO/releases/download/v1/a.apk"))
        assertFalse(AppUpdateVersionPolicy.isTrustedDownloadUrl("https://github.com/other/KAIRO/releases/download/v1/a.apk"))

        assertTrue(AppUpdateVersionPolicy.signersCompatible(setOf("a", "b"), setOf("b")))
        assertTrue(AppUpdateVersionPolicy.signersCompatible(setOf("a"), emptySet()))
        assertFalse(AppUpdateVersionPolicy.signersCompatible(setOf("a"), setOf("z")))
    }

    // ==================== WebtoonPagePolicy ====================

    @Test
    fun `WebtoonPagePolicy keeps reserved heights valid and decode height GPU-safe`() {
        assertEquals(0.5f, WebtoonPagePolicy.ratioOf(800, 1600)!!, 0.0001f)
        // Tira muito longa (800x40000) continua com proporção positiva para aspectRatio().
        val tall = WebtoonPagePolicy.ratioOf(800, 40_000)
        assertNotNull(tall)
        assertTrue(tall!! > 0f)
        assertNull(WebtoonPagePolicy.ratioOf(0, 1200))
        assertNull(WebtoonPagePolicy.ratioOf(800, 0))
        assertTrue(WebtoonPagePolicy.PLACEHOLDER_RATIO > 0f)
        assertTrue(WebtoonPagePolicy.MAX_DECODE_HEIGHT_PX <= 4096)
    }

    // ==================== YoutubeChunkRangePlanner ====================

    @Test
    fun `YoutubeChunkRangePlanner handles edge cases for range clamping and UA matching`() {
        assertFalse(YoutubeChunkRangePlanner.shouldChunkVideoPlayback("https://example.com/audio.mp3"))
        assertFalse(YoutubeChunkRangePlanner.shouldChunkVideoPlayback("https://rr1.googlevideo.com/videoplayback?playlist_type=live"))
        assertFalse(YoutubeChunkRangePlanner.shouldChunkVideoPlayback("https://rr1.googlevideo.com/videoplayback?range=0-1024"))

        assertEquals(C.LENGTH_UNSET.toLong(), YoutubeChunkRangePlanner.parseContentRangeTotal("bytes 0-100/*"))
        assertEquals(C.LENGTH_UNSET.toLong(), YoutubeChunkRangePlanner.parseContentRangeTotal(null))

        // Respects smaller explicit requested end
        assertEquals(9_999L, YoutubeChunkRangePlanner.computeChunkEnd(0L, 9_999L, 1_000_000L))
        // Clamps to total length - 1
        assertEquals(599_999L, YoutubeChunkRangePlanner.computeChunkEnd(500_000L, -1L, 600_000L))

        val noQueryUrl = "https://rr1.googlevideo.com/videoplayback"
        assertEquals(
            "https://rr1.googlevideo.com/videoplayback?range=0-1023&rn=0",
            YoutubeChunkRangePlanner.buildChunkUrl(noQueryUrl, 0L, 1023L, 0),
        )

        val explicitUa = YoutubeChunkRangePlanner.resolveUserAgentForUrl(
            "https://rr1.googlevideo.com/videoplayback?c=IOS",
            explicitHeaders = mapOf("user-agent" to "CustomAgent/1.0"),
        )
        assertEquals("CustomAgent/1.0", explicitUa)
        assertEquals(
            YouTubeProvider.IOS_USER_AGENT,
            YoutubeChunkRangePlanner.resolveUserAgentForUrl("https://rr1.googlevideo.com/videoplayback?c=IOS"),
        )
        assertEquals(
            YouTubeProvider.VR_USER_AGENT,
            YoutubeChunkRangePlanner.resolveUserAgentForUrl("https://rr1.googlevideo.com/videoplayback?c=ANDROID_VR"),
        )
        assertNull(YoutubeChunkRangePlanner.resolveUserAgentForUrl("https://cdn.example.com/song.mp3"))
    }

    // ==================== MediaSessionCoordinator ====================

    @Test
    fun `MediaSessionCoordinator handles repeat, shuffle, sleep timer and metric clamping`() {
        val coord = MediaSessionCoordinator()
        val tracks = listOf(
            MusicTrack("1", "Faixa A", "Artista 1"),
            MusicTrack("2", "Faixa B", "Artista 2"),
            MusicTrack("3", "Faixa C", "Artista 3"),
        )
        coord.setQueueAndPlay(tracks, 0)

        assertEquals(AudioRepeatMode.OFF, coord.state.repeatMode)
        coord.cycleRepeatMode()
        assertEquals(AudioRepeatMode.ALL, coord.state.repeatMode)
        coord.cycleRepeatMode()
        assertEquals(AudioRepeatMode.ONE, coord.state.repeatMode)
        coord.cycleRepeatMode()
        assertEquals(AudioRepeatMode.OFF, coord.state.repeatMode)

        // Shuffle never stays on currentIndex when queue has >1 items
        coord.toggleShuffle()
        assertTrue(coord.state.shuffleEnabled)
        coord.nextTrack { 0 }
        assertEquals(1, coord.state.currentIndex)

        // Out of bounds index is ignored
        coord.selectQueueIndex(99)
        assertEquals(1, coord.state.currentIndex)

        // Sleep timer math
        coord.setSleepTimer(15, nowMs = 1_000_000L)
        assertEquals(15, coord.state.sleepTimerMinutes)
        assertEquals(1_000_000L + 15 * 60_000L, coord.state.sleepTimerEndsAtMs)
        coord.setSleepTimer(0, nowMs = 2_000_000L)
        assertEquals(0L, coord.state.sleepTimerEndsAtMs)

        // Negative metrics clamped to 0
        coord.syncPlaybackMetrics(isPlaying = true, isBuffering = false, positionMs = -500L, durationMs = -10L)
        assertEquals(0L, coord.state.positionMs)
        assertEquals(0L, coord.state.durationMs)
    }

    // ==================== Anime & Manga Parsers ====================

    @Test
    fun `KakaMangaHelper parses chapter IDs, slugifies titles and sorts deduplicated pages`() {
        assertTrue(KakaMangaHelper.isKakaChapterId("kaka__solo-leveling__capitulo-10"))
        assertFalse(KakaMangaHelper.isKakaChapterId("mangadex-123"))

        val parsed = KakaMangaHelper.parseKakaChapterId("kaka__solo-leveling__capitulo-10")
        assertEquals("solo-leveling" to "capitulo-10", parsed)
        assertNull(KakaMangaHelper.parseKakaChapterId("kaka__sem-separador"))

        assertEquals("acao-magia-2", KakaMangaHelper.slugifyTitle("Ação & Magia 2!"))

        val html = """
            <img src="https://img-a2.2xstorage.com/solo-leveling/10/10.webp" />
            <img src="https://img-b1.2xstorage.com/solo-leveling/10/2.webp" />
            <img src="https://img-r1.2xstorage.com/solo-leveling/10/1.webp" />
            <img src="https://img-c9.2xstorage.com/solo-leveling/10/2.webp" />
        """.trimIndent()
        val pages = KakaMangaHelper.extractPagesFromHtml(html)
        assertEquals(
            listOf(
                "https://img-r1.2xstorage.com/solo-leveling/10/1.webp",
                "https://img-r1.2xstorage.com/solo-leveling/10/2.webp",
                "https://img-r1.2xstorage.com/solo-leveling/10/10.webp",
            ),
            pages,
        )
    }

    @Test
    fun `TitleMatcher scores anime titles cleanly and strips HTML descriptions`() {
        assertEquals(100, TitleMatcher.tomatoScore("Frieren", "Frieren [PT-BR] (Legendado)"))
        assertEquals(92, TitleMatcher.tomatoScore("Jujutsu Kaisen", "Jujutsu Kaisen Temporada 2 Dublado"))
        assertTrue(TitleMatcher.similarity("Shingeki no Kyojin", "Shingeki no Kyojin") == 1.0)
        assertTrue(TitleMatcher.similarity("Bleach", "Naruto") < 0.4)

        val cleaned = TitleMatcher.cleanDescription("Linha 1<br/><b>Linha 2</b><br><br><br>Linha 3")
        assertEquals("Linha 1\nLinha 2\n\nLinha 3", cleaned)
        assertNull(TitleMatcher.cleanDescription("   "))
    }

    @Test
    fun `SfhdParser converts ASS dialogues to WebVTT and preserves fallback episode numbers`() {
        val ass = """
            [Events]
            Dialogue: 0,0:01:02.50,0:01:05.75,Default,,0,0,0,,{\i1}Olá\N{\i0}Mundo!
        """.trimIndent()
        val vtt = SfhdParser.assToVtt(ass)
        assertNotNull(vtt)
        assertTrue(vtt!!.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:01:02.500 --> 00:01:05.750"))
        assertTrue(vtt.contains("Olá\nMundo!"))
        assertFalse(vtt.contains("{\\i1}"))

        assertEquals(7, AnimeEpisodeNumbering.extractEpisodeNumber("Sem numero", 7, 1, allRawSame = false))
    }

    // ==================== Slice 5: Podcast Resume, Alerts & Data Saver ====================

    @Test
    fun `PodcastProgressPolicy resumes incomplete episodes and clears near-end progress`() {
        assertTrue(PodcastProgressPolicy.shouldPersistProgress("podcast", 60_000L))
        assertTrue(PodcastProgressPolicy.shouldPersistProgress("innertube", 20 * 60_000L))
        assertFalse(PodcastProgressPolicy.shouldPersistProgress("innertube", 180_000L))
        assertFalse(PodcastProgressPolicy.shouldPersistProgress("youtube", 60 * 60_000L))

        assertEquals(0L, PodcastProgressPolicy.resolveResumePositionMs(1_500L, 600_000L))
        assertEquals(125_000L, PodcastProgressPolicy.resolveResumePositionMs(125_000L, 600_000L))
        assertEquals(0L, PodcastProgressPolicy.resolveResumePositionMs(585_000L, 600_000L))
    }

    @Test
    fun `MediaSessionCoordinator dismissBackgroundVideoTracks clears youtube tracks cleanly`() {
        val coord = MediaSessionCoordinator()
        val ytBg = MusicTrack(id = "yt_vid_1", title = "Long Video", artist = "Canal", source = "youtube")
        val song = MusicTrack(id = "song_1", title = "Track", artist = "Artist", source = "innertube")

        coord.setQueueAndPlay(listOf(ytBg), 0)
        val cleared = coord.dismissBackgroundVideoTracks()
        assertFalse(cleared.hasTrack)
        assertEquals(-1, cleared.currentIndex)
        assertFalse(cleared.isPlaying)

        coord.setQueueAndPlay(listOf(ytBg, song), 0)
        val keptMusic = coord.dismissBackgroundVideoTracks()
        assertTrue(keptMusic.hasTrack)
        assertEquals("song_1", keptMusic.currentTrack?.id)
        assertFalse(keptMusic.isPlaying)
    }

    @Test
    fun `ReleaseAlertPolicy seeds silently on first check and fires when marker changes`() {
        val known = mapOf("anime:1" to "ep:10", "manga:2" to "42")
        assertFalse(ReleaseAlertPolicy.evaluateMarker(known, "anime:99", "ep:1"))
        assertFalse(ReleaseAlertPolicy.evaluateMarker(known, "anime:1", "ep:10"))
        assertTrue(ReleaseAlertPolicy.evaluateMarker(known, "anime:1", "ep:11"))
        assertTrue(ReleaseAlertPolicy.evaluateMarker(known, "manga:2", "43"))
        assertFalse(ReleaseAlertPolicy.evaluateMarker(known, "manga:2", "   "))
    }

    @Test
    fun `YouTubeQualityPolicy selects bitrates and video resolution per Data Saver settings`() {
        val opusLow = buildJsonObject {
            put("mimeType", "audio/webm; codecs=\"opus\"")
            put("bitrate", 58_000L)
            put("url", "https://example.com/58k.webm")
        }
        val aacMid = buildJsonObject {
            put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"")
            put("bitrate", 128_000L)
            put("url", "https://example.com/128k.m4a")
        }
        val opusHigh = buildJsonObject {
            put("mimeType", "audio/webm; codecs=\"opus\"")
            put("bitrate", 162_000L)
            put("url", "https://example.com/162k.webm")
        }
        val formats = listOf(opusLow, aacMid, opusHigh)

        assertEquals(
            "https://example.com/162k.webm",
            YouTubeQualityPolicy.selectAdaptiveAudio(formats, AudioQuality.HIGH)?.get("url")?.jsonPrimitive?.content,
        )
        assertEquals(
            "https://example.com/128k.m4a",
            YouTubeQualityPolicy.selectAdaptiveAudio(formats, AudioQuality.BALANCED)?.get("url")?.jsonPrimitive?.content,
        )
        assertEquals(
            "https://example.com/58k.webm",
            YouTubeQualityPolicy.selectAdaptiveAudio(formats, AudioQuality.DATA_SAVER)?.get("url")?.jsonPrimitive?.content,
        )

        val videoStreams = listOf(
            VideoStreamCandidate("1080p MP4", "YouTube Direct", "https://example.com/1080"),
            VideoStreamCandidate("720p MP4", "YouTube Direct", "https://example.com/720"),
            VideoStreamCandidate("480p MP4", "YouTube Direct", "https://example.com/480"),
            VideoStreamCandidate("360p MP4", "YouTube Direct", "https://example.com/360"),
        )
        assertEquals(0, YouTubeQualityPolicy.selectDefaultVideoIndex(videoStreams, dataSaver = false))
        assertEquals(2, YouTubeQualityPolicy.selectDefaultVideoIndex(videoStreams, dataSaver = true))
    }

    // ==================== Spotify Importer, HiFi & Smart Cache ====================

    @Test
    fun `SpotifyPlaylistParser extracts playlist targets and parses embed trackList JSON`() {
        assertTrue(SpotifyPlaylistParser.isSpotifyInput("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertTrue(SpotifyPlaylistParser.isShortUrl("https://spotify.link/xyz123"))
        assertEquals(
            "playlist" to "37i9dQZF1DXcBWIGoYBM5M",
            SpotifyPlaylistParser.extractTarget("https://open.spotify.com/intl-pt/playlist/37i9dQZF1DXcBWIGoYBM5M?si=1"),
        )
        assertEquals(
            "album" to "4aawyAB9vmqN3uQ7FjRGTy",
            SpotifyPlaylistParser.extractTarget("spotify:album:4aawyAB9vmqN3uQ7FjRGTy"),
        )
        assertEquals("03:57", SpotifyPlaylistParser.formatDurationMs(237_117L))

        val html = """
            <html><head></head><body>
            <script id="__NEXT_DATA__" type="application/json">{
              "props":{"pageProps":{"state":{"data":{"entity":{
                "title":"Treino Heavy",
                "trackList":[
                  {"title":"DtMF","subtitle":"Bad Bunny","duration":237117},
                  {"title":"Nights","subtitle":"Frank Ocean","duration":307000}
                ]
              }}}}}
            }</script></body></html>
        """.trimIndent()
        val (title, seeds) = SpotifyPlaylistParser.parseEmbedHtml(html)
        assertEquals("Treino Heavy", title)
        assertEquals(2, seeds.size)
        assertEquals("DtMF", seeds[0].title)
        assertEquals("Bad Bunny", seeds[0].artist)
        assertEquals(237_117L, seeds[0].durationMs)
    }

    @Test
    fun `HifiMusicHelper builds Subsonic URLs and picks best lossless track match`() {
        assertTrue(HifiMusicHelper.isSubsonicEndpoint("https://hifi.example.com?u=dudu&p=123"))
        assertFalse(HifiMusicHelper.isSubsonicEndpoint("https://hifi-api.example.com"))

        val searchUrl = HifiMusicHelper.buildSubsonicSearchUrl("https://hifi.example.com?u=dudu&p=123", "Daft Punk")
        assertTrue(searchUrl.startsWith("https://hifi.example.com/rest/search3.view?u=dudu&p=123&v=1.16.1&c=KAIRO&f=json&query=Daft"))

        val streamUrl = HifiMusicHelper.buildSubsonicStreamUrl("https://hifi.example.com?u=dudu&p=123", "tr-42")
        assertEquals("https://hifi.example.com/rest/stream.view?u=dudu&p=123&v=1.16.1&c=KAIRO&id=tr-42&format=raw", streamUrl)

        val subsonicJson = """
            {"subsonic-response":{"searchResult3":{"song":[
              {"id":"1","title":"Random Cover","artist":"Unknown","suffix":"mp3","bitRate":128},
              {"id":"2","title":"Get Lucky","artist":"Daft Punk","suffix":"flac","bitRate":960}
            ]}}}
        """.trimIndent()
        val songs = HifiMusicHelper.parseSubsonicSongs(subsonicJson)
        val best = HifiMusicHelper.pickBestMatch("Get Lucky", "Daft Punk", songs)
        assertNotNull(best)
        assertEquals("2", best?.id)
        assertEquals("flac", best?.suffix)
    }

    @Test
    fun `HifiMusicHelper decodes Base64 DASH MPD and BTS FLAC manifests from Tidal hifi-api`() {
        val mpdSample = """<?xml version="1.0" encoding="UTF-8"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011"><Period><AdaptationSet mimeType="audio/mp4"/></Period></MPD>"""
        val b64Mpd = Base64.getEncoder().encodeToString(mpdSample.toByteArray(Charsets.UTF_8))
        val dashResponse = """
            {"data":{"audioQuality":"HI_RES_LOSSLESS","bitDepth":24,"sampleRate":96000,"manifestMimeType":"application/dash+xml","manifest":"$b64Mpd"}}
        """.trimIndent()
        val dashDecoded = HifiMusicHelper.decodeTrackResponse(dashResponse)
        assertTrue(dashDecoded is TidalDecodedManifest.DashXmlMpd)
        assertEquals("FLAC 24B", (dashDecoded as TidalDecodedManifest.DashXmlMpd).codec)
        assertEquals(2304, dashDecoded.bitrateKbps)
        assertTrue(dashDecoded.mpdXml.contains("<MPD"))

        val btsJson = """{"mimeType":"audio/flac","codecs":"flac","urls":["https://sp-ad-cf.audio.tidal.com/sample.flac"]}"""
        val b64Bts = Base64.getEncoder().encodeToString(btsJson.toByteArray(Charsets.UTF_8))
        val btsResponse = """
            {"data":{"audioQuality":"LOSSLESS","bitDepth":16,"sampleRate":44100,"manifestMimeType":"application/vnd.tidal.bts","manifest":"$b64Bts"}}
        """.trimIndent()
        val btsDecoded = HifiMusicHelper.decodeTrackResponse(btsResponse)
        assertTrue(btsDecoded is TidalDecodedManifest.DirectAudioUrl)
        assertEquals("https://sp-ad-cf.audio.tidal.com/sample.flac", (btsDecoded as TidalDecodedManifest.DirectAudioUrl).url)
        assertEquals("FLAC", btsDecoded.codec)
        assertEquals(1411, btsDecoded.bitrateKbps)

        val tracksApiSearch = """
            {"tracks":[{"trackId":"155142501534011392","title":"Get Lucky","artistNames":["Daft Punk"]}]}
        """.trimIndent()
        val parsed = HifiMusicHelper.parseHifiRestSongs(tracksApiSearch)
        assertEquals(1, parsed.size)
        assertEquals("155142501534011392", parsed[0].id)
        assertEquals("Daft Punk", parsed[0].artist)
    }

    @Test
    fun `SmartCachePolicy respects auto-clean flag, budget limit and low device storage`() {
        val mb = 1024L * 1024L
        assertEquals(80L * mb, SmartCachePolicy.budgetBytes(CachePreset.COMPACT))
        assertEquals(190L * mb, SmartCachePolicy.budgetBytes(CachePreset.BALANCED))

        // Disabled -> never auto-prunes
        assertFalse(SmartCachePolicy.shouldAutoPrune(300L * mb, 100L * mb, CachePreset.COMPACT, autoCleanEnabled = false))
        // Healthy cache & space -> keep cache intact
        assertFalse(SmartCachePolicy.shouldAutoPrune(100L * mb, 2000L * mb, CachePreset.BALANCED, autoCleanEnabled = true))
        // Exceeds 1.15x budget -> prunes
        assertTrue(SmartCachePolicy.shouldAutoPrune(120L * mb, 2000L * mb, CachePreset.COMPACT, autoCleanEnabled = true))
        // Device storage low (< 500 MB) and cache > 24 MB -> prunes
        assertTrue(SmartCachePolicy.shouldAutoPrune(40L * mb, 350L * mb, CachePreset.GENEROUS, autoCleanEnabled = true))
    }

    @Test
    fun `MediaSessionCoordinator supports playback speed, next peek and safe queue removal`() {
        val coord = MediaSessionCoordinator()
        val tracks = listOf(
            MusicTrack("1", "Track 1", "Art 1"),
            MusicTrack("2", "Track 2", "Art 2"),
            MusicTrack("3", "Track 3", "Art 3"),
        )
        coord.setQueueAndPlay(tracks, 1)

        coord.setPlaybackSpeed(1.5f)
        assertEquals(1.5f, coord.state.playbackSpeed, 0.01f)
        coord.setPlaybackSpeed(9.0f)
        assertEquals(2.5f, coord.state.playbackSpeed, 0.01f)

        assertEquals(2, coord.peekNextIndex())

        // Removing earlier item shifts currentIndex left without switching active track
        val (afterPrevRemoved, removedCurrent1) = coord.removeFromQueue(0)
        assertFalse(removedCurrent1)
        assertEquals(2, afterPrevRemoved.queue.size)
        assertEquals(0, afterPrevRemoved.currentIndex)
        assertEquals("2", afterPrevRemoved.currentTrack?.id)

        // Removing active track switches cleanly to next item
        val (afterCurRemoved, removedCurrent2) = coord.removeFromQueue(0)
        assertTrue(removedCurrent2)
        assertEquals(1, afterCurRemoved.queue.size)
        assertEquals("3", afterCurRemoved.currentTrack?.id)

        // Enqueue Next & Enqueue Last
        coord.setQueueAndPlay(tracks, 0) // playing Track 1
        val track4 = MusicTrack("4", "Track 4", "Art 4")
        val track5 = MusicTrack("5", "Track 5", "Art 5")
        val (afterNext, startNow1) = coord.enqueueNext(track4)
        assertFalse(startNow1)
        assertEquals(listOf("1", "4", "2", "3"), afterNext.queue.map { it.id })

        val (afterLast, startNow2) = coord.enqueueLast(track5)
        assertFalse(startNow2)
        assertEquals(listOf("1", "4", "2", "3", "5"), afterLast.queue.map { it.id })

        coord.updateStreamInfo("OPUS · 160KBPS", "KAIRO AUDIO · YT FALLBACK", false, hifiFallbackNote = "HiFi offline")
        assertEquals("HiFi offline", coord.state.hifiFallbackNote)
    }

    @Test
    fun `YouTubeParser parses channel browse lockupViewModel and metadata`() {
        val raw = """
            {
              "metadata": {
                "channelMetadataRenderer": {
                  "title": "Dev Channel",
                  "description": "Coding tutorials",
                  "avatar": {"thumbnails": [{"url": "https://yt3.ggpht.com/avatar.jpg"}]}
                }
              },
              "header": {
                "pageHeaderViewModel": {
                  "metadata": {
                    "contentMetadataViewModel": {
                      "metadataRows": [
                        {"metadataParts": [{"text": {"content": "@devchan"}}, {"text": {"content": "1,2 mi de inscritos"}}]}
                      ]
                    }
                  }
                }
              },
              "contents": {
                "lockupViewModel": {
                  "contentId": "abc12345678",
                  "metadata": {
                    "lockupMetadataViewModel": {
                      "title": {"content": "Kotlin Deep Dive"},
                      "metadata": {"contentMetadataViewModel": {"metadataRows": [{"metadataParts": [{"text": {"content": "10 mil"}}]}]}}
                    }
                  },
                  "contentImage": {
                    "thumbnailViewModel": {
                      "image": {"sources": [{"url": "https://i.ytimg.com/vi/abc12345678/hq720.jpg"}]},
                      "overlays": [{"thumbnailBottomOverlayViewModel": {"badges": [{"thumbnailBadgeViewModel": {"text": "12:34"}}]}}]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val detail = YouTubeParser.parseChannelBrowseJson(
            KairoJson.parseToJsonElement(raw).jsonObject,
            FollowedChannel("UC1234567890123456789012", "Fallback"),
        )
        assertEquals("Dev Channel", detail.channel.name)
        assertEquals("@devchan", detail.channel.handle)
        assertEquals("1,2 mi de inscritos", detail.subscriberText)
        assertEquals(1, detail.videos.size)
        assertEquals("abc12345678", detail.videos[0].videoId)
        assertEquals("12:34", detail.videos[0].durationText)
    }

    @Test
    fun `YtmCatalogParser parses artists, albums, and artist discography`() {
        val artistSearchJson = """
            {"contents":{"musicResponsiveListItemRenderer":{
              "navigationEndpoint":{"browseEndpoint":{"browseId":"UCRr1xG_2WIDs18a6cIiCxeA","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}},
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Daft Punk"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artista • 67 mi ouvintes"}]}}}
              ],
              "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://lh3.googleusercontent.com/x=w120-h120"}]}}}
            }}}
        """.trimIndent()
        val artists = YtmCatalogParser.parseArtists(KairoJson.parseToJsonElement(artistSearchJson).jsonObject)
        assertEquals(1, artists.size)
        assertEquals("UCRr1xG_2WIDs18a6cIiCxeA", artists[0].browseId)
        assertEquals("Daft Punk", artists[0].name)
        assertTrue(artists[0].thumbnailUrl?.contains("=w544-h544") == true)

        val albumSearchJson = """
            {"contents":{"musicResponsiveListItemRenderer":{
              "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_K8qWMWVqXGi","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}},
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Random Access Memories"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Álbum • Daft Punk • 2013"}]}}}
              ]
            }}}
        """.trimIndent()
        val albums = YtmCatalogParser.parseAlbums(KairoJson.parseToJsonElement(albumSearchJson).jsonObject)
        assertEquals(1, albums.size)
        assertEquals("MPREb_K8qWMWVqXGi", albums[0].browseId)
        assertEquals("Random Access Memories", albums[0].title)
        assertEquals("Daft Punk", albums[0].artist)
        assertEquals("2013", albums[0].yearText)
    }

    // ==================== LowRamPolicy & MediaSessionCoordinator.syncStatus ====================

    @Test
    fun lowRamPolicy_detectsLowMemoryAndScalesCachesAndTicker() {
        assertTrue(LowRamPolicy.isLowMemoryProfile(isLowRamDevice = true, totalRamBytes = 8_000_000_000L))
        assertTrue(LowRamPolicy.isLowMemoryProfile(isLowRamDevice = false, totalRamBytes = 3_000_000_000L))
        assertFalse(LowRamPolicy.isLowMemoryProfile(isLowRamDevice = false, totalRamBytes = 6_000_000_000L))
        assertFalse(LowRamPolicy.isLowMemoryProfile(isLowRamDevice = false, totalRamBytes = 0L))

        assertEquals(0.12, LowRamPolicy.imageMemoryCachePercent(lowPower = true), 0.0001)
        assertEquals(0.22, LowRamPolicy.imageMemoryCachePercent(lowPower = false), 0.0001)

        assertEquals(96L * 1024L * 1024L, LowRamPolicy.imageDiskCacheBytes(presetMaxMb = 250, lowPower = true))
        assertEquals(250L * 1024L * 1024L, LowRamPolicy.imageDiskCacheBytes(presetMaxMb = 250, lowPower = false))

        assertNull(LowRamPolicy.tickerIntervalMs(isPlaying = false, expandedPlayerVisible = true, hasSleepTimer = false, lowPower = false))
        assertEquals(1_000L, LowRamPolicy.tickerIntervalMs(isPlaying = false, expandedPlayerVisible = false, hasSleepTimer = true, lowPower = true))
        assertEquals(500L, LowRamPolicy.tickerIntervalMs(isPlaying = true, expandedPlayerVisible = true, hasSleepTimer = false, lowPower = false))
        assertEquals(750L, LowRamPolicy.tickerIntervalMs(isPlaying = true, expandedPlayerVisible = true, hasSleepTimer = false, lowPower = true))
        assertEquals(1_000L, LowRamPolicy.tickerIntervalMs(isPlaying = true, expandedPlayerVisible = false, hasSleepTimer = false, lowPower = false))
        assertEquals(1_500L, LowRamPolicy.tickerIntervalMs(isPlaying = true, expandedPlayerVisible = false, hasSleepTimer = false, lowPower = true))
    }

    @Test
    fun mediaSessionCoordinator_syncStatusPreservesPositionAndSkipsNoOp() {
        val coord = MediaSessionCoordinator()
        coord.setQueueAndPlay(
            listOf(MusicTrack(id = "t1", title = "One", artist = "Artist")),
            0,
        )
        coord.syncPlaybackMetrics(isPlaying = true, isBuffering = false, positionMs = 42_000L, durationMs = 180_000L)
        val same = coord.syncStatus(isPlaying = true, isBuffering = false, durationMs = 180_000L)
        assertTrue(same === coord.state)
        assertEquals(42_000L, same.positionMs)

        val updated = coord.syncStatus(isPlaying = false, isBuffering = true, durationMs = 185_000L)
        assertFalse(updated.isPlaying)
        assertTrue(updated.isBuffering)
        assertEquals(185_000L, updated.durationMs)
        assertEquals(42_000L, updated.positionMs)
    }

    @Test
    fun hifiMusicHelper_prioritizesMonochromeSearchAndSkipsUnplayableTracks() {
        val monoUrls = HifiMusicHelper.buildSearchUrls("https://tracks.monochrome.st", "Daft+Punk")
        assertEquals("https://tracks.monochrome.st/search/tracks?q=Daft+Punk&limit=6", monoUrls.first())

        val classicUrls = HifiMusicHelper.buildSearchUrls("https://hifi.example.org/", "Daft+Punk")
        assertEquals("https://hifi.example.org/search/?s=Daft+Punk", classicUrls.first())

        val monoPayload = """
            {"tracks":[
              {"id":"111","trackId":"111","title":"Blocked Song","artistNames":["Artist A"],"playable":false},
              {"id":"222","trackId":"222","title":"One More Time","artistNames":["Daft Punk"],"playable":true}
            ]}
        """.trimIndent()
        val parsed = HifiMusicHelper.parseHifiRestSongs(monoPayload)
        assertEquals(1, parsed.size)
        assertEquals("222", parsed[0].id)
        assertEquals("One More Time", parsed[0].title)
        assertEquals("Daft Punk", parsed[0].artist)
    }

    @Test
    fun settingsDefaultAndAnimeOfflinePolicy_behaveAsExpected() {
        assertEquals(AudioQuality.HIGH, KairoSettings().audioQuality)
        assertEquals("kairo_ep_ep_123_abc", AnimeOfflinePolicy.cacheKeyForEpisode("ep/123:abc"))

        val fhdMp4 = VideoStreamCandidate(label = "Otakulogia FHD", provider = "Otakulogia", url = "https://cdn/fhd.mp4", isHls = false)
        val sdMp4 = VideoStreamCandidate(label = "Otakulogia SD", provider = "Otakulogia", url = "https://cdn/sd.mp4", isHls = false)
        val hls = VideoStreamCandidate(label = "SFHD HLS", provider = "animesfhd", url = "https://cdn/master.m3u8", isHls = true)

        assertEquals(fhdMp4, AnimeOfflinePolicy.selectDownloadCandidate(listOf(hls, fhdMp4, sdMp4), preferDataSaver = false))
        assertEquals(sdMp4, AnimeOfflinePolicy.selectDownloadCandidate(listOf(fhdMp4, hls, sdMp4), preferDataSaver = true))
        assertNull(AnimeOfflinePolicy.selectDownloadCandidate(emptyList(), preferDataSaver = false))
    }

    @Test
    fun animesTvsAndAnimeFireHelpers_parseCatalogDetailAndStreams() {
        assertEquals("kimetsu-no-yaiba-yuukaku-hen", AnimesTvsHelper.slugify("Kimetsu no Yaiba: Yuukaku-hen!"))

        val atvsCatJson = """
            [{"id":3,"titulo":"Naruto","imagem":"https://cdn.animestvs.org/capas/3.jpg","sinopse":"Ninja","generos":"Ação, Aventura","ano":2002}]
        """.trimIndent()
        val atvsItems = AnimesTvsHelper.parseCatalog(atvsCatJson, "legendados")
        assertEquals(1, atvsItems.size)
        assertEquals("animestvs", atvsItems[0].source)
        assertEquals("legendados/naruto", atvsItems[0].sfhdSeriesId)
        assertEquals("LEG", atvsItems[0].audioMix)

        val atvsEpsJson = """
            [{"id":714530,"episodio":"Episódio 001","link_video":"https://cdn.animestvs.org/legendados/hd2/41128.mp4","tipo":"Legendado"}]
        """.trimIndent()
        val atvsEps = AnimesTvsHelper.parseEpisodes(atvsEpsJson, "LEG")
        assertEquals(1, atvsEps.size)
        assertEquals(1, atvsEps[0].number)
        assertEquals("https://cdn.animestvs.org/legendados/hd2/41128.mp4", atvsEps[0].videoUrl)

        val afSearchJson = """
            {"data":[{"id":"eU7t5IvcNKU","titles":{"BR":"Naruto"},"audio":"Dublado & Legendado","poster_src":"https://img/naruto.jpg"}]}
        """.trimIndent()
        val afItems = AnimeFireHelper.parseSearch(afSearchJson)
        assertEquals(1, afItems.size)
        assertEquals("animefire", afItems[0].source)
        assertEquals("DUB/LEG", afItems[0].audioMix)

        val afEpJson = """
            {"data":{"streams":[
              {"audio":"dublado","url":"https://akumast.net/i/abc/h.jpg","qualities":["480p"]},
              {"audio":"legendado","url":"https://akumast.net/i/def/h.jpg","qualities":["720p"]}
            ]}}
        """.trimIndent()
        val afStreams = AnimeFireHelper.parseEpisodeStreams(afEpJson, preferredAudio = "LEG")
        assertEquals(2, afStreams.size)
        assertTrue(afStreams[0].label.contains("LEG"))
        assertTrue(afStreams[0].isHls)

        assertEquals("legendados/naruto", AnimeProvider.restoreSeriesId("atvs_legendados_naruto", "animestvs"))
        assertEquals("eU7t5IvcNKU", AnimeProvider.restoreSeriesId("af_eU7t5IvcNKU", "animefire"))
        assertEquals("12345", AnimeProvider.restoreSeriesId("sfhd_12345", "sfhd"))
        assertEquals("explicit", AnimeProvider.restoreSeriesId("atvs_legendados_naruto", "animestvs", "explicit"))
    }

    @Test
    fun wpMangaHelper_parsesSearchChaptersAndReaderPages() {
        val mlSite = WpMangaHelper.siteBySource("mangalivre")!!
        val mlsSite = WpMangaHelper.siteBySource("mangaler")!!

        val searchJson = """
            [{
              "id": 147852,
              "slug": "juujika-no-rokunin",
              "link": "https://mangaler.site/manga/juujika-no-rokunin/",
              "title": {"rendered": "Juujika &#8211; no Rokunin"},
              "content": {"rendered": "<p>&#8220;Suspense&#8221; de vingan\u00e7a.</p>"},
              "_embedded": {"wp:featuredmedia": [{"source_url": "https://mangaler.site/wp-content/uploads/cover.jpg"}]}
            }]
        """.trimIndent()
        val parsedItems = WpMangaHelper.parseSearchJson(searchJson, mlsSite)
        assertEquals(1, parsedItems.size)
        assertEquals("wpmg_item__mlsite__juujika-no-rokunin", parsedItems[0].id)
        assertEquals("Juujika \u2013 no Rokunin", parsedItems[0].title)
        assertEquals("https://mangaler.site/wp-content/uploads/cover.jpg", parsedItems[0].coverUrl)
        assertEquals("\u201CSuspense\u201D de vingança.", parsedItems[0].description)

        val detailHtml = """
            <a href="https://mangalivre.blog/capitulo/solo-leveling-2-capitulo-1/">Iniciar Leitura</a>
            <a href="https://mangalivre.blog/capitulo/solo-leveling-2-capitulo-200/">Capítulo 200: Capítulo 200</a>
            <a href="https://mangalivre.blog/capitulo/solo-leveling-2-capitulo-200/">Ler</a>
            <a href="https://mangalivre.blog/capitulo/solo-leveling-2-capitulo-232-5-extra/">Capítulo 232.5: O Sexto</a>
        """.trimIndent()
        val chapters = WpMangaHelper.parseChaptersFromHtml(detailHtml, mlSite)
        assertEquals(3, chapters.size)
        assertEquals("232.5", chapters[0].number)
        assertEquals("O Sexto", chapters[0].title)
        assertEquals("mangalivre", chapters[0].source)
        assertEquals("pt-br", chapters[0].lang)
        assertEquals("200", chapters[1].number)
        assertNull(chapters[1].title)
        assertEquals("1", chapters[2].number)

        val parsedChap = WpMangaHelper.parseChapterId(chapters[0].id)
        assertEquals(mlSite, parsedChap?.first)
        assertEquals("capitulo/solo-leveling-2-capitulo-232-5-extra", parsedChap?.second)

        val readerHtml = """
            <header><img src="/wp-content/uploads/logo.png"></header>
            <div class="chapter-content">
              <img src="https://livre.xn--c5wx58dnej.online/mui/slimeread/577308/page-001.webp" />
              <img data-src="//cdn.mangalivre.blog/pages/page-002.jpg" />
              <img src="/uploads/page-003.png" />
            </div>
            <footer class="footer"><img src="https://mangalivre.blog/footer-banner.jpg" /></footer>
        """.trimIndent()
        val pages = WpMangaHelper.extractPagesFromHtml(readerHtml, mlSite.baseUrl)
        assertEquals(
            listOf(
                "https://livre.xn--c5wx58dnej.online/mui/slimeread/577308/page-001.webp",
                "https://cdn.mangalivre.blog/pages/page-002.jpg",
                "https://mangalivre.blog/uploads/page-003.png",
            ),
            pages,
        )
    }

    @Test
    fun `KairoDiagnosticLog redacts cookies and query tokens and bounds entries`() {
        KairoDiagnosticLog.clearMemory()
        val raw = "GET https://music.youtube.com/api?key=SECRET123&token=ABC SAPISID=xyz987; Cookie: foo=bar"
        val redacted = KairoDiagnosticLog.redactSecrets(raw)
        assertFalse(redacted.contains("SECRET123"))
        assertFalse(redacted.contains("ABC"))
        assertFalse(redacted.contains("xyz987"))
        assertTrue(redacted.contains("[REDACTED]"))

        assertEquals("api.mangadex.org/manga/abc", KairoDiagnosticLog.hostSummary("https://api.mangadex.org/manga/abc?limit=10"))

        repeat(150) { i ->
            KairoDiagnosticLog.record("HTTP", "event_$i", nowMs = 1_700_000_000_000L + i)
        }
        val lines = KairoDiagnosticLog.snapshotLines()
        assertEquals(120, lines.size)
        assertTrue(lines.first().contains("event_30"))
        assertTrue(lines.last().contains("event_149"))
        KairoDiagnosticLog.clearMemory()

        assertTrue(KairoSecretVault.isEncryptedEnvelope("enc_v1:abc:def"))
        assertFalse(KairoSecretVault.isEncryptedEnvelope("SAPISID=legacy_plain"))
    }

    @Test
    fun `LibraryBackupPolicy merges user data cleanly without overwriting local device downloads`() {
        val localDl = DownloadedMangaChapter(
            chapterId = "ch_local_1",
            mangaId = "mg_1",
            mangaTitle = "Local Manga",
            label = "Cap. 1",
            pageCount = 12,
            sizeBytes = 4096L,
            localDir = "/data/user/0/com.kairo.app/files/offline/manga/ch1",
        )
        val foreignDl = DownloadedMangaChapter(
            chapterId = "ch_other_phone",
            mangaId = "mg_2",
            mangaTitle = "Other Phone Manga",
            label = "Cap. 99",
            pageCount = 20,
            sizeBytes = 8192L,
            localDir = "/data/user/0/other.device/ch99",
        )
        val current = KairoLibrarySnapshot(
            favorites = listOf(FavoriteItem("fav1", ContinueMediaType.ANIME, "Local Anime")),
            followedChannels = listOf(FollowedChannel("UC1", "Canal Local")),
            downloadedChapters = listOf(localDl),
            knownContentMarkers = mapOf("anime:fav1" to "ep:5"),
        )
        val imported = KairoLibrarySnapshot(
            continueItems = listOf(ContinueItem("c2", ContinueMediaType.MANGA, "Manga 2", "Cap 10", updatedAtMs = 500L)),
            favorites = listOf(
                FavoriteItem("fav1", ContinueMediaType.ANIME, "Duplicate"),
                FavoriteItem("fav2", ContinueMediaType.MANGA, "Imported Manga"),
            ),
            followedChannels = listOf(FollowedChannel("UC2", "Canal Importado")),
            downloadedChapters = listOf(foreignDl),
            knownContentMarkers = mapOf("anime:fav1" to "ep:1", "manga:fav2" to "42"),
        )

        val envelopeJson = """
            {"formatVersion":1,"exportedAtMs":1000,"appVersion":"1.1.2","library":${
            KairoJson.encodeToString(KairoLibrarySnapshot.serializer(), imported)
        }}
        """.trimIndent()
        val decoded = LibraryBackupPolicy.decodeBackupSnapshot(envelopeJson)
        assertNotNull(decoded)

        val merged = LibraryBackupPolicy.mergeSnapshots(current, decoded!!)
        assertEquals(listOf("fav1", "fav2"), merged.favorites.map { it.id })
        assertEquals(listOf("UC1", "UC2"), merged.followedChannels.map { it.channelId })
        assertEquals(listOf("ch_local_1"), merged.downloadedChapters.map { it.chapterId })
        assertEquals("ep:5", merged.knownContentMarkers["anime:fav1"])
        assertEquals("42", merged.knownContentMarkers["manga:fav2"])
    }
}
