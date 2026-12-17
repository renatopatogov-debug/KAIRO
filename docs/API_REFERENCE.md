# KAIRO — Referência de Providers e Core Nativo (Android)

> Todos os adapters rodam diretamente dentro do APK via `OkHttpClient` ([KairoHttpClient.kt](../app/src/main/java/com/kairo/app/core/KairoHttpClient.kt)) com DNS-over-HTTPS opcional (Cloudflare `1.1.1.1`) isolado aos domínios bloqueados por provedores brasileiros — MangaDex e Cine (RedeCanais/Plenoflu) — via `KairoDnsPolicy`, mantendo YouTube, Animes e Música no DNS direto do sistema. Hosts públicos em `http://` são promovidos para `https://` (`KairoCleartextPolicy`).

## Mapa de Providers (`app/src/main/java/com/kairo/app/providers/`)

| Módulo | Arquivo | Fontes & Estratégia |
|---|---|---|
| **Metadados & Skip** | `AnimeMetaProviders.kt` | AniList GraphQL (`trending`, `enrich`, `recs`, `cover`, `relations`), `ani.zip` (títulos PT-BR), `AniSkip` (OP/ED), `Kitsu` (fallback capas) |
| **Animes** | `AnimeProvider.kt` | **Otakulogia** GraphQL + busca e failover paralelo PT-BR para **AnimesTVS** (`api.animestvs.org` MP4), **AnimeFire** (`api.animefire.one` HLS) e **animesfhd.net**, seletor de temporadas/`versions` e conversão ASS→WebVTT |
| **Mangás** | `MangaProvider.kt` | **MangaDex** (`/manga`, `/feed` paginado, `/at-home/server`) + fallback automático PT-BR e manual para **MangaLivre** (`mangalivre.blog`) e **MangaLer** (`mangaler.site`, `WpMangaHelper`) + fallback EN **KakaManga** (`kakamanga.com`) |
| **YouTube** | `YouTubeProvider.kt` | Feeds Atom RSS (`youtube.com/feeds/videos.xml?channel_id=...`), busca, playlists/histórico autenticado (`SAPISIDHASH`) e streams via **InnerTube (`VISIONOS` / `ANDROID` / `IOS` / `ANDROID_VR` / `WEB`)** + fallback **Piped / Invidious** |
| **Cine** | `CineProvider.kt`, `CinemetaFallback.kt` | **RedeCanais** (DoH + *failover* de espelhos, `RedeCanaisParser`) + fallback **Plenoflu → Vaiquecol (`FirePlayer`)** por `imdbId` (filmes: `/movie/{imdb}`; séries: `/tvshow/{imdb}/{t}/{e}` + `getOptions`), com **vaiquecol direto** (`embed2/…`) se o Plenoflu cair. Catálogo alternativo **Cinemeta** (`v3-cinemeta.strem.io`) quando o RedeCanais falha ou não tem o título. Metadados Cinemeta, TVMaze, iTunes BR e Wikipedia PT. Servidores superflix/streambetter/vidsrc do Plenoflu exigem captcha (Turnstile) e não são usados |
| **Música & Podcasts** | `MusicProvider.kt` | **YT Music InnerTube (`WEB_REMIX`)** para faixas, playlists e **Podcasts**, adapter configurável (**Metrolist / Vivi / FastAPI / Monochrome**) e letras sincronizadas via **LRCLIB** |

## Core, Mídia & Atualizações (`app/src/main/java/com/kairo/app/core/`)

- `KairoStore.kt`: Persistência local-first serializada (`Channel.CONFLATED` em `Dispatchers.IO`) em `filesDir/kairo_library_v1.json`, Jetpack DataStore de preferências e política de Backup/Restauração (`LibraryBackupPolicy`).
- `GoogleAuthManager.kt`: Sessão opcional com Conta Google via `WebView`, assinatura `SAPISIDHASH` e criptografia dos cookies com `AndroidKeyStore` (`KairoSecretVault`, AES-GCM).
- `KairoDiagnostics.kt`: Buffer circular local (`KairoDiagnosticLog`) com sanitização automática de segredos e registro do último crash em arquivo (`KairoCrashReporter`), sem telemetria.
- `KairoReleaseMonitor.kt`: Monitor compartilhado de novidades em animes, mangás e podcasts favoritos + agendamento periódico nativo via `JobScheduler` (`KairoReleaseJobService`).
- `OfflineManager.kt`: Monitoramento de rede (`ConnectivityManager`), cálculo de espaço (`StatFs` + `filesDir/offline`), downloads concorrentes de mangás/áudios e cache selado Media3 para episódios de anime.
- `KairoYoutubeDataSource.kt`: `DataSource` Media3 customizado com leitura em fatias de **512 KB** (`&range=...&rn=...`).
- `MediaManager.kt` + `KairoAudioService.kt`: `MediaSessionService` em segundo plano com Media3 `ExoPlayer` e exclusividade de foco de áudio via `MediaSessionCoordinator`.
- `AppUpdateManager.kt`: Verificação de versões em `GitHub Releases` (`AppUpdateVersionPolicy`), validação de origem, SHA-256 e assinatura do APK e instalação via `FileProvider`.
