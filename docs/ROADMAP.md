# KAIRO — Roadmap (Android Nativo)

> Referência técnica dos módulos nativos: [docs/API_REFERENCE.md](API_REFERENCE.md) e [SPEC_KAIRO.md](../SPEC_KAIRO.md).

## Base Concluída (`1.0.x` — Android Kotlin + Compose + Media3)

- **Design System AMOLED & Navegação Unificada:**
  - [x] Interface `#000000` AMOLED com acentos configuráveis (`Nothing Red` / `Industrial Orange`) e tipografia `Inter` + `JetBrains Mono` + `Silkscreen`
  - [x] 4 abas diretas (`Início`, `YouTube`, `Animes & Mangás`, `Música & Podcasts`), **Omni-Search** (busca global + toque duplo na aba ativa) e **Modo Offline** em 1 toque
- **YouTube, Animes, Mangás, Música & Podcasts:**
  - [x] Feeds Atom RSS sem algoritmo + busca e streaming YouTube (`InnerTube VISIONOS/ANDROID` + `KairoYoutubeDataSource` em fatias de 512 KB), login opcional Conta Google (`SAPISIDHASH`), **Picture-in-Picture (PiP)** e botão **2º Plano**
  - [x] Catálogo e streaming de animes (**Otakulogia** + **animesfhd**, metadados **AniList**, títulos PT-BR **ani.zip**, **AniSkip**, seletor de temporadas e legendas ASS→WebVTT)
  - [x] Mangás (**MangaDex** + **KakaManga**, capas AniList/Kitsu/MangaDex, leitor **Webtoon / RTL / LTR** com prefetch +3 páginas e downloads offline)
  - [x] Música & Podcasts (**YT Music `WEB_REMIX`**, playlists locais/sincronizadas, **LRCLIB** letras sincronizadas, fila, *shuffle/repeat*, *sleep timer*, saída BT/USB/P2 e `MediaSessionService`)
- **Distribuição, Qualidade & Atualização (Fatias 1–4):**
  - [x] **Fatia 1:** Build `release` com R8/ProGuard, keystore fixo via Secrets e publicação automática de APK assinado + `.sha256` em **GitHub Releases**
  - [x] **Fatia 2:** Atualizador automático **in-app** em **Ajustes → Atualizações do App** via `GitHub Releases` + `FileProvider`
  - [x] **Fatia 3:** Suíte de testes unitários JVM para policies de atualização, chunking YouTube, sessão de mídia e parsers de Anime/Mangá/Podcasts
  - [x] **Fatia 4:** Documentação e políticas de segurança alinhadas com o app Android nativo

## Próximos Passos (Fatia 5)

- [ ] Notificações locais discretas para novos capítulos/episódios acompanhados e retomada inteligente de progresso por posição em episódios de **Podcasts**
- [ ] Aprimoramento contínuo da resiliência dos adapters e cache offline
