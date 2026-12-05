# KAIRO

App Android nativo (*Kotlin + Jetpack Compose + Media3 ExoPlayer*) **100% AMOLED (`#000000`)**, *mobile-only* e *local-first*, reunindo **YouTube**, **Animes**, **Mangás**, **Música** e **Podcasts** em uma interface minimalista sem algoritmo.

## Recursos principais

- **Design System AMOLED Fixo:** Preto absoluto (`#000000`), superfícies discretas (`#0B0B0D` / `#141418`), acentos configuráveis (**Nothing Red** `#D71921` ou **Industrial Orange** `#FF5500`), tipografia embarcada (`Inter`, `JetBrains Mono`, `Silkscreen`), interruptor **Offline** em pílula no topo e **Omni-Search** (Busca Global nos 4 módulos + biblioteca local, acessível pelo topo ou toque duplo na aba ativa).
- **4 Abas Diretas:**
  - **Início:** Carrossel **"Continuar de onde parou"**, áudio rápido, favoritos e visão agregada para leitura/reprodução offline.
  - **YouTube:** Barra de busca rápida no topo (`Buscar` em destaque), canais seguidos via Atom RSS (sem algoritmo), fila pessoal, histórico, sincronização opcional com **Conta Google** (`SAPISIDHASH` para inscrições, histórico e Assistir Mais Tarde), streaming direto via InnerTube (`VISIONOS` + fallback `ANDROID`) com **`KairoYoutubeDataSource`** em fatias de 512 KB, **Picture-in-Picture (PiP)** e botão **2º Plano** (transfere o áudio para o player em segundo plano).
  - **Animes & Mangás (Hub Unificado):**
    - **Animes:** Catálogo **Otakulogia** + **animesfhd** com metadados **AniList** e títulos PT-BR via **ani.zip**, seletor de **Temporadas** (Otakulogia e `versions` do SFHD), filtros `LEG`/`DUB`, ordenação e blocos de episódios, legendas ASS→WebVTT, **AniSkip** (Pular Abertura/Encerramento) e gaveta de episódios dentro do player.
    - **Mangás:** Catálogo e filtros **MangaDex** + **KakaManga** (com contagem automática quando PT-BR está incompleto), capas com fallback AniList → Kitsu → MangaDex, filtro rápido/ordenação/blocos de capítulos, leitor imersivo (**Webtoon Vertical**, **Mangá RTL**, **Ocidental LTR**) com *prefetch* (+3 páginas), controle inline de música, seletor de capítulos dentro do leitor e download offline por capítulo / em lote (*Baixar 5*).
  - **Música & Podcasts:** Barra de busca fixa no topo, sub-abas **`Hub` · `Playlists` · `Podcasts` · `Offline`**, playlists locais + sincronização/importação do **YT Music** (com ou sem Conta Google), **Podcasts** via YT Music (`WEB_REMIX`) com tópicos, inscrições locais e páginas de programas, downloads offline e player em tela cheia com disco/capa responsiva, letras sincronizadas (**LRCLIB**), régua tátil de progresso, fila, *shuffle/repeat*, *sleep timer*, saída de áudio (BT/USB/P2) e reprodução contínua via `MediaSessionService`.
- **Exclusividade de Áudio, Rede Inteligente & Auto-Update:** Iniciar um vídeo pausa automaticamente a música em segundo plano; **DNS-over-HTTPS (Cloudflare 1.1.1.1)** isolado estritamente ao MangaDex (`KairoDnsPolicy`), mantendo YouTube, Música e Animes no DNS direto do sistema para evitar bloqueios HTTP 403; e **Atualizações do App** integradas em **Ajustes** consultando e instalando novas versões assinadas direto do **GitHub Releases**.

## Stack & Requisitos

- **Android:** `minSdk = 26` (Android 8.0+) · `targetSdk = 35` · `compileSdk = 35`
- **Core:** Kotlin, Jetpack Compose (Material 3), Coroutines, Kotlinx Serialization, DataStore Preferences, Coil 3 + OkHttp, Media3 ExoPlayer `1.5.1` (`HLS`, `DASH`, `MediaSession`).

## Compilação & Releases

- **CI de desenvolvimento:** [.github/workflows/android-apk.yml](.github/workflows/android-apk.yml) executa `testDebugUnitTest`, `lintDebug`, `assembleDebug` (`KAIRO-debug-apk`) e, quando os secrets de assinatura estão configurados, compila e verifica o APK `release`.
- **Publicação de Releases:** [.github/workflows/release.yml](.github/workflows/release.yml) é disparado em tags de versão (`v*`), valida testes/lint, assina o APK `release` com chave fixa + R8/ProGuard, valida com `apksigner verify` e publica o `.apk` e o checksum `.sha256` direto no **GitHub Releases**.

Localmente (com JDK 17 + Android SDK instalados):

```bash
gradle testDebugUnitTest lintDebug assembleDebug
```

## Documentação & Segurança

- [Arquitetura & Especificação](SPEC_KAIRO.md)
- [Referência de Providers Nativos](docs/API_REFERENCE.md)
- [Roadmap](docs/ROADMAP.md)
- [Política de Segurança](SECURITY.md)
