package com.kairo.app.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.kairo.app.KairoApplication
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.MangaProvider
import com.kairo.app.providers.MusicProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class ReleaseCheckResult(
    val targetsChecked: Int,
    val alertsCount: Int,
)

/**
 * Monitor compartilhado de novos episódios/capítulos usado tanto pelo botão manual
 * nos Ajustes quanto pelo agendamento periódico em segundo plano (`JobScheduler`).
 */
object KairoReleaseMonitor {
    private const val JOB_ID = 4101
    private const val PERIODIC_INTERVAL_MS = 12L * 60 * 60_000L

    fun syncBackgroundSchedule(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return
        }
        val alreadyScheduled = runCatching {
            scheduler.allPendingJobs.any { it.id == JOB_ID }
        }.getOrDefault(false)
        if (alreadyScheduled) return

        val info = JobInfo.Builder(
            JOB_ID,
            ComponentName(context, KairoReleaseJobService::class.java),
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setRequiresBatteryNotLow(true)
            .setPeriodic(PERIODIC_INTERVAL_MS)
            .build()
        runCatching { scheduler.schedule(info) }
            .onFailure { t -> KairoDiagnosticLog.record("RELEASE", "Falha ao agendar verificação", t) }
    }

    suspend fun checkAll(
        store: KairoStore,
        animeProvider: AnimeProvider,
        mangaProvider: MangaProvider,
        musicProvider: MusicProvider,
        notifications: KairoNotificationHelper,
    ): ReleaseCheckResult {
        val lib = store.library.value
        val known = lib.knownContentMarkers
        val markerUpdates = LinkedHashMap<String, String>()
        val alerts = ArrayList<Triple<Int, String, String>>()

        val animeFavs = lib.favorites.filter { it.mediaType == ContinueMediaType.ANIME }.take(4)
        val mangaFavs = lib.favorites.filter { it.mediaType == ContinueMediaType.MANGA }.take(4)
        val podcastSubs = lib.subscribedPodcasts.take(4)
        val targets = animeFavs.size + mangaFavs.size + podcastSubs.size
        if (targets == 0) return ReleaseCheckResult(0, 0)

        coroutineScope {
            val animeJobs = animeFavs.map { fav ->
                async {
                    val anime = AnimeItem(
                        id = fav.id,
                        source = fav.source ?: "otakulogia",
                        upstreamCid = fav.numericCid ?: 0,
                        sfhdSeriesId = AnimeProvider.restoreSeriesId(fav.id, fav.source),
                        title = fav.title,
                        posterUrl = fav.coverUrl,
                    )
                    val detail = runCatching { animeProvider.fetchAnimeDetail(anime) }.getOrNull() ?: return@async null
                    val latestEp = detail.episodes.maxByOrNull { it.number } ?: return@async null
                    val key = "anime:${fav.id}"
                    val marker = "ep:${latestEp.number}"
                    val isNew = ReleaseAlertPolicy.evaluateMarker(known, key, marker)
                    Triple(key, marker, Triple(isNew, fav.title, "Novo episódio disponível: Ep. ${latestEp.number}"))
                }
            }
            val mangaJobs = mangaFavs.map { fav ->
                async {
                    val detail = runCatching { mangaProvider.mangaDetail(fav.id, "pt-br") }.getOrNull() ?: return@async null
                    val latest = detail.chapters.maxByOrNull { it.number?.toDoubleOrNull() ?: -1.0 }
                        ?: detail.chapters.lastOrNull()
                        ?: return@async null
                    val key = "manga:${fav.id}"
                    val marker = latest.number ?: latest.id
                    val isNew = ReleaseAlertPolicy.evaluateMarker(known, key, marker)
                    Triple(key, marker, Triple(isNew, fav.title, "Novo capítulo: Cap. ${latest.number ?: latest.title}"))
                }
            }
            val podJobs = podcastSubs.map { show ->
                async {
                    val (_, eps) = runCatching { musicProvider.fetchPodcastShow(show.browseId, show) }.getOrNull()
                        ?: return@async null
                    val latest = eps.firstOrNull() ?: return@async null
                    val key = "podcast:${show.browseId}"
                    val marker = "pod:${latest.videoId}"
                    val isNew = ReleaseAlertPolicy.evaluateMarker(known, key, marker)
                    Triple(key, marker, Triple(isNew, show.title, "Novo episódio: ${latest.title}"))
                }
            }

            (animeJobs.awaitAll() + mangaJobs.awaitAll() + podJobs.awaitAll())
                .filterNotNull()
                .forEach { (key, marker, alertInfo) ->
                    markerUpdates[key] = marker
                    if (alertInfo.first) {
                        alerts.add(Triple(key.hashCode(), alertInfo.second, alertInfo.third))
                    }
                }
        }

        if (markerUpdates.isNotEmpty()) {
            store.updateKnownContentMarkers(markerUpdates)
        }
        if (store.settings.value.notifyNewReleases) {
            alerts.take(3).forEach { (id, title, msg) ->
                notifications.notifyNewRelease(id, title, msg)
            }
        }
        return ReleaseCheckResult(targetsChecked = targets, alertsCount = alerts.size)
    }
}

class KairoReleaseJobService : JobService() {
    private var scope: CoroutineScope? = null
    private var job: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext as? KairoApplication
        if (app == null || app.offlineManager.offlineMode.value || !app.store.settings.value.notifyNewReleases) {
            return false
        }
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = workerScope
        job = workerScope.launch {
            try {
                KairoReleaseMonitor.checkAll(
                    store = app.store,
                    animeProvider = app.animeProvider,
                    mangaProvider = app.mangaProvider,
                    musicProvider = app.musicProvider,
                    notifications = app.notifications,
                )
            } catch (t: Throwable) {
                KairoDiagnosticLog.record("RELEASE", "Falha na verificação em 2º plano", t)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        job?.cancel()
        scope?.cancel()
        scope = null
        return true
    }
}
