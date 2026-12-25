package com.kairo.app

import com.kairo.app.core.KairoDiagnosticLog
import com.kairo.app.core.KairoJson
import com.kairo.app.core.SavedTracksPolicy
import com.kairo.app.core.preserveUnreadableSnapshot
import com.kairo.app.core.writeFileAtomically
import com.kairo.app.model.ContinueItem
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.MusicTrack
import com.kairo.app.model.MusicPlaylist
import com.kairo.app.ui.ResumeEpisodeList
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KairoAuditRegressionTests {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `log redaction hides every secret shape`() {
        val cases = listOf(
            "Authorization: Bearer ya29.SEGREDO1" to "SEGREDO1",
            "Authorization=SAPISIDHASH 1700000000_SEGREDO2" to "SEGREDO2",
            "falha com Bearer SEGREDO3abcdef no cabeçalho" to "SEGREDO3",
            "__Secure-3PSID=SEGREDO4; path=/" to "SEGREDO4",
            "Cookie: VISITOR=1; SID=SEGREDO5" to "SEGREDO5",
            "{\"access_token\":\"SEGREDO6\",\"ok\":true}" to "SEGREDO6",
            "GET https://x.test/cb?access_token=SEGREDO7&page=2" to "SEGREDO7",
            "GET https://x.test/v?sig=SEGREDO8&lsig=SEGREDO9" to "SEGREDO9",
            "password=SEGREDO10" to "SEGREDO10",
        )
        cases.forEach { (input, secret) ->
            val out = KairoDiagnosticLog.redactSecrets(input)
            assertFalse("vazou em: $out", out.contains(secret))
        }
    }

    @Test
    fun `log redaction keeps the useful part of a message`() {
        val message = "HTTP 503 em https://api.mangadex.org/manga?limit=1&page=2"
        assertEquals(message, KairoDiagnosticLog.redactSecrets(message))
    }

    private fun track(id: String, liked: Boolean = false) =
        MusicTrack(id = id, title = id, artist = "a", isLiked = liked)

    @Test
    fun `trimming saved tracks never drops liked playlist or downloaded ones`() {
        val tracks = (1..10).map { track("t$it", liked = it == 9) }
        val library = KairoLibrarySnapshot(
            playlists = listOf(MusicPlaylist(id = "p", name = "p", trackIds = listOf("t10"))),
        )
        val kept = SavedTracksPolicy.trim(tracks, SavedTracksPolicy.protectedIds(library), max = 4)
        assertEquals(listOf("t1", "t2", "t9", "t10"), kept.map { it.id })
    }

    @Test
    fun `protected tracks beyond the limit are all kept`() {
        val tracks = (1..6).map { track("t$it", liked = true) } + track("solta")
        val kept = SavedTracksPolicy.trim(tracks, emptySet(), max = 3)
        assertEquals(6, kept.size)
    }

    @Test
    fun `unreadable library is copied aside before being replaced`() {
        val snapshot = tmp.newFile("library.json").apply { writeText("{quebrado") }
        val backup = preserveUnreadableSnapshot(snapshot, nowMs = 42L)!!
        assertEquals("library.corrupt-42.json", backup.name)
        assertEquals("{quebrado", backup.readText())
        assertNull(preserveUnreadableSnapshot(tmp.newFile("vazio.json"), nowMs = 42L))
        assertNull(preserveUnreadableSnapshot(tmp.root.resolve("nao-existe.json"), nowMs = 42L))
    }

    @Test
    fun `atomic write replaces the old file and leaves no partial`() {
        val target = tmp.newFile("0000.img").apply { writeText("velho") }
        writeFileAtomically(target, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
        assertEquals(listOf("0000.img"), tmp.root.list()!!.toList())
    }

    private data class Ep(val id: String, val number: Int)

    @Test
    fun `resume keeps the playing episode identity`() {
        val playing = Ep("antigo-2", 2)
        val same = listOf(Ep("antigo-2", 2), Ep("antigo-3", 3))
        assertEquals(same, ResumeEpisodeList.merge(same, playing, true, Ep::id, Ep::number))

        // Id salvo que não existe na lista nova: não troca o que está tocando.
        val other = listOf(Ep("novo-2", 2), Ep("novo-3", 3))
        assertNull(ResumeEpisodeList.merge(other, playing, true, Ep::id, Ep::number))

        // Sem id salvo: casa pelo número e mantém o episódio que está tocando na posição dele.
        val merged = ResumeEpisodeList.merge(other, playing, false, Ep::id, Ep::number)!!
        assertEquals(listOf("antigo-2", "novo-3"), merged.map { it.id })

        assertNull(ResumeEpisodeList.merge(listOf(Ep("x", 9)), playing, false, Ep::id, Ep::number))
    }

    @Test
    fun `continue items saved before the season field still load`() {
        val old = """{"id":"cine:1","mediaType":"CINE","title":"T","subtitle":"S"}"""
        assertNull(KairoJson.decodeFromString(ContinueItem.serializer(), old).cineSeasonNumber)
        val saved = KairoJson.decodeFromString(ContinueItem.serializer(), old).copy(cineSeasonNumber = 3)
        val reloaded = KairoJson.decodeFromString(
            ContinueItem.serializer(),
            KairoJson.encodeToString(ContinueItem.serializer(), saved),
        )
        assertTrue(reloaded.cineSeasonNumber == 3)
    }
}
