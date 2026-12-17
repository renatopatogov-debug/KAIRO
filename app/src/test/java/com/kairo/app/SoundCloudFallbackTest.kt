package com.kairo.app

import com.kairo.app.model.CineItem
import com.kairo.app.providers.CinemetaFallback
import com.kairo.app.providers.SoundCloudFallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundCloudFallbackTest {

    private fun track(
        title: String,
        user: String,
        durationMs: Long,
        fullMs: Long = durationMs,
        policy: String = "ALLOW",
        publisherArtist: String? = null,
        transcodings: String = """
            {"url":"https://api-v2.soundcloud.com/media/soundcloud:tracks:1/a/stream/hls","preset":"aac_160k","snipped":false,
             "format":{"protocol":"hls","mime_type":"audio/mp4; codecs=\"mp4a.40.2\""}},
            {"url":"https://api-v2.soundcloud.com/media/soundcloud:tracks:1/b/stream/hls","preset":"opus_0_0","snipped":false,
             "format":{"protocol":"hls","mime_type":"audio/ogg; codecs=\"opus\""}}
        """.trimIndent(),
    ): String = """
        {"title":"$title","duration":$durationMs,"full_duration":$fullMs,"policy":"$policy","streamable":true,
         "track_authorization":"auth123","user":{"username":"$user"},
         "publisher_metadata":${publisherArtist?.let { "{\"artist\":\"$it\"}" } ?: "null"},
         "media":{"transcodings":[$transcodings]}}
    """.trimIndent()

    private fun search(vararg tracks: String) = """{"collection":[${tracks.joinToString(",")}]}"""

    @Test
    fun `picks the full original track and skips previews, remixes and wrong durations`() {
        val raw = search(
            track("Bohemian Rhapsody (Remix)", "dj x", 354_000),
            track("Queen - Bohemian Rhapsody", "preview acc", 30_000, fullMs = 354_000),
            track("Queen - Bohemian Rhapsody (Live Aid)", "fan", 352_000),
            track("Queen - Bohemian Rhapsody full album", "compilation", 3_600_000),
            track("Queen - Bohemian Rhapsody", "rizky.rilos", 352_000),
        )
        val pick = SoundCloudFallback.pickBestTrack(raw, "Bohemian Rhapsody", "Queen", 354L)
        assertNotNull(pick)
        assertEquals("Queen - Bohemian Rhapsody", pick!!.title)
        assertTrue(pick.isHls)
        assertEquals(160, pick.bitrateKbps)
        assertEquals("application/x-mpegURL", pick.mimeType)
        assertEquals(
            "https://api-v2.soundcloud.com/media/soundcloud:tracks:1/a/stream/hls?client_id=CID&track_authorization=auth123",
            SoundCloudFallback.streamRequestUrl(pick, "CID"),
        )
    }

    @Test
    fun `accents and artist from uploader or publisher metadata still match`() {
        val raw = search(track("Leão (Solo)", "Larissa", 164_000, publisherArtist = "Marília Mendonça"))
        assertNotNull(SoundCloudFallback.pickBestTrack(raw, "Leão", "Marília Mendonça", 166L))

        val wrongArtist = search(track("Leão", "outro cantor", 164_000))
        assertNull(SoundCloudFallback.pickBestTrack(wrongArtist, "Leão", "Marília Mendonça", 166L))
    }

    @Test
    fun `no match without known duration, blocked policy or only opus streams`() {
        val ok = search(track("Queen - Bohemian Rhapsody", "u", 354_000))
        assertNull(SoundCloudFallback.pickBestTrack(ok, "Bohemian Rhapsody", "Queen", 0L))
        assertNull(SoundCloudFallback.pickBestTrack(search(track("Queen - Bohemian Rhapsody", "u", 354_000, policy = "BLOCK")), "Bohemian Rhapsody", "Queen", 354L))
        val opusOnly = track(
            "Queen - Bohemian Rhapsody", "u", 354_000,
            transcodings = """{"url":"https://api-v2.soundcloud.com/x","preset":"opus_0_0","snipped":false,"format":{"protocol":"hls","mime_type":"audio/ogg; codecs=\"opus\""}}""",
        )
        assertNull(SoundCloudFallback.pickBestTrack(search(opusOnly), "Bohemian Rhapsody", "Queen", 354L))
        assertNull(SoundCloudFallback.pickBestTrack("not json", "a", "b", 100L))
    }

    @Test
    fun `client id and stream url parsing`() {
        assertEquals("7TU25ksePHAUljYcNwlDpH2HcSuW6ILQ", SoundCloudFallback.extractClientId("""a={client_id:"7TU25ksePHAUljYcNwlDpH2HcSuW6ILQ",env:"p"}"""))
        assertNull(SoundCloudFallback.extractClientId("nothing here"))
        assertEquals(
            listOf("https://a-v2.sndcdn.com/assets/55-2501c192.js"),
            SoundCloudFallback.scriptUrls("""<script crossorigin src="https://a-v2.sndcdn.com/assets/55-2501c192.js"></script>"""),
        )
        assertEquals("https://playback.media-streaming.soundcloud.cloud/x/playlist.m3u8", SoundCloudFallback.parseStreamUrl("""{"url":"https://playback.media-streaming.soundcloud.cloud/x/playlist.m3u8"}"""))
        assertNull(SoundCloudFallback.parseStreamUrl("""{"url":"http://insecure/x"}"""))
    }

    @Test
    fun `Cinemeta title maps to RedeCanais by exact year`() {
        fun card(id: String, title: String, year: Int?) = CineItem(id = id, title = title, pageUrl = "https://www.redecanais.ca/x_$id.html", year = year)
        val cards = listOf(card("rc_a", "Louca Obsessão (1975)", 1975), card("rc_b", "Louca Obsessão (Dublado)", 1990))
        assertEquals("rc_b", CinemetaFallback.pickRedeCanaisMatch(cards, 1990)?.id)
        assertNull(CinemetaFallback.pickRedeCanaisMatch(cards, 2001))
        assertNull(CinemetaFallback.pickRedeCanaisMatch(cards, null))
    }
}
