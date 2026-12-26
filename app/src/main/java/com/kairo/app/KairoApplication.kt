package com.kairo.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import com.kairo.app.core.AppUpdateManager
import com.kairo.app.core.GoogleAuthManager
import com.kairo.app.core.KairoCrashReporter
import com.kairo.app.core.KairoDevicePerformance
import com.kairo.app.core.KairoHttpClient
import com.kairo.app.core.KairoNotificationHelper
import com.kairo.app.core.KairoReleaseMonitor
import com.kairo.app.core.KairoSmartPrefetcher
import com.kairo.app.core.KairoStore
import com.kairo.app.core.LowRamPolicy
import com.kairo.app.core.MediaManager
import com.kairo.app.core.OfflineManager
import com.kairo.app.core.TomatoAuthManager
import com.kairo.app.providers.AnimeProvider
import com.kairo.app.providers.CineProvider
import com.kairo.app.providers.MangaProvider
import com.kairo.app.providers.MusicProvider
import com.kairo.app.providers.TidalAuthManager
import com.kairo.app.providers.TomatoProvider
import com.kairo.app.providers.YouTubeProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KairoApplication : Application(), SingletonImageLoader.Factory {

    lateinit var httpClient: KairoHttpClient
        private set
    lateinit var googleAuth: GoogleAuthManager
        private set
    lateinit var tomatoAuth: TomatoAuthManager
        private set
    lateinit var tidalAuth: TidalAuthManager
        private set
    lateinit var store: KairoStore
        private set
    lateinit var tomatoProvider: TomatoProvider
        private set
    lateinit var animeProvider: AnimeProvider
        private set
    lateinit var cineProvider: CineProvider
        private set
    lateinit var mangaProvider: MangaProvider
        private set
    lateinit var youtubeProvider: YouTubeProvider
        private set
    lateinit var musicProvider: MusicProvider
        private set
    lateinit var offlineManager: OfflineManager
        private set
    lateinit var smartPrefetcher: KairoSmartPrefetcher
        private set
    lateinit var mediaManager: MediaManager
        private set
    lateinit var appUpdateManager: AppUpdateManager
        private set
    lateinit var notifications: KairoNotificationHelper
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        KairoCrashReporter.install(this, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        httpClient = KairoHttpClient(this)
        googleAuth = GoogleAuthManager(this, httpClient)
        tomatoAuth = TomatoAuthManager(this, httpClient)
        tidalAuth = TidalAuthManager(this, httpClient)
        store = KairoStore(this)
        tomatoProvider = TomatoProvider(httpClient, tomatoAuth)
        animeProvider = AnimeProvider(httpClient, tomato = tomatoProvider)
        cineProvider = CineProvider(httpClient)
        mangaProvider = MangaProvider(httpClient, tomato = tomatoProvider)
        youtubeProvider = YouTubeProvider(httpClient, com.kairo.app.core.YouTubeEjsSolver(this, httpClient))
        musicProvider = MusicProvider(httpClient, youtubeProvider, tidalAuth)
        offlineManager = OfflineManager(this, store, httpClient, mangaProvider, musicProvider, animeProvider, cineProvider)
        smartPrefetcher = KairoSmartPrefetcher(this, store, animeProvider, cineProvider, mangaProvider)
        mediaManager = MediaManager(this, store, musicProvider, isWifiProvider = { offlineManager.isWifi.value })
        appUpdateManager = AppUpdateManager(this, httpClient)
        notifications = KairoNotificationHelper(this)

        var lastNotifySetting: Boolean? = null
        appScope.launch {
            store.settings.collect { cfg ->
                httpClient.dohEnabled = cfg.useDoh
                httpClient.preferIpv4 = cfg.preferIpv4
                if (lastNotifySetting != cfg.notifyNewReleases) {
                    lastNotifySetting = cfg.notifyNewReleases
                    KairoReleaseMonitor.syncBackgroundSchedule(this@KairoApplication, cfg.notifyNewReleases)
                }
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val lowPower = store.settings.value.lowPowerMode || KairoDevicePerformance.isLowEndDevice(this)
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { httpClient.okHttp }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, LowRamPolicy.imageMemoryCachePercent(lowPower))
                    .build()
            }
            .diskCache {
                val maxDiskBytes = LowRamPolicy.imageDiskCacheBytes(
                    presetMaxMb = store.settings.value.cachePreset.imageMaxMb,
                    lowPower = lowPower,
                )
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(maxDiskBytes)
                    .build()
            }
            .crossfade(!lowPower)
            .build()
    }
}
