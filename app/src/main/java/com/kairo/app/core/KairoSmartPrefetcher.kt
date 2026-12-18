package com.kairo.app.core

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.kairo.app.model.AnimeItem
import com.kairo.app.model.CineItem
import com.kairo.app.model.ContinueMediaType
import com.kairo.app.model.KairoBehaviorProfile
import com.kairo.app.model.KairoLibrarySnapshot
import com.kairo.app.model.KairoSettings
import com.kairo.app.model.KairoTab
import com.kairo.app.model.MangaItem
import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.CineProvider
import com.kairo.app.providers.MangaProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure JVM policy for 100% local, privacy-preserving habit scoring and cache/prefetch decisions.
 */
object KairoBehaviorPolicy {

    private val CONTENT_TABS = listOf(KairoTab.OTAKU, KairoTab.CINE, KairoTab.MUSIC, KairoTab.YOUTUBE)

    fun timeBucketForHour(hour24: Int): String = when (hour24) {
        in 5..11 -> "morning"
        in 12..17 -> "afternoon"
        else -> "night"
    }

    fun recordTabOpen(
        profile: KairoBehaviorProfile,
        tab: KairoTab,
        hour24: Int,
        nowMs: Long,
    ): KairoBehaviorProfile {
        val nextTabs = profile.tabOpens.toMutableMap()
        nextTabs[tab.name] = (nextTabs[tab.name] ?: 0) + 1

        val nextRecency = profile.tabRecencyMs.toMutableMap()
        nextRecency[tab.name] = nowMs

        val bucketKey = "${timeBucketForHour(hour24)}:${tab.name}"
        val nextBuckets = profile.timeBucketTabOpens.toMutableMap()
        nextBuckets[bucketKey] = (nextBuckets[bucketKey] ?: 0) + 1

        return profile.copy(
            tabOpens = nextTabs,
            tabRecencyMs = nextRecency,
            timeBucketTabOpens = nextBuckets,
            lastUpdatedMs = nowMs,
        )
    }

    fun recordCategoryOpen(
        profile: KairoBehaviorProfile,
        scope: String,
        categoryId: String,
        nowMs: Long,
    ): KairoBehaviorProfile {
        val cleanScope = scope.trim().lowercase()
        val cleanCat = categoryId.trim()
        if (cleanScope.isBlank() || cleanCat.isBlank()) return profile
        val key = "$cleanScope:$cleanCat"
        val next = profile.categoryOpens.toMutableMap()
        next[key] = (next[key] ?: 0) + 1
        return profile.copy(
            categoryOpens = next,
            lastUpdatedMs = nowMs,
        )
    }

    fun preferredCategory(profile: KairoBehaviorProfile, scope: String): String? {
        val prefix = "${scope.trim().lowercase()}:"
        return profile.categoryOpens.entries
            .asSequence()
            .filter { it.key.startsWith(prefix) }
            .maxByOrNull { it.value }
            ?.key
            ?.removePrefix(prefix)
            ?.takeIf { it.isNotBlank() }
    }

    fun rankTabsByAffinity(
        profile: KairoBehaviorProfile,
        hour24: Int,
        nowMs: Long,
    ): List<KairoTab> {
        val bucketPrefix = "${timeBucketForHour(hour24)}:"
        return CONTENT_TABS.sortedByDescending { tab ->
            val totalOpens = (profile.tabOpens[tab.name] ?: 0).toDouble()
            val bucketBonus = (profile.timeBucketTabOpens["$bucketPrefix${tab.name}"] ?: 0) * 1.5
            val lastMs = profile.tabRecencyMs[tab.name] ?: 0L
            val recencyBonus = if (lastMs > 0L) {
                val hoursAgo = ((nowMs - lastMs).coerceAtLeast(0L)) / 3_600_000.0
                8.0 / (1.0 + hoursAgo * 0.25)
            } else {
                0.0
            }
            totalOpens + bucketBonus + recencyBonus
        }
    }

    fun shouldRunPrefetch(
        smartPrefetchEnabled: Boolean,
        offlineMode: Boolean,
        isWifi: Boolean,
        videoDataSaver: Boolean,
        lowPowerMode: Boolean,
        requireWifi: Boolean = true,
    ): Boolean {
        if (!smartPrefetchEnabled || offlineMode || lowPowerMode || videoDataSaver) return false
        if (requireWifi && !isWifi) return false
        return true
    }

    fun prioritizeCoverUrls(
        continueCovers: List<String?>,
        favoriteCovers: List<String?>,
        catalogCovers: List<String?>,
        maxCount: Int = 24,
    ): List<String> {
        val seen = LinkedHashSet<String>()
        fun acceptAll(list: List<String?>) {
            for (raw in list) {
                if (seen.size >= maxCount) break
                val url = raw?.trim()
                if (!url.isNullOrBlank() && url.startsWith("http")) {
                    seen.add(url)
                }
            }
        }
        acceptAll(continueCovers)
        acceptAll(favoriteCovers)
        acceptAll(catalogCovers)
        return seen.toList()
    }

    fun protectedCachePrefixes(library: KairoLibrarySnapshot): Set<String> {
        val out = LinkedHashSet<String>()
        out.add("yt:visitor_")
        out.add("yt:potoken:")
        out.add("yt:ejs_bundle")
        out.add("otk:cats")
        library.continueItems.take(12).forEach { c ->
            c.animeCid?.takeIf { it > 0 }?.let { cid ->
                out.add("otk:detail:$cid:")
            }
            if (c.mediaType == ContinueMediaType.ANIME) {
                val aid = c.id.removePrefix("anime_")
                if (aid.isNotBlank()) {
                    out.add(aid)
                    val suffix = aid.substringAfter("_", "").ifBlank { aid.substringAfter(":", "") }
                    if (suffix.isNotBlank()) out.add("otk:detail:$suffix:")
                }
            }
            c.mangaId?.let { id ->
                out.add("md:totals:$id")
                out.add("md:item:$id")
                out.add("kaka:chapters:$id")
            }
            c.cineId?.takeIf { it.isNotBlank() }?.let { id ->
                out.add(id)
            }
        }
        library.favorites.take(15).forEach { fav ->
            out.add(fav.id)
        }
        return out
    }
}

/**
 * Coordinates low-priority, Wi-Fi-guarded disk cover pre-warming and detail pre-caching
 * strictly inside the app using local habit signals.
 */
class KairoSmartPrefetcher(
    private val context: Context,
    private val store: KairoStore,
    private val animeProvider: AnimeProvider,
    private val cineProvider: CineProvider,
    private val mangaProvider: MangaProvider,
) {
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val detailSem = Semaphore(2)
    private val coverSem = Semaphore(2)

    private val warmedCovers = ConcurrentHashMap<String, Long>()
    private val warmedDetails = ConcurrentHashMap<String, Long>()

    companion object {
        private const val COVER_COOLDOWN_MS = 30 * 60_000L
        private const val DETAIL_COOLDOWN_MS = 12 * 60_000L
        private const val MAX_TRACKED_URLS = 400

        /** Capas do topo do catálogo já estão sendo baixadas pela própria tela. */
        const val VISIBLE_CATALOG_COVERS = 8

        /** Deixa a tela pedir as imagens dela antes de o pré-carregamento entrar na fila. */
        private const val COVER_START_DELAY_MS = 2_500L

        /** Só aquece o disco: decodifica num tamanho mínimo para não gastar CPU/bateria. */
        private const val WARM_DECODE_PX = 32
    }

    fun prefetchCovers(
        continueCovers: List<String?> = emptyList(),
        favoriteCovers: List<String?> = emptyList(),
        catalogCovers: List<String?> = emptyList(),
        settings: KairoSettings,
        offlineMode: Boolean,
        isWifi: Boolean,
    ) {
        if (!KairoBehaviorPolicy.shouldRunPrefetch(
                smartPrefetchEnabled = settings.smartPrefetchEnabled,
                offlineMode = offlineMode,
                isWifi = isWifi,
                videoDataSaver = settings.videoDataSaver,
                lowPowerMode = settings.lowPowerMode,
                requireWifi = false, // prioritized small covers OK on cellular if not data-saver
            )
        ) {
            return
        }
        val cap = if (isWifi) 24 else 8
        val targets = KairoBehaviorPolicy.prioritizeCoverUrls(
            continueCovers = continueCovers,
            favoriteCovers = favoriteCovers,
            catalogCovers = catalogCovers.drop(VISIBLE_CATALOG_COVERS),
            maxCount = cap,
        )
        if (targets.isEmpty()) return

        val now = System.currentTimeMillis()
        if (warmedCovers.size > MAX_TRACKED_URLS) {
            warmedCovers.entries.removeIf { (now - it.value) > COVER_COOLDOWN_MS }
        }

        val pending = targets.filter { url ->
            val prev = warmedCovers[url]
            prev == null || (now - prev) >= COVER_COOLDOWN_MS
        }
        if (pending.isEmpty()) return
        pending.forEach { warmedCovers[it] = now }

        scope.launch {
            delay(COVER_START_DELAY_MS)
            val loader = runCatching { SingletonImageLoader.get(context) }.getOrNull() ?: return@launch
            // execute() (não enqueue()) dentro do semáforo: no máximo 2 downloads de capa de cada vez.
            for (url in pending) {
                coverSem.withPermit {
                    try {
                        val req = ImageRequest.Builder(context)
                            .data(url)
                            .size(WARM_DECODE_PX, WARM_DECODE_PX)
                            .memoryCachePolicy(CachePolicy.DISABLED)
                            .build()
                        loader.execute(req)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (_: Exception) {
                        warmedCovers.remove(url)
                    }
                }
            }
        }
    }

    fun warmupContinueDetails(
        library: KairoLibrarySnapshot,
        settings: KairoSettings,
        offlineMode: Boolean,
        isWifi: Boolean,
    ) {
        if (!KairoBehaviorPolicy.shouldRunPrefetch(
                smartPrefetchEnabled = settings.smartPrefetchEnabled,
                offlineMode = offlineMode,
                isWifi = isWifi,
                videoDataSaver = settings.videoDataSaver,
                lowPowerMode = settings.lowPowerMode,
                requireWifi = true,
            )
        ) {
            return
        }
        val topItems = library.continueItems.take(3)
        if (topItems.isEmpty()) return

        scope.launch {
            delay(1_400L) // Let foreground screen & user clicks settle first
            val now = System.currentTimeMillis()
            for (item in topItems) {
                val key = "${item.mediaType.name}:${item.id}"
                val prev = warmedDetails[key]
                if (prev != null && (now - prev) < DETAIL_COOLDOWN_MS) continue
                warmedDetails[key] = now
                detailSem.withPermit {
                    runCatching {
                        when (item.mediaType) {
                            ContinueMediaType.ANIME -> {
                                val aid = item.id.removePrefix("anime_")
                                if (aid.isBlank()) return@withPermit
                                animeProvider.fetchAnimeDetail(
                                    AnimeItem(
                                        id = aid,
                                        source = item.animeSource ?: "otakulogia",
                                        upstreamCid = item.animeCid ?: 0,
                                        sfhdSeriesId = item.animeSfhdSeriesId,
                                        title = item.title,
                                        posterUrl = item.coverUrl,
                                    ),
                                )
                            }
                            ContinueMediaType.CINE -> {
                                // Skip scraping detail HTML in background to avoid triggering Cloudflare rate limits;
                                // covers & habit catalog prefetch already handle Cine warmup safely.
                                Unit
                            }
                            ContinueMediaType.MANGA -> {
                                val mid = item.mangaId ?: return@withPermit
                                mangaProvider.mangaDetail(
                                    mangaId = mid,
                                    preferredLang = item.mangaLang ?: "pt-br",
                                    forceSource = item.mangaSource,
                                )
                            }
                            ContinueMediaType.YOUTUBE -> Unit
                        }
                    }
                }
            }
        }
    }

    fun warmupPredictedHabitTab(
        settings: KairoSettings,
        offlineMode: Boolean,
        isWifi: Boolean,
        onWarmTab: suspend (KairoTab, String?) -> Unit,
    ) {
        if (!KairoBehaviorPolicy.shouldRunPrefetch(
                smartPrefetchEnabled = settings.smartPrefetchEnabled,
                offlineMode = offlineMode,
                isWifi = isWifi,
                videoDataSaver = settings.videoDataSaver,
                lowPowerMode = settings.lowPowerMode,
                requireWifi = true,
            )
        ) {
            return
        }
        val profile = store.library.value.behaviorProfile
        if (profile.tabOpens.isEmpty()) return
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val topTab = KairoBehaviorPolicy.rankTabsByAffinity(profile, hour, System.currentTimeMillis()).firstOrNull()
            ?: return
        val prefCat = when (topTab) {
            KairoTab.CINE -> KairoBehaviorPolicy.preferredCategory(profile, "cine")
            KairoTab.OTAKU -> KairoBehaviorPolicy.preferredCategory(profile, "anime")
            else -> null
        }

        val warmKey = "tab:${topTab.name}:${prefCat.orEmpty()}"
        val now = System.currentTimeMillis()
        val prev = warmedDetails[warmKey]
        if (prev != null && (now - prev) < DETAIL_COOLDOWN_MS) return
        warmedDetails[warmKey] = now

        scope.launch {
            delay(1_800L)
            runCatching { onWarmTab(topTab, prefCat) }
        }
    }

    fun invalidateSession() {
        warmedCovers.clear()
        warmedDetails.clear()
    }
}
