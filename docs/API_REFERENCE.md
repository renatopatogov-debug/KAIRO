# KAIRO — Referência de Providers e Core Nativo (Android)

> Todos os adapters rodam diretamente dentro do APK via `OkHttpClient` ([KairoHttpClient.kt](../app/src/main/java/com/kairo/app/core/KairoHttpClient.kt)) com DNS-over-HTTPS opcional (Cloudflare `1.1.1.1`) isolado estritamente aos domínios do MangaDex (`KairoDnsPolicy`), mantendo YouTube, Animes e Música no DNS direto do sistema.

## Mapa de Providers (`app/src/main/java/com/kairo/app/providers/`)

| Módulo | Arquivo | Fontes & Estratégia |
|---|---|---|
| **Metadados & Skip** | `AnimeMetaProviders.kt` | AniList GraphQL (`trending`, `enrich`, `recs`, `cover`, `relations`), `ani.zip` (títulos PT-BR), `AniSkip` (OP/ED), `Kitsu` (fallback capas) |
| **Animes** | `AnimeProvider.kt` | **Otakulogia** GraphQL + failover automático para **animesfhd.net** (HLS/MP4, seletor de temporadas/`versions`, conversão ASS→WebVTT e preservação de IDs 15+ dígitos como String) |
| **Mangás** | `MangaProvider.kt` | **MangaDex** (`/manga`, `/feed` paginado, `/at-home/server`) + **KakaManga** (`kakamanga.com` + `img-r1.2xstorage.com` com `Referer` e `KakaMangaHelper`) |
| **YouTube** | `YouTubeProvider.kt` | Feeds Atom RSS (`youtube.com/feeds/videos.xml?channel_id=...`), busca, playlists/histórico autenticado (`SAPISIDHASH`) e streams via **InnerTube (`VISIONOS` / `ANDROID` / `IOS` / `ANDROID_VR` / `WEB`)** + fallback **Piped / Invidious** |
| **Música & Podcasts** | `MusicProvider.kt` | **YT Music InnerTube (`WEB_REMIX`)** para faixas, playlists e **Podcasts**, adapter configurável (**Metrolist / Vivi / FastAPI**) e letras sincronizadas via **LRCLIB** |

## Core, Mídia & Atualizações (`app/src/main/java/com/kairo/app/core/`)

- `KairoStore.kt`: Persistência local-first em `filesDir/kairo_library_v1.json` + Jetpack DataStore de preferências.
- `OfflineManager.kt`: Monitoramento de rede (`ConnectivityManager`), cálculo real de espaço (`StatFs` + `filesDir/offline`), download concorrente de capítulos de mangá e faixas de áudio.
- `KairoYoutubeDataSource.kt`: `DataSource` Media3 customizado com match automático de `User-Agent` por cliente e leitura em fatias de **512 KB** (`&range=...&rn=...`) para evitar HTTP 403 e throttling em `/videoplayback`.
- `MediaManager.kt` + `KairoAudioService.kt`: `MediaSessionService` em segundo plano com Media3 `ExoPlayer` e exclusividade de foco de áudio via `MediaSessionCoordinator`.
- `GoogleAuthManager.kt`: Sessão local opcional com Conta Google via `WebView` e assinatura `SAPISIDHASH`.
- `AppUpdateManager.kt`: Verificação de versões em `GitHub Releases` (`AppUpdateVersionPolicy`), download com progresso em `cacheDir/updates/` e instalação via `FileProvider`.
