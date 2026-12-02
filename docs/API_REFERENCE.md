# KAIRO — Referência de Providers Nativos (Android)

> Todos os adapters rodam diretamente dentro do APK via `OkHttpClient` (`KairoHttpClient.kt`) com DNS-over-HTTPS opcional (Cloudflare 1.1.1.1) e injeção automática de `User-Agent` / `Referer` por domínio, eliminando proxy intermediário e CORS.

## Mapa de Providers (`app/src/main/java/com/kairo/app/providers/`)

| Módulo | Arquivo | Fontes & Estratégia |
|---|---|---|
| **Metadados & Skip** | `AnimeMetaProviders.kt` | AniList GraphQL (`trending`, `enrich`, `recs`, `cover`, `relations`), `ani.zip` (títulos PT-BR), `AniSkip` (OP/ED), `Kitsu` (fallback capas) |
| **Animes** | `AnimeProvider.kt` | Otakulogia GraphQL + failover automático para **Tomato 1080p** (`prod-api.tomatoanimes.com` / `edge.betomato.com`) e **animesfhd.net** (HLS + conversão ASS→WebVTT + IDs 15+ dígitos preservados como String) |
| **Mangás** | `MangaProvider.kt` | MangaDex (`/manga`, `/feed` paginado até 2000 caps, `/at-home/server`) + **KakaManga** (`kakamanga.com` + `img-r1.2xstorage.com` com `Referer`) |
| **YouTube** | `YouTubeProvider.kt` | Feeds Atom RSS (`youtube.com/feeds/videos.xml?channel_id=...`), busca e resolução de streams via **InnerTube (`WEB` / `ANDROID_VR` / `IOS`)** + fallback **Piped** e **Invidious** com URL configurável |
| **Música** | `MusicProvider.kt` | Adapter configurável (**Metrolist / Vivi / FastAPI**) + **YT Music InnerTube (`WEB_REMIX`)** + fallback de áudio **Piped** |

## Armazenamento & Sessão (`app/src/main/java/com/kairo/app/core/`)

- `KairoStore.kt`: Persistência local-first em `filesDir/kairo_library_v1.json` + `DataStore` de preferências.
- `OfflineManager.kt`: Monitoramento de rede (`ConnectivityManager`), cálculo real de espaço (`StatFs` + `filesDir/offline`), download concorrente de capítulos de mangá e faixas de áudio.
- `MediaManager.kt` + `KairoAudioService.kt`: `MediaSessionService` em segundo plano com Media3 `ExoPlayer` e exclusividade de foco de áudio via `MediaSessionCoordinator`.
