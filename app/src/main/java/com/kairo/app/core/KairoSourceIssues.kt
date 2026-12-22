package com.kairo.app.core

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Por que uma fonte não está respondendo. */
enum class SourceIssueKind { BLOCKED, RATE_LIMITED, UNAVAILABLE }

/** Fonte (host) em pausa até [untilMs]. Fica registrada até uma requisição àquele host dar certo. */
data class SourceIssue(
    val host: String,
    val kind: SourceIssueKind,
    val sinceMs: Long,
    val untilMs: Long,
)

/** Lançada sem fazer requisição enquanto o host está em pausa, ou quando a resposta é uma página de bloqueio. */
class SourceBlockedException(
    val host: String,
    val kind: SourceIssueKind,
    val retryAfterMs: Long,
    message: String,
) : IOException(message)

/** Reconhece páginas de verificação anti-bot devolvidas no lugar de dados. Só reconhece; nunca tenta resolver. */
object KairoBlockDetector {
    private val markers = listOf(
        "Browser verification",
        "POWBlock",
        "Just a moment",
        "Checking your browser",
        "Attention Required! | Cloudflare",
        "challenge-platform",
    )

    fun looksLikeHtml(body: String): Boolean = body.trimStart().startsWith("<")

    fun looksLikeChallenge(body: String): Boolean {
        val head = body.take(4_000).trimStart()
        return head.startsWith("<") && markers.any { head.contains(it, ignoreCase = true) }
    }

    /** `Retry-After` em segundos (data HTTP é ignorada). Resultado limitado a [minMs]..[maxMs]. */
    fun retryAfterMs(header: String?, defaultMs: Long = 30_000L, minMs: Long = 5_000L, maxMs: Long = 5 * 60_000L): Long {
        val seconds = header?.trim()?.toLongOrNull()
        return ((seconds?.times(1_000L)) ?: defaultMs).coerceIn(minMs, maxMs)
    }
}

/** Pausa por host: depois de bloqueio ou limite de requisições, o app para de insistir naquele endereço. */
class HostCooldowns(private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val map = ConcurrentHashMap<String, SourceIssue>()
    private val _issues = MutableStateFlow<Map<String, SourceIssue>>(emptyMap())
    val issues: StateFlow<Map<String, SourceIssue>> = _issues.asStateFlow()

    fun block(host: String, kind: SourceIssueKind, durationMs: Long): SourceIssue {
        val now = clock()
        val issue = SourceIssue(host.lowercase(), kind, now, now + durationMs)
        map[issue.host] = issue
        _issues.value = HashMap(map)
        return issue
    }

    /** Pausa ainda valendo para o host, ou null. */
    fun active(host: String): SourceIssue? = map[host.lowercase()]?.takeIf { it.untilMs > clock() }

    fun clear(host: String) {
        if (map.remove(host.lowercase()) != null) _issues.value = HashMap(map)
    }
}

/** Nomes e textos para mostrar ao usuário. */
object KairoSourceMessages {
    fun label(host: String): String {
        val h = host.lowercase()
        return when {
            h.endsWith("mangadex.org") || h.endsWith("mangadex.network") -> "MangaDex"
            h.endsWith("anilist.co") -> "AniList"
            h.endsWith("kitsu.io") || h.endsWith("kitsu.app") -> "Kitsu"
            h.endsWith("strem.io") -> "Cinemeta"
            else -> h.removePrefix("www.")
        }
    }

    fun userMessage(issue: SourceIssue): String {
        val name = label(issue.host)
        return when (issue.kind) {
            SourceIssueKind.BLOCKED ->
                "$name está pedindo verificação anti-bot e não abre pelo app agora. Mostrando as outras fontes."
            SourceIssueKind.RATE_LIMITED ->
                "$name limitou as requisições por um instante. O app espera um pouco antes de tentar de novo."
            SourceIssueKind.UNAVAILABLE ->
                "$name não está respondendo no momento."
        }
    }
}
