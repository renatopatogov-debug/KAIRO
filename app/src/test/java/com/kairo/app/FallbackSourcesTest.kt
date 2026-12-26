package com.kairo.app

import com.kairo.app.providers.EmbedGatewayHelper
import com.kairo.app.providers.TidalDirectHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class FallbackSourcesTest {

    @Test
    fun `tidal device auth parses camelCase and falls back to snake_case`() {
        val camel = """
            {"deviceCode":"dev-1","userCode":"ABCD-1234","verificationUri":"link.tidal.com/ABCD-1234","expiresIn":300,"interval":5}
        """.trimIndent()
        val parsedCamel = TidalDirectHelper.parseDeviceAuth(camel, nowMs = 1_000L)
        assertNotNull(parsedCamel)
        assertEquals("dev-1", parsedCamel!!.deviceCode)
        assertEquals("ABCD-1234", parsedCamel.userCode)
        assertEquals("https://link.tidal.com/ABCD-1234", parsedCamel.verificationUrl)
        assertEquals(5, parsedCamel.intervalSec)
        assertEquals(301_000L, parsedCamel.expiresAtMs)

        val snake = """
            {"device_code":"dev-2","user_code":"WXYZ","verification_uri_complete":"https://link.tidal.com/WXYZ","expires_in":120,"interval":1}
        """.trimIndent()
        val parsedSnake = TidalDirectHelper.parseDeviceAuth(snake, nowMs = 2_000L)
        assertNotNull(parsedSnake)
        assertEquals("dev-2", parsedSnake!!.deviceCode)
        assertEquals(3, parsedSnake.intervalSec)
        assertEquals(122_000L, parsedSnake.expiresAtMs)

        val insecure = """{"deviceCode":"d","userCode":"u","verificationUri":"http://insecure.example/x"}"""
        assertNull(TidalDirectHelper.parseDeviceAuth(insecure))
    }

    @Test
    fun `tidal token response parses user object and string safely`() {
        val objUser = """{"access_token":"tok1","refresh_token":"ref1","expires_in":3600,"countryCode":"BR","user":{"userId":42}}"""
        val s1 = TidalDirectHelper.parseTokenResponse(objUser, nowMs = 0L)
        assertNotNull(s1)
        assertEquals("tok1", s1!!.accessToken)
        assertEquals("42", s1.userId)
        assertEquals("BR", s1.countryCode)

        val objWithoutId = """{"access_token":"tok2","user":{"name":"demo"}}"""
        val s2 = TidalDirectHelper.parseTokenResponse(objWithoutId, nowMs = 0L)
        assertNotNull(s2)
        assertEquals("", s2!!.userId)
    }

    @Test
    fun `tidal search reads top-level items and nested tracks items`() {
        val topLevel = """
            {"items":[
              {"id":10,"title":"Song A","duration":200,"artist":{"name":"Artist X"}},
              {"id":20,"title":"Song A (Extended)","duration":420,"artist":{"name":"Artist X"}}
            ]}
        """.trimIndent()
        assertEquals("10", TidalDirectHelper.pickBestTrack(topLevel, "Song A", "Artist X", 202L)?.id)

        val nested = """{"tracks":{"items":[{"id":99,"title":"Song B","duration":180,"artist":{"name":"Artist Y"}}]}}"""
        assertEquals("99", TidalDirectHelper.pickBestTrack(nested, "Song B", "Artist Y", 180L)?.id)
        assertNull(TidalDirectHelper.pickBestTrack(topLevel, "Unrelated", "Nobody", 200L))
    }

    @Test
    fun `tidal playback decoder handles BTS XML, BTS JSON and DASH MPD`() {
        val btsXml = """<Manifest><AudioTrack><mimeType>audio/flac</mimeType><urls><url>https://cdn.example/a.flac</url></urls></AudioTrack></Manifest>"""
        val btsXmlPayload = """{"audioQuality":"LOSSLESS","manifestMimeType":"application/vnd.tidal.bts+xml","manifest":"${Base64.getEncoder().encodeToString(btsXml.toByteArray())}"}"""
        val r1 = TidalDirectHelper.decodePlaybackInfo(btsXmlPayload)
        assertNotNull(r1)
        assertEquals("https://cdn.example/a.flac", r1!!.url)
        assertEquals("audio/flac", r1.mimeType)
        assertNull(r1.inlineDashMpdXml)

        val btsJson = """{"mimeType":"audio/flac","codecs":"flac","urls":["https://cdn.example/b.flac"]}"""
        val btsJsonPayload = """{"audioQuality":"LOSSLESS","manifestMimeType":"application/vnd.tidal.bts","manifest":"${Base64.getEncoder().encodeToString(btsJson.toByteArray())}"}"""
        val r2 = TidalDirectHelper.decodePlaybackInfo(btsJsonPayload)
        assertNotNull(r2)
        assertEquals("https://cdn.example/b.flac", r2!!.url)

        val mpd = """<?xml version="1.0"?><MPD><Period/></MPD>"""
        val mpdPayload = """{"audioQuality":"HI_RES_LOSSLESS","manifestMimeType":"application/dash+xml","manifest":"${Base64.getEncoder().encodeToString(mpd.toByteArray())}"}"""
        val r3 = TidalDirectHelper.decodePlaybackInfo(mpdPayload)
        assertNotNull(r3)
        assertTrue(r3!!.inlineDashMpdXml!!.contains("<MPD"))
        assertEquals("application/dash+xml", r3.mimeType)

        val highBtsJson = """{"mimeType":"audio/mp4","codecs":"mp4a.40.2","urls":["https://cdn.example/c.m4a"]}"""
        val highPayload = """{"audioQuality":"HIGH","manifestMimeType":"application/vnd.tidal.bts","manifest":"${Base64.getEncoder().encodeToString(highBtsJson.toByteArray())}"}"""
        val r4 = TidalDirectHelper.decodePlaybackInfo(highPayload)
        assertNotNull(r4)
        assertEquals("AAC", r4!!.codec)
        assertEquals(320, r4.bitrateKbps)
        assertEquals("audio/mp4", r4.mimeType)
    }

    @Test
    fun `tidal maskClientId handles blank, short and long ids`() {
        assertEquals("", TidalDirectHelper.maskClientId(""))
        assertEquals("ab…", TidalDirectHelper.maskClientId("abcd1234"))
        assertEquals("abcd…wxyz", TidalDirectHelper.maskClientId("abcdef123456wxyz"))
    }

    @Test
    fun `embed gateway extracts media urls, unescapes slashes, filters ads and keeps scheme`() {
        val html = """
            <script>
              var a = "https:\/\/cdn.example\/hls\/master.m3u8?token=1";
              var b = "http://legacy.example/video.mp4";
              var c = "https://doubleclick.net/ads/preroll.mp4";
              var d = "https://cdn.example/hls/master.m3u8?token=1";
            </script>
        """.trimIndent()
        val urls = EmbedGatewayHelper.extractMediaUrls(html)
        assertEquals(
            listOf(
                "https://cdn.example/hls/master.m3u8?token=1",
                "http://legacy.example/video.mp4",
            ),
            urls,
        )
    }
}
