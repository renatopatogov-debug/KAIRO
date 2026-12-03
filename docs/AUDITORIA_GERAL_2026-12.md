# Geralsona — Auditoria Completa (Dez/2026)

**Projetos:** OtakuVerse PWA (`OtakuVerse-netlify-src` @ `fa5e0c6`) + KAIRO Android nativo (@ `5d799d2`)
**Escopo:** API/funcionalidades + UX + UI + visual + usabilidade
**Exclusões (a pedido do big boss):** Arcade (fora de propósito) e Omni-Search (estacionado — confirmado: só existe na SPEC, zero código nos dois repos)
**Método:** leitura da camada UI do KAIRO (~7k linhas Kotlin), análise de providers/core/manifest, navegação real no PWA em viewport mobile (dark/light, home, mangás, detalhe, episódios, player ao vivo), contagem de padrões via grep, console/erros do navegador.

---

## 1. O que mudou desde a última revisão

| Frente | Mudança |
|---|---|
| OtakuVerse PWA | Release v2.0 (`ce0d186`): players, reader, temas dark/amoled/light, QR sync, GhostChat/P2P, hardening de headers Netlify. Fix `useThemePref` (`cdc5b38`). Já cobertos pelo `docs/API_REFERENCE.md` (`fa5e0c6`) — **rotas 33, libs 14, contagem bate**. |
| KAIRO nativo | **App Android completo construído do zero** (13 commits em ~3h): Kotlin + Compose + Media3, 14.096 linhas em 27 arquivos, player de música completo, 4 abas, Google Account sync, chunking anti-403, CI de APK, 13 testes de parsers. |

**Veredito:** fundação muito acima da média. O que falta é acabamento (feedback, ergonomia, teclado, paginação, configs que a spec promete).

---

## 2. KAIRO nativo — o que está EXCELENTE (manter)

1. **Arquitetura limpa**: `core` (rede/offline/sessão de mídia) · `providers` (fontes) · `ui` (views/overlays/theme). Persistência com DataStore p/ settings + JSON atômico (`.tmp`→rename) p/ biblioteca. 13 testes de parsers.
2. **Design system fiel à spec**: AMOLED `#000000`, Nothing Red/Industrial Orange, Inter + JetBrains Mono + Silkscreen embarcadas, bordas técnicas 1dp. Tokens implementados de verdade (diferente do PWA).
3. **Engenharia de rede**: chunking de 512KB com `&range=` contra o 403 do YouTube (técnica NewPipe), resolução de UA por URL, parser de Content-Range, 416-tratado, DoH, cache com TTL. `KairoYoutubeDataSource` para Media3 com delegate correto.
4. **Player de vídeo**: ExoPlayer + HLS/MP4, failover automático Otakulogia→animesfhd, double-tap ±10s, AniSkip (OP/ED) integrado, velocidades, toggle de orientação, drawer de episódios, salvamento periódico de progresso.
5. **Leitor**: 3 modos (Webtoon/RTL/LTR), prefetch silencioso +3 páginas, HUD com música inline (controle sem sair do capítulo), drawer de capítulos com atual marcado, retomada de página salva.
6. **Música**: InnerTube do YT Music + auth SAPISID, **letras via LRCLIB** (o PWA não tem!), fila/liked/playlists/sleep timer, `MediaSessionService` foreground com WAKE_LOCK, mini-player persistente, scrubber tátil estilo Teenage Engineering.
7. **Google sync**: inscrições + histórico + Assistir Mais Tarde via cookies (RSS sem algoritmo pros canais seguidos).
8. **Offline**: mangás + música em disco, stats reais de armazenamento, banner de espaço, abas esmaecidas com contador, redirecionamento inteligente ao ativar offline.
9. **Navegação**: BackHandler em cascata correto, preservação de scroll por aba, bottom nav 4 abas, edge-to-edge.

---

## 3. KAIRO nativo — o que corrigir (priorizado)

### P0 — bugs reais de UX
1. **Slider do leitor não rola no modo Webtoon** — `onPageChange` atualiza o estado mas falta o sync reverso `listState.scrollToItem()` (o Pager/RTL tem; Webtoon ficou sem). `ReaderAndPlayerOverlays.kt`.
2. **Teclado cobre o modal "Nova Playlist"** — manifest tem `adjustResize`, mas com `enableEdgeToEdge` o Compose precisa de `.imePadding()` no bottom sheet (zero ocorrências no app). `MusicHubView.kt` 1229-1307.
3. **Erros de busca/catálogo silenciosos** — falha de rede vira "Nenhum anime encontrado". Streams e leitor têm erro+retry; buscas/catálogos não.
4. **Chip de canal seguido des-follow com 1 toque**, sem confirmação, alvo ~28dp. `TabsViews.kt` 686-698.
5. **Mensagem de erro aponta p/ Ajustes que não têm a config** ("Verifique a instância Piped/Invidious nos Ajustes" — `KairoViewModel.kt` 383).

### P1 — alto impacto
6. **Ajustes incompletos vs. spec**: `youtubeEndpoint`, `youtubeMode` (Piped/Invidious), `musicEndpoint`, `useDoh` existem no `KairoSettings` mas não têm UI — é a válvula de escape quando o InnerTube for bloqueado.
7. **Zero feedback transiente**: nenhum Toast/Snackbar/haptic. "Seguido", "na fila", "download concluído/falhou" passam em silêncio.
8. **Alvos de toque < 44-48dp** (regra da própria spec): mini-player 36dp, HUD do leitor 30dp, chips 36dp, pill offline 28dp de altura, Atualizar 36dp.
9. **Sem paginação**: providers têm `offset/limit` (24/página) mas o ViewModel nunca pagina — catálogo morre em ~24 itens (o PWA tem "Carregar mais").
10. **Sem keepScreenOn** no player de vídeo (tela apaga assistindo) e no leitor.
11. **Cleartext global**: `cleartextTrafficPermitted="true"` no `base-config` libera HTTP p/ qualquer host; trocar por `domain-config` só p/ localhost/LAN.
12. **Login Google**: WebView pode ser bloqueado pelo Google ("navegador não seguro") — ter plano B; cookie SAPISID em `SharedPreferences` plano → `EncryptedSharedPreferences`.

### P2 — polimento
13. A11y: pill de offline sem `contentDescription`/Role.Switch; botão "»" do mini-player sem label.
14. Sem busca interna no drawer de capítulos (dor em mangá de 500+ caps).
15. Leitor sem pinch-zoom e sem tap zones (esq/dir = trocar página).
16. Player: sem 0.75x; seek a cada tick do drag (usar `onValueChangeFinished`); sem autoplay em `STATE_ENDED`; erro técnico em inglês ("ERROR_CODE_IO_...").
17. Cores cravadas fora dos tokens (`0xFF0A0A0D`, `0xFF4A4A56`, `0xFF17171D`, `0xFF09090B`).
18. `contentBottomPaddingDp` mágico (168/96) e AniSkip `bottom=110dp` — derivar do layout.
19. Microinteração da spec (toque duplo na aba ativa → busca/topo) não implementada — coerente com omni-search estacionado; scroll-to-top seria barato.

### Lacunas de funcionalidade (nativo)
| # | Lacuna | Esforço |
|---|---|---|
| 1 | Notificações de novo cap/ep (WorkManager + notificação local, comparar `lastChapter`) | M |
| 2 | Download offline de episódios de anime (hoje só mangás+música) | L |
| 3 | Paginação/scroll infinito | S-M |
| 4 | UI de endpoints/DoH | S |
| 5 | Estados de erro com retry em buscas | S |
| 6 | Autoplay do próximo episódio no fim do vídeo | S |
| 7 | Pinch-zoom no leitor | M |
| 8 | Export/import da biblioteca (PWA já tem via QR/JSON) | M |

---

## 4. OtakuVerse PWA — o que está EXCELENTE (verificado ao vivo)

1. **Player de anime funcionou de verdade no teste**: vídeo rodando, velocidades 1x/1.25x/1.5x/2x, PiP, **Auto-próx ON** (autoplay do próximo ep — o nativo ainda não tem!), botão "Próximo (EP 2)", HD badge, "abrir em nova aba", failover ok.
2. **Episódios com títulos PT-BR via ani.zip** ("Eu Sou Luffy! O Homem Que Vai Ser o Rei dos..."), thumbs, badge DUB, toggle LEG/DUB, 19 temporadas em blocos colapsáveis — a integração que documentamos no API_REFERENCE brilha aqui.
3. **Acessibilidade surpreendentemente boa**: nav rotulada, "Tema: Claro", "Meus favoritos (0)", botões "Ver X"/"Ir para X" nomeados, 52 aria-labels em 20 arquivos.
4. **Console limpo** (zero erros), temas dark/amoled/light com meta theme-color sincronizado, "Carregar mais" presente.

## 5. OtakuVerse PWA — o que corrigir

### P0
1. **Carrossel do hero: dois botões "Assistir" empilhados** — confirmado por `elementFromPoint`: o toque cai no botão do slide escondido (`sameElement: false`). Z-index/handling do carrossel precisa de fix; em tap, o usuário pode abrir o anime errado.
### P1
2. **Sinopse do hero em inglês** (AniList) num app PT-BR — priorizar sinopse pt-BR (MangaDex/KakaManga têm) ou selo "EN".
3. **"LANÇAMENTO RECENTE" com Date A Live (2013)** — ordenação/ano vindo do Otakulogia; filtrar por ano recente.
4. **"Carregar mais" quase invisível no tema light** (verde-água sobre verde-pálido — passou despercebido até na auditoria).
### P2
5. **Dívida de consistência visual**: 253 cores cravadas (emerald/fuchsia/amber/rose/sky) em 26 arquivos vs. **2 variantes `light:`** no projeto todo. Nas telas principais o light se segura (tokens), mas qualquer componente pintado na mão quebra em light/amoled. É a Camada A do `DESIGN_BRIEF.md` — fazer antes da repaginada.
6. Tags de mangá em inglês ("Award Winning", "Sci-Fi") — mapa estático EN→PT.

---

## 6. Plano de execução sugerido

1. **KAIRO P0** (1 sessão, baixo risco): `.imePadding()`, fix slider Webtoon, erro+retry nas buscas, chip unfollow, copy do erro de stream alinhada com Ajustes reais.
2. **KAIRO ergonomia**: UI de endpoints/DoH nos Ajustes, alvos 44-48dp, SnackbarHost + haptics.
3. **PWA quick wins**: z-index do carrossel, sinopse PT-BR, filtro de ano, contraste do "Carregar mais".
4. **KAIRO polimento**: paginação, keepScreenOn, cleartext domain-config, EncryptedSharedPreferences, a11y das pills.
5. **Camada A do PWA** quando as 4 decisões do DESIGN_BRIEF forem tomadas (não bloqueia nada acima).

*KAIRO antes do PWA na fila, porque o PWA já está em v2.0 estável e o nativo é onde o futuro está.*
