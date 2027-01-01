package com.kairo.app.providers

import com.kairo.app.core.KairoBlockDetector
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.SourceIssueKind
import com.kairo.app.model.VideoStreamCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI

/**
 * FONTE ALTERNATIVA de vídeo (fallback only): cadeia de gateways de embed endereçados por
 * IMDb ID (filmes) e IMDb + temporada + episódio (séries). Entra DEPOIS de RedeCanais e Plenoflu.
 *
 * Os players desses gateways montam stream via JavaScript; por HTTP puro a gente aproveita o
 * que está estático no HTML/JSON do embed (.m3u8/.mp4). Host que manda verificação anti-bot entra
 * em pausa (HostCooldowns) e é pulado — nunca resolvemos captcha.
 * Para trocar/adicionar gateways, edite GATEWAYS abaixo (sites caem e migram com frequência).
 */
object EmbedGatewayHelper {

    private const val BLOCK_COOLDOWN_MS = 2 * 60_000L
    internal const val GLOBAL_TIMEOUT_MS = 3_500L
    internal const val PER_GATEWAY_TIMEOUT_MS = 3_200L

    internal data class Gateway(
        val name: String,
        val movie: (imdbId: String) -> String,
        val series: (imdbId: String, season: Int, episode: Int) -> String,
    )

    internal val GATEWAYS = listOf(
        Gateway(
            "superflixapi.today",
            movie = { id -> "https://superflixapi.today/filme/$id" },
            series = { id, s, e -> "https://superflixapi.today/serie/$id/$s/$e" },
        ),
        Gateway(
            "vidsrc.sh",
            movie = { id -> "https://vidsrc.sh/embed/movie?imdb=$id&ds_lang=pt" },
            series = { id, s, e -> "https://vidsrc.sh/embed/tv?imdb=$id&season=$s&episode=$e&ds_lang=pt" },
        ),
        Gateway(
            "cinesrc.st",
            movie = { id -> "https://cinesrc.st/embed/movie/$id" },
            series = { id, s, e -> "https://cinesrc.st/embed/tv/$id/$s/$e" },
        ),
    )

    private val MEDIA_REGEX = Regex(
        """https?://[^\s"'<>\\]+\.(?:m3u8|mp4)(?:\?[^\s"'<>\\]*)?""",
        setOf(RegexOption.IGNORE_CASE),
    )

    private val AD_HINTS = listOf(
        "/ads/", "vast", "preroll", "doubleclick", "googlesyndication",
        "adserver", "2mdn.net", "imasdk", "googleads", "popads", "propellerads",
    )

    fun extractMediaUrls(html: String): List<String> {
        val unescaped = html.replace("\\/", "/")
        return MEDIA_REGEX.findAll(unescaped)
            .map { it.value.trimEnd(',', ';', '\'', ')', ']') }
            .filter { u ->
                if (u.isBlank()) return@filter false
                val lower = u.lowercase()
                AD_HINTS.none { lower.contains(it) }
            }
            .distinct()
            .toList()
    }

    suspend fun resolve(
        http: KairoHttpClient,
        imdbId: String,
        isMovie: Boolean,
        season: Int,
        episode: Int,
    ): List<VideoStreamCandidate> = withContext(Dispatchers.IO) {
        val cleanId = imdbId.trim()
        if (!cleanId.startsWith("tt")) return@withContext emptyList()
        // Roda todos os gateways em paralelo com teto global curto para nunca travar o fallback do player.
        val lists = withTimeoutOrNull(GLOBAL_TIMEOUT_MS) {
            coroutineScope {
                GATEWAYS.map { gw ->
                    async {
                        val url = if (isMovie) {
                            gw.movie(cleanId)
                        } else {
                            gw.series(cleanId, season.coerceAtLeast(1), episode.coerceAtLeast(1))
                        }
                        val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("").ifBlank { gw.name }
                        val html = try {
                            // Usa okHttp com DoH e HostCooldowns (operadoras BR bloqueiam o DNS desses gateways).
                            http.getText(
                                url,
                                headers = mapOf(
                                    "User-Agent" to KairoHttpClient.BROWSER_UA,
                                    "Referer" to "https://www.google.com/",
                                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                                    "Accept-Language" to "pt-BR,pt;q=0.9,en;q=0.8",
                                ),
                                timeoutMs = PER_GATEWAY_TIMEOUT_MS,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            return@async emptyList<VideoStreamCandidate>()
                        }
                        if (html.isBlank()) return@async emptyList<VideoStreamCandidate>()
                        if (KairoBlockDetector.looksLikeChallenge(html)) {
                            http.cooldowns.block(host, SourceIssueKind.BLOCKED, BLOCK_COOLDOWN_MS)
                            return@async emptyList<VideoStreamCandidate>()
                        }
                        extractMediaUrls(html).map { u ->
                            val isHls = u.lowercase().contains(".m3u8")
                            VideoStreamCandidate(
                                label = "Gateway · ${gw.name} · ${if (isHls) "HLS" else "MP4"}",
                                provider = gw.name,
                                url = u,
                                headers = mapOf(
                                    "Referer" to "https://${gw.name}/",
                                    "User-Agent" to KairoHttpClient.BROWSER_UA,
                                ),
                                isHls = isHls,
                            )
                        }
                    }
                }.awaitAll()
            }
        }.orEmpty()
        val out = LinkedHashMap<String, VideoStreamCandidate>()
        for (batch in lists) {
            for (cand in batch) {
                out.putIfAbsent(cand.url, cand)
            }
        }
        out.values.toList()
    }
}
