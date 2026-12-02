# KAIRO

App Android nativo (*Kotlin + Jetpack Compose + Media3 ExoPlayer*) **100% AMOLED (`#000000`)**, *mobile-only* e *local-first*, reunindo **YouTube**, **Animes**, **Mangás** e **Música** em uma única interface minimalista sem algoritmo.

## Recursos principais

- **Design System AMOLED Fixo:** Preto absoluto (`#000000`), acentos configuráveis (**Nothing Red** `#D71921` ou **Industrial Orange** `#FF5500`), tipografia embarcada (`Inter`, `JetBrains Mono`, `Silkscreen`) e logo dot-matrix `KAIRO`.
- **5 Abas Diretas:**
  - **Início:** Carrossel **"Continuar de onde parou"** instantâneo, áudio rápido e visão agregada offline.
  - **YouTube:** Canais seguidos via Atom RSS (sem algoritmo), fila pessoal, histórico, busca via **InnerTube + fallback Piped/Invidious** (endpoint configurável nos Ajustes) e reprodução nativa em Media3 (`MergingMediaSource` / HLS).
  - **Animes:** Catálogo Otakulogia + AniList + `animesfhd`, filtros `LEG`/`DUB` e gêneros, metadados AniList + `ani.zip` (títulos PT-BR), player Media3 HLS/MP4 com **Tomato 1080p** failover, legendas ASS→WebVTT e **AniSkip** (Pular Abertura/Encerramento).
  - **Mangás:** Catálogo e filtros do MangaDex + **KakaManga** como 2ª fonte, capas com fallback AniList → Kitsu → MangaDex, leitor imersivo (**Webtoon Vertical**, **Mangá RTL**, **Ocidental LTR**) com *prefetch* silencioso (+3 páginas), controle inline de música no HUD e download offline por capítulo / em lote (*Baixar próx. 5*).
  - **Música:** Busca em **YT Music InnerTube** + endpoint customizável (**Metrolist / Vivi / FastAPI**), playlists locais, download offline e reprodução contínua em segundo plano via `MediaSessionService`.
- **MediaManager & Exclusividade de Áudio:** Iniciar um vídeo (YouTube ou Anime) pausa automaticamente a música em segundo plano mantendo fila e posição.
- **Modo Offline Inteligente + DoH:** Detecção automática de queda de rede, esmaecimento de abas sem downloads, gestão real de espaço em disco e **DNS-over-HTTPS (Cloudflare 1.1.1.1)** embutido para contornar bloqueios de operadoras.

## Compilação do APK

O workflow [.github/workflows/android-apk.yml](.github/workflows/android-apk.yml) executa automaticamente `testDebugUnitTest`, `lintDebug` e `assembleDebug`, publicando o artifact `KAIRO-debug-apk` a cada push na `main` (ou sob demanda via *Actions → Run workflow*).

Localmente (com JDK 17 + Android SDK instalados):

```bash
gradle testDebugUnitTest assembleDebug
```
