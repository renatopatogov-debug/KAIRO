# KAIRO — Roadmap oficial (Fases 0–3)

> Plano acordado em 2026-12. Referência técnica: `docs/API_REFERENCE.md` (§5 padrão de integração, §7 MangaPlus).

## Fase 0 — Semente e higiene

**Objetivo:** KAIRO vive com o DNA do OtakuVerse, sem risco para produção.

- [x] Repositório criado (`renatopatogov-debug/KAIRO`)
- [x] Import do código OtakuVerse como commit inicial (história preservada)
- [ ] Branch `develop` para experimentos; `main` sempre estável
- [ ] (Recomendado) Proteção de branch na `main` do repo OtakuVerse-netlify-src: Settings → Branches → Add rule → *Require a pull request*
- [x] `docs/API_REFERENCE.md` copiado como bíblia das duas casas

**Aceite:** clone funciona, `npm run dev` sobe, docs presentes.

## Fase 1 — Casca nativa + ponte (o coração)

**Objetivo:** conexões diretas do dispositivo, sem CORS, saindo do IP residencial.

- [ ] Migrar a casca de Bubblewrap (TWA pura) para **Capacitor/WebView custom** mantendo a UI web intacta
- [ ] Plugin nativo `NativeHttp` (JS `postMessage` → HTTP nativo Kotlin → resposta): sem CORS, headers livres, redirect manual
- [ ] Camada `smartFetch(source)` no cliente com **tabela de roteamento por fonte**:

  | Fonte | Rota | Motivo |
  |---|---|---|
  | MangaPlus, Sakura, comix.to | `direct` | banem IP de datacenter |
  | MangaDex | `direct` com fallback `proxy` | API aberta + proxy já existe |
  | Tomato, Acervo (GDrive) | `proxy` sempre | segredos não vão pro APK |
  | animesfhd/HLS | `proxy` sempre | rewriting de playlist pronto |

- [ ] Feature flags por fonte (toggle remoto via JSON estático)
- [ ] **Pilot: MangaPlus** (`src/lib/mangaplus.ts`, chaves `mpls__{titleId}__{chapterId}`, descrambling no `reader.tsx` — ver API_REFERENCE §7)
- [ ] Pipeline de APK via GitHub Actions → GitHub Releases

**Aceite:** no APK, abrir One Piece via MangaPlus carrega capítulos pt-BR **sem passar pelo Netlify**; PWA continua funcionando 100% pela rota proxy.

## Fase 2 — Player Música & Vídeo (módulo opcional)

**Objetivo:** experiência Metrolist-style dentro do KAIRO, sem tocar no core.

- [ ] **Media3/ExoPlayer + Foreground Service** (background sólido, controles de lockscreen, notificação)
- [ ] **NewPipe Extractor** (checar licença antes de embutir) — busca, stream M4A (Modo Música) e DASH vídeo+áudio (Modo Vídeo)
- [ ] **SponsorBlock** para pular intros/outros (irmão do AniSkip)
- [ ] Playlists, curtidas e histórico no padrão da casa (`localStorage`, export `.json`, sync QR/P2P)
- [ ] Módulo atrás de feature flag: desligável, sem acoplamento com anime/mangá

**Aceite:** tocar playlist em background com tela bloqueada; vídeo de abertura roda sem ads (o extractor nunca pede anúncio); core de anime/mangá intacto com a flag desligada.

**Risco conhecido:** YouTube briga com extractors — updates de APK frequentes nessa camada. Preço aceito.

## Fase 3 — Consolidar e limpar

- [ ] MangaDex direto como rota primária (banda do Netlify cai)
- [ ] Decidir destino dos segredos (proxy vs. APK) com dados de uso reais
- [ ] Arcade segue como módulos HTML independentes
- [ ] Site Netlify próprio do KAIRO para testes web (opcional)
- [ ] OtakuVerse-netlify-src vira referência histórica estável

**Aceite:** release estável v1.0 do KAIRO com fases 1–2 completas.
