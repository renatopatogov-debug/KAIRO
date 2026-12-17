# KAIRO — Roadmap (Android Nativo)

> Referência técnica dos módulos nativos: [docs/API_REFERENCE.md](API_REFERENCE.md) e [SPEC_KAIRO.md](../SPEC_KAIRO.md).

## Concluído (`1.0.x` → `1.5.x`)

- **Design System AMOLED & Navegação Unificada:**
  - [x] Interface `#000000` AMOLED (`Nothing Red` / `Industrial Orange`, `Inter` + `JetBrains Mono` + `Silkscreen`)
  - [x] 5 abas diretas (`Otaku`, `Cine`, `Início`, `YouTube`, `Música`), **Omni-Search** e **Modo Offline** em 1 toque
  - [x] **Cine** (filmes, séries, doramas e novelas) com downloads offline isolados (`1.2.5` → `1.4.3`)
  - [x] Movimento tátil, mini-player recolhível, modo de baixo consumo, fila de downloads em segundo plano e cache inteligente (`1.4.x` → `1.5.x`)
- **YouTube, Animes, Mangás, Música & Podcasts:**
  - [x] YouTube sem algoritmo (RSS + busca + `SAPISIDHASH` opcional), **PiP interno arrastável**, **PiP externo**, e áudio em **2º Plano** com retorno para o vídeo no segundo exato
  - [x] Animes multi-fonte (**Otakulogia** + **AnimesTVS** + **AnimeFire** + **animesfhd**, AniList, ani.zip, AniSkip, cache offline Media3)
  - [x] Mangás multi-fonte (**MangaDex** + **MangaLivre** + **MangaLer** + **KakaManga**, leitor Webtoon/RTL/LTR com downloads offline)
  - [x] Música & Podcasts (**YT Music `WEB_REMIX`**, Monochrome/Metrolist/Vivi, **LRCLIB**, `MediaSessionService`, retomada inteligente de podcasts)
- **Qualidade, Segurança & Resiliência (Fatias 1–5):**
  - [x] **Fatia 1–2:** Builds `release` assinadas com R8/ProGuard e atualizador in-app via **GitHub Releases**
  - [x] **Fatia 3–4:** Suíte de testes unitários JVM + contrato HTTP (`MockWebServer`), política de segurança, `LICENSE` GPL-3.0 e documentação
  - [x] **Fatia 5:** Alertas periódicos em segundo plano (`JobScheduler`), estados de erro com **Tentar Novamente**, cookies cifrados com `AndroidKeyStore`, regras de backup (`allowBackup`), escrita serializada sem corrida de I/O, diagnóstico local exportável e Backup/Restauração `.json` via SAF

## Evoluções Futuras (Opcionais)

- [ ] Zoom com pinça / duplo toque e botão de próximo capítulo no rodapé do leitor de mangá
- [ ] Marcação visual persistente de capítulos lidos e episódios assistidos em lote
- [ ] Suporte opcional ao **SponsorBlock** no player do YouTube (reaproveitando a barra do AniSkip)
