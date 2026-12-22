package com.kairo.app.core

import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.CineProvider
import com.kairo.app.providers.MangaProvider
import com.kairo.app.providers.MusicProvider
import com.kairo.app.providers.YouTubeProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

data class SourceHealthResult(
    val area: String,
    val name: String,
    val ok: Boolean,
    val detail: String,
    val latencyMs: Long,
)

/**
 * Verificação sob demanda das fontes externas de Música e Cine (Ajustes → Diagnóstico).
 * Nada é enviado para fora além das próprias requisições de teste às fontes.
 */
class KairoSourceHealth(
    private val youtube: YouTubeProvider,
    private val music: MusicProvider,
    private val cine: CineProvider,
    private val manga: MangaProvider? = null,
    private val anime: AnimeProvider? = null,
) {
    private data class Probe(val area: String, val name: String, val task: suspend () -> Pair<Boolean, String>)

    suspend fun checkAll(redecanaisEndpoint: String, musicEndpoint: String): List<SourceHealthResult> {
        val probes = buildList {
            add(Probe("MÚSICA", "YouTube (cliente principal)") { youtube.probePrimaryAudioClient() })
            add(Probe("MÚSICA", "JioSaavn 320k") { music.probeJioSaavn() })
            add(Probe("MÚSICA", "SoundCloud (reserva)") { music.probeSoundCloud() })
            if (musicEndpoint.isNotBlank()) {
                add(Probe("MÚSICA", "Servidor HiFi (Add-on)") {
                    val r = music.testHifiConnection(musicEndpoint)
                    r.ok to "${r.endpointLabel} · ${r.message}"
                })
            }
            add(Probe("CINE", "RedeCanais") { cine.probeRedeCanais(redecanaisEndpoint) })
            add(Probe("CINE", "Plenoflu → vaiquecol") { cine.probePlenoflu() })
            add(Probe("CINE", "Catálogo alternativo (Cinemeta)") { cine.probeCinemeta() })
            add(Probe("CINE", "Pluto TV (grátis)") { cine.probePluto() })
            manga?.let { m ->
                add(Probe("MANGÁ", "MangaDex") { m.probeMangaDex() })
                add(Probe("MANGÁ", "Fontes alternativas") { m.probeAltMangaSources() })
            }
            anime?.let { a -> add(Probe("ANIME", "Catálogo de animes") { a.probeCatalog() }) }
        }
        val results = coroutineScope {
            probes.map { probe -> async { runProbe(probe) } }.awaitAll()
        }
        results.filterNot { it.ok }.forEach {
            KairoDiagnosticLog.record("HEALTH", "${it.area} · ${it.name}: ${it.detail}")
        }
        return results
    }

    private suspend fun runProbe(probe: Probe): SourceHealthResult {
        val start = System.currentTimeMillis()
        val outcome = try {
            withTimeoutOrNull(PROBE_TIMEOUT_MS) { probe.task() } ?: (false to "Tempo esgotado")
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            false to (e.message?.take(90) ?: e.javaClass.simpleName)
        }
        return SourceHealthResult(
            area = probe.area,
            name = probe.name,
            ok = outcome.first,
            detail = outcome.second,
            latencyMs = System.currentTimeMillis() - start,
        )
    }

    private companion object {
        const val PROBE_TIMEOUT_MS = 15_000L
    }
}
