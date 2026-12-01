# OtakuVerse

Hub pessoal desenvolvido para reunir **animes**, **mangás** e um **arcade de jogos e utilitários P2P** em uma única interface PWA rápida, responsiva e *local-first*.

**Acesse online:** [otakuversehub.netlify.app](https://otakuversehub.netlify.app)

---

## O que tem no projeto

- **Animes:**
  - Catálogo completo, busca unificada e filtros por gênero/áudio (**LEG** / **DUB**).
  - Enriquecimento automático com notas do AniList, títulos localizados em pt-BR (`ani.zip`), trailer e recomendações diretas.
  - Player com failover entre **Otakulogia (SD/HD/FHD)**, **Tomato (1080p FHD)** e **animesfhd (HLS via `hls.js`)**, pular abertura/encerramento (AniSkip — atalho `S`), velocidade (`1x`–`2x`), PiP, atalhos de teclado (`Espaço`/`K`, `J`/`L` ou `←`/`→`, `F`, `M`), duplo-toque lateral no celular, botão **Próximo EP** com autoplay opcional (5s) e memória de fonte por obra.
  - Fontes alternativas de busca/player com isolamento em `sandbox` contra pop-ups no embed secundário.
- **Mangás:**
  - Catálogo popular e busca avançada (MangaDex) com filtros combináveis de **Status**, **Demografia** e **Ordenação**, mais fallback de capítulos via KakaManga.
  - Leitor com modos **Webtoon (vertical contínuo)**, **Mangá (RTL)** e **Ocidental (LTR)**, ajuste de largura, **Modo Foco / Imersivo** (`H`), retomada na **página exata** lida (`Pág. X / Y`), barra deslizante de página e prefetch inteligente das próximas páginas/capítulo.
  - **Downloads offline** individuais ou em lote (*"Baixar próximos 5"*) com proteção de persistência (`navigator.storage.persist()`) no PWA.
- **Biblioteca, Busca Instantânea & Sync P2P:**
  - Busca instantânea (`Ctrl+K` ou `/`) com sugestões ao vivo de animes/mangás e buscas recentes.
  - Temas **Escuro**, **Preto Puro AMOLED** e **Claro** e Bottom Tab Bar nativa no mobile.
  - Sem conta ou login: **Exportar / Importar `.json`** e **Sync QR / P2P** para espelhar favoritos e histórico entre PC e celular via WebRTC criptografado com AES-GCM-256.
  - OpenGraph e cards dinâmicos (`generateMetadata`) ao compartilhar links de obras no WhatsApp, Discord ou Telegram.
- **Arcade & Laboratório (Offline-ready + Modo Teatro):**
  - **GhostChat:** chat P2P criptografado ponta a ponta com código curto de 6 dígitos, câmera QR, verificação visual DTLS (SAS emojis), troca de áudio/arquivos até 100 MB e relay híbrido (`/api/ghostchat/*` + ICE/TURN dinâmico).
  - **Pure P2P Share:** envio direto de múltiplos arquivos via WebRTC + `showSaveFilePicker` / File System Access com barra de velocidade, ETA, wake-lock e relay `/api/p2p/signal`.
  - **Jogos & Acervo:** `Roguelike RPG V2`, `Roguelike Clássico`, `Spyfall`, `Sueca`, `NEXUS` e `Acervo Print & Play` (via proxy server-side `/api/arcade/acervo` sem expor chaves no HTML), abrindo na aba atual, em nova aba ou em **Modo Teatro** integrado.

---

## Stack & Arquitetura

- **Framework:** Next.js 16 (App Router + `next/dynamic`) + React 19 + TypeScript estrito
- **Estilização & UI:** Tailwind CSS v4 + Radix Dialog + `lucide-react`
- **Performance & Infraestrutura:**
  - Cache em Borda na CDN Netlify (`stale-while-revalidate` + `Netlify-Vary`), Service Worker v9 e cache L1/L2 opcional (`Upstash Redis REST` / `Netlify Blobs`)
  - Timeouts upstream calibrados (`<= 6.5s`), proteção anti-hotlink e headers HTTP de segurança em [netlify.toml](netlify.toml)
- **Hospedagem & CI:** Netlify (`@netlify/plugin-nextjs`) + GitHub Actions ([ci.yml](.github/workflows/ci.yml))

---

## Executando localmente

```bash
npm install
npm run dev
```

Veja [.env.example](.env.example) caso queira configurar variáveis de ambiente opcionais (`TOMATO_TOKEN`, `GDRIVE_API_KEY`, credenciais `CF_TURN_*` / `TURN_*` para NAT simétrico ou cache L2 distribuído). Para relatos de segurança, consulte [SECURITY.md](SECURITY.md).
