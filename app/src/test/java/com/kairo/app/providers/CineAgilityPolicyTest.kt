package com.kairo.app.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class CineAgilityPolicyTest {

    @Test
    fun `prioritizeMirrors skips mirrors in cooldown and falls back to full list if all cooled down`() {
        val mirrors = listOf("https://a.example", "https://b.example", "https://c.example")
        val now = 1_000_000L

        val partial = RedeCanaisMirrorPolicy.prioritizeMirrors(
            candidates = mirrors,
            failedUntilMs = mapOf(
                "https://a.example" to (now + 60_000L),
                "https://c.example" to (now - 1_000L), // expirado
            ),
            nowMs = now,
        )
        assertEquals(listOf("https://b.example", "https://c.example"), partial)

        val allFailed = RedeCanaisMirrorPolicy.prioritizeMirrors(
            candidates = mirrors,
            failedUntilMs = mirrors.associateWith { now + 60_000L },
            nowMs = now,
        )
        assertEquals(mirrors, allFailed)
    }

    @Test
    fun `raceFirstMatching returns fastest valid winner and cancels slower tasks immediately`() = runBlocking {
        val slowCancelled = AtomicBoolean(false)
        val start = System.currentTimeMillis()
        val winner = RedeCanaisMirrorPolicy.raceFirstMatching(
            tasks = listOf(
                suspend {
                    try {
                        delay(5_000L)
                        "slow"
                    } catch (c: CancellationException) {
                        slowCancelled.set(true)
                        throw c
                    }
                },
                suspend {
                    delay(20L)
                    "" // rejeitado por accept
                },
                suspend {
                    delay(60L)
                    "fast-valid"
                },
            ),
            accept = { it.isNotBlank() },
        )
        val elapsed = System.currentTimeMillis() - start

        assertEquals("fast-valid", winner)
        assertTrue("tarefa lenta deve ser cancelada ao vencer", slowCancelled.get())
        assertTrue("corrida deve encerrar rápido (levou ${elapsed}ms)", elapsed < 1_500L)
    }

    @Test
    fun `raceFirstMatching returns null when all tasks fail or return rejected values`() = runBlocking {
        val winner = RedeCanaisMirrorPolicy.raceFirstMatching<String?>(
            tasks = listOf(
                suspend { throw IllegalStateException("timeout") },
                suspend { null },
                suspend { "" },
            ),
            accept = { !it.isNullOrBlank() },
        )
        assertNull(winner)
    }

    @Test
    fun `embed gateway and mirror budgets stay tightly bounded for agile playback`() {
        assertTrue(EmbedGatewayHelper.GLOBAL_TIMEOUT_MS <= 4_000L)
        assertTrue(EmbedGatewayHelper.PER_GATEWAY_TIMEOUT_MS <= EmbedGatewayHelper.GLOBAL_TIMEOUT_MS)
        assertTrue(RedeCanaisMirrorPolicy.REQUEST_TIMEOUT_MS <= 6_000L)
        assertTrue(RedeCanaisMirrorPolicy.PLUTO_SEARCH_TIMEOUT_MS <= 2_500L)
        assertTrue(RedeCanaisMirrorPolicy.IMDB_RESOLVE_TIMEOUT_MS <= 3_500L)
    }
}
