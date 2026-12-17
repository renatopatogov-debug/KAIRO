# KAIRO

App Android nativo (*Kotlin + Jetpack Compose + Media3 ExoPlayer*) **100% AMOLED (`#000000`)**, *mobile-only* e *local-first*, reunindo **YouTube**, **Animes**, **Mangás**, **Filmes & Séries (Cine)**, **Música** e **Podcasts** em uma interface minimalista sem algoritmo.

> **Distribuição:** Aplicativo independente distribuído exclusivamente via **GitHub Releases** (APKs assinados com verificação SHA-256). Não há suporte/publicação na Google Play Store por reunir módulos InnerTube, atualizador próprio (`REQUEST_INSTALL_PACKAGES`) e scrapers externos.

## Recursos principais

- **Design System AMOLED Fixo:** Preto absoluto (`#000000`), superfícies discretas (`#0B0B0D` / `#141418`), acentos configuráveis (**Nothing Red** `#D71921` ou **Industrial Orange** `#FF5500`), tipografia embarcada (`Inter`, `JetBrains Mono`, `Silkscreen`), interruptor **Offline** em pílula no topo e **Omni-Search** (Busca Global em todos os módulos + biblioteca local, acessível pelo topo ou toque duplo na aba ativa).
- **5 Abas Diretas (`Otaku · Cine · Início · YouTube · Música`):**
  - **Início:** Carrossel **"Continuar de onde parou"** (carregado localmente), áudio rápido, favoritos e visão agregada para leitura/reprodução offline.
  - **YouTube:** Barra de busca rápida no topo, canais seguidos via Atom RSS (sem algoritmo), fila pessoal, histórico, sincronização opcional com **Conta Google** (cookies cifrados localmente via Android Keystore + `SAPISIDHASH`), streaming direto via InnerTube (`VISIONOS` + fallback `ANDROID`) com **`KairoYoutubeDataSource`** em fatias de 512 KB, **PiP interno arrastável**, **PiP externo do Android** e **2º Plano** com botão de retorno para o vídeo no segundo exato.
  - **Animes & Mangás (Hub Unificado):**
    - **Animes:** Catálogo **Otakulogia** + failover paralelo PT-BR (**AnimesTVS**, **AnimeFire**, **animesfhd**), metadados **AniList**, títulos PT-BR via **ani.zip**, seletor de temporadas, filtros `LEG`/`DUB`, legendas ASS→WebVTT, **AniSkip** (Pular Abertura/Encerramento), cache offline selado (Media3 `SimpleCache`) e **PiP interno arrastável**.
    - **Mangás:** Catálogo **MangaDex** + fallback PT-BR (**MangaLivre**, **MangaLer**) + fallback EN (**KakaManga**), seleção manual de fontes no detalhe, capas AniList → Kitsu → MangaDex, leitor imersivo (**Webtoon Vertical**, **Mangá RTL**, **Ocidental LTR**) com *prefetch* (+3 páginas), controle inline de música e download offline por capítulo / em lote (*Baixar 5*).
  - **Cine:** Catálogo de filmes, séries, doramas e novelas (RedeCanais com DoH e *failover* de espelhos + fallback Plenoflu/FirePlayer por `imdbId`), metadados Cinemeta/TVMaze/Wikipedia, `DUB`/`LEG`, favoritos, progresso e downloads offline.
  - **Música & Podcasts:** Busca fixa no topo, sub-abas **`Hub` · `Playlists` · `Podcasts` · `Offline`**, playlists locais + importação **YT Music**, **Podcasts** via YT Music (`WEB_REMIX`), letras sincronizadas (**LRCLIB**), downloads offline e player em tela cheia com qualidade **Auto** por padrão e HiFi opcional.
- **Confiabilidade, Rede & Manutenção:**
  - **Persistência segura (`KairoStore`):** leitura assíncrona no startup e escrita serializada em `Dispatchers.IO`.
  - **Privacidade & Backups:** regras de backup (`backup_rules.xml` / `data_extraction_rules.xml`) excluindo sessão Google e arquivos temporários/offline; exportação e restauração manual da biblioteca em `.json` via SAF.
  - **Diagnóstico Local (Zero Telemetria):** buffer circular sanitizado de falhas de rede/providers + captura local do último crash exportáveis nos Ajustes.
  - **Alertas & Rede Inteligente:** checagem periódica em segundo plano via `JobScheduler` nativo, **DNS-over-HTTPS (Cloudflare 1.1.1.1)** isolado ao MangaDex e ao Cine e **Atualizações In-App** via **GitHub Releases** com verificação de SHA-256, origem e assinatura antes da instalação.
  - **HTTPS por padrão:** `KairoCleartextPolicy` promove `http://` para `https://` em hosts públicos; HTTP puro só para servidores locais/LAN.

## Stack & Requisitos

- **Android:** `minSdk = 26` (Android 8.0+) · `targetSdk = 35` · `compileSdk = 35`
- **Core:** Kotlin `2.0.21`, Jetpack Compose (BOM `2024.12.01`, Material 3), Coroutines, Kotlinx Serialization, DataStore Preferences, Coil 3 + OkHttp `4.12.0`, Media3 ExoPlayer `1.5.1` (`HLS`, `DASH`, `MediaSession`).

## Compilação & Releases

- **CI de desenvolvimento:** [.github/workflows/android-apk.yml](.github/workflows/android-apk.yml) executa `testDebugUnitTest`, `lintDebug` e `assembleDebug` (`KAIRO-debug-apk`).
- **Publicação de Releases:** [.github/workflows/release.yml](.github/workflows/release.yml) é disparado em tags (`1.x.x` / `v*`), valida testes/lint, assina o APK `release` com R8/ProGuard, valida com `apksigner verify` e publica `.apk` e `.sha256` direto no **GitHub Releases**.

Localmente (com JDK 17 + Android SDK instalados):

```bash
gradle testDebugUnitTest lintDebug assembleDebug
```

## Licença & Documentação

- Distribuído sob licença **GNU GPL v3** — veja [LICENSE](LICENSE).
- [Changelog](CHANGELOG.md)
- [Arquitetura & Especificação](SPEC_KAIRO.md)
- [Referência de Providers Nativos](docs/API_REFERENCE.md)
- [Roadmap](docs/ROADMAP.md)
- [Política de Segurança](SECURITY.md)
