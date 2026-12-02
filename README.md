# KAIRO

> A evolução nativa do **OtakuVerse** — mesmo DNA, novo corpo. Repo de desenvolvimento da fase "app real": ponte nativa para conexões diretas do dispositivo, fontes que banem IP de datacenter (MangaPlus), player de música/vídeo e a infraestrutura híbrida que sustenta tudo.

**Repositório de produção (PWA estável):** [OtakuVerse-netlify-src](https://github.com/renatopatogov-debug/OtakuVerse-netlify-src) → otakuversehub.netlify.app
**Este repo:** aqui o erro é permitido. Nada do que quebrar aqui derruba o site.

---

## Missão

Transformar o PWA OtakuVerse em um app Android de verdade, adotando a arquitetura híbrida:

| Camada | Responsabilidade |
|---|---|
| **Web (TWA/WebView)** | UI única, hot-update instantâneo, Cache API offline |
| **Ponte nativa (JS → Kotlin)** | HTTP sem CORS saindo do IP residencial do usuário |
| **Proxy Netlify** | Segredos (`TOMATO_TOKEN`, `GDRIVE_API_KEY`), HLS rewriting e plano B |
| **Cliente** | Estado local (`localStorage` + Cache API), sempre |

Fontes que banem datacenter (MangaPlus, Sakura, comix.to) passam a ir **direto do celular**; o que tem chave ou rewriting pesado fica no proxy.

## O que o KAIRO herdou do OtakuVerse

- **Animes:** failover Otakulogia → Tomato (1080p FHD) → animesfhd (HLS), AniSkip, PiP, autoplay do próximo EP
- **Mangás:** MangaDex + fallback KakaManga, leitor Webtoon/RTL/LTR, retomada na página exata, downloads offline com persistência
- **P2P:** GhostChat (chat E2E + arquivos) e Pure P2P Share, sinalização própria + TURN dinâmico
- **Biblioteca local-first:** favoritos/histórico em `localStorage`, export `.json`, sync QR/P2P (AES-GCM-256)
- **Arcade:** Roguelike, Spyfall, Sueca, NEXUS, Acervo Print & Play

## Roadmap

- **Fase 0 — Semente:** import do código OtakuVerse + docs (este momento)
- **Fase 1 — Casca nativa + ponte:** WebView/Capacitor, `NativeHttp`, `smartFetch()` com roteamento por fonte, pilot MangaPlus
- **Fase 2 — Player Música & Vídeo:** Media3/ExoPlayer + NewPipe Extractor, background com Foreground Service, SponsorBlock
- **Fase 3 — Consolidar:** MangaDex direto com fallback, limpeza do legado, releases via GitHub

Detalhes e critérios de aceite: [docs/ROADMAP.md](docs/ROADMAP.md)
Inventário completo de APIs: [docs/API_REFERENCE.md](docs/API_REFERENCE.md)

## Rodando (fase atual)

```bash
npm install
npm run dev
```

## Distribuição

Via GitHub Releases (APK sideload) — mesma via já usada pelo Bubblewrap. Play Store não está nos planos.
