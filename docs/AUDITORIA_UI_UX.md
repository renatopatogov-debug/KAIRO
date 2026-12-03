# Auditoria UX/UI + Lacunas — KAIRO (nativo) & OtakuVerse (PWA)

**Data:** 2026-12-03 · **Escopo:** UX, UI, visual, usabilidade e lacunas de API/funcionalidade
**Exclusões combinadas:** Arcade (fora de propósito, decisão do big boss) e Omni-Search (estacionado pelo big boss)
**Método:** leitura integral da camada UI do KAIRO (~7 mil linhas Kotlin), varredura de padrões (a11y, alvos de toque, estados, teclado, feedback), navegação real no PWA em viewport mobile (dark, light, listagens, detalhe) e console/erros.

---

## 1. Panorama do que mudou

| Frente | Estado |
|---|---|
| **KAIRO nativo** | App Android completo: Kotlin + Compose + Media3, 4 abas (Início / YouTube / Animes-Mangás / Música), player de música completo com fila, liked, playlists, sleep timer, sync Google (SAPISID), offline em disco para mangás+música, APK CI. **14.096 linhas de Kotlin em 27 arquivos**, com testes de parsers (`KairoCoreAndParsersTest`). |
| **OtakuVerse PWA** | Release v2.0 consolidada (players, reader, temas dark/amoled/light, QR sync, GhostChat/P2P). CI no GitHub Actions. |

**Veredito geral:** a fundação está muito acima da média de projetos desse porte. Design system fiel à spec (AMOLED + Nothing OS), local-first de verdade, failover automático de streams, empty states com copy orientada, `BackHandler` correto, preservação de scroll por aba. O que falta é **camada de acabamento**: feedback ao usuário, ergonomia de toque, teclado, paginação e a UI de configuração que a própria spec promete.

---

## 2. KAIRO nativo — achados por severidade

### P0 — corrigir primeiro (bugs reais de UX)

1. **Slider de páginas não funciona no modo Webtoon.** O slider do HUD chama `onPageChange(v.toInt())`, que atualiza `session.currentPage` — mas no ramo WEBTOON não existe a sincronização reversa `listState.scrollToItem(...)`. Resultado: arrastar o slider muda o contador e o progresso salvo, mas **a lista não rola**. O ramo Pager (RTL/LTR) tem o sync (linhas 226-230); o Webtoon (193-215) ficou sem. Em `ReaderAndPlayerOverlays.kt`.
2. **Teclado cobre o modal "Nova Playlist".** O app é edge-to-edge e não há nenhum `imePadding()` em todo o projeto (grep = 0). O modal é um bottom sheet com dois campos (`MusicHubView.kt` 1229-1307): ao focar o campo, o teclado sobe por cima. Fix: `.imePadding()` no sheet + `android:windowSoftInputMode="adjustResize"` no manifest.
3. **Erros de busca/catálogo são silenciosos.** Streams de vídeo e páginas do leitor têm estado de erro com retry; buscas e catálogos (anime, mangá, YouTube, música) não têm: falha de rede vira "Nenhum anime encontrado", o usuário acha que o título não existe. Adicionar estado de erro distinto + botão "Tentar de novo".
4. **Chip de canal seguido des-follow num toque único, sem confirmação** (`TabsViews.kt` 686-698): o chip inteiro é clicável e remove o follow (o "×" é decorativo). Alvo de ~28dp de altura. Fix: abrir mini-menu/confirmar, ou tornar o "×" o alvo real com 44dp.
5. **Mensagem de erro aponta para Ajustes que não existem.** "Verifique a instância Piped/Invidious nos Ajustes" (`KairoViewModel.kt` 383) — mas os Ajustes **não expõem** endpoint, modo do provider nem DoH (ver P1-1). Usuário segue a instrução e não encontra nada.

### P1 — alto impacto

1. **Ajustes incompletos vs. spec.** O modelo `KairoSettings` já tem `youtubeEndpoint`, `youtubeMode` (Auto/InnerTube/Piped/Invidious), `musicEndpoint` e `useDoh` (`KairoModels.kt` 262-270) e a SPEC §3 prevê "Endpoints de Provedores" e "DNS-over-HTTPS". A `SettingsOverlay` expõe só: Google, cor de destaque (2 opções), modo de leitura, armazenamento e capítulos. É a válvula de escape quando o InnerTube for bloqueado — sem UI, o usuário fica preso.
2. **Zero feedback transiente.** Nenhum `Toast`, `Snackbar` ou equivalente no app inteiro; nenhum haptic feedback. "Seguir canal", "adicionado à fila", "download concluído/falhou" acontecem sem aviso. Um `SnackbarHost` + `LocalHapticFeedback` em ações-chave resolve com pouco código.
3. **Alvos de toque abaixo da regra da própria spec (44-48dp).** Confirmados: botões PLAY/PAUSE e "»" do mini-player (36dp), PLAY/"»" do HUD do leitor (30dp), chips de filtro (36dp), switcher ANIMES/MANGÁS (34dp), botão Atualizar do YouTube (36dp), pill de offline (28dp de altura). Subir para 44-48dp.
4. **Paginação inexistente no nativo.** Providers suportam `offset/limit` (24/página) mas o ViewModel nunca pagina (grep = 0): catálogo de animes, mangás e resultados de busca morrem em ~24 itens. O PWA já tem "Carregar mais" — no KAIRO, scroll infinito com o mesmo `offset`.
5. **Tela apaga durante o vídeo.** O `VideoPlayerOverlay` não define `keepScreenOn` (nem `PlayerView.setKeepScreenOn` nem `FLAG_KEEP_SCREEN_ON`). Assistindo com HUD oculto, a tela escurece/ trava. Bônus: mesmo tratamento no leitor (modo "tela ligada").
6. **Login Google: dois riscos.** (a) Google bloqueia login WebView para boa parte das contas ("navegador não seguro") — ter plano B documentado; (b) o cookie SAPISID fica em `SharedPreferences` plano (`GoogleAuthManager.kt` 102-131) — migrar para `EncryptedSharedPreferences`.

### P2 — polimento

- Acessibilidade: pill de offline sem `contentDescription`/`Role.Switch`; botão "»" do mini-player sem label; chips lidos como texto solto pelo TalkBack.
- Busca: sem botão "limpar" (×) na `KairoSearchBar`; drawer de capítulos/episódios sem busca interna (dor real em mangá com 500+ caps); leitor sem pinch-zoom e sem tap zones (esquerda/direita = trocar página no Pager).
- Player: velocidades sem 0.75x; seek a cada tick do drag (`onValueChange` direto no `seekTo` — usar `onValueChangeFinished`); sem autoplay do próximo ep em `STATE_ENDED`; mensagem de erro técnica em inglês ("ERROR_CODE_IO_...") — traduzir para copy amigável + código escondido.
- Tokens: cores cravadas fora do `KairoColors` (`0xFF0A0A0D`, `0xFF4A4A56`, `0xFF17171D`, `0xFF09090B`) — consolidar.
- Constantes mágicas: `contentBottomPaddingDp` (168/96) e offset do AniSkip (`bottom = 110.dp`) — derivar do layout real.

### O que está excelente no KAIRO (manter)

Tokens AMOLED 1:1 com a spec · `TactileRulerScrubber` estilo Teenage Engineering (seek só no fim do drag) · prefetch +3 páginas do leitor · double-tap ±10s · failover automático de stream · modo offline inteligente (redireciona para Mangás, abas esmaecidas, contador) · `BackHandler` em cascata correto · preservação de scroll por aba · empty states com instrução de ação · testes de parsers.

---

## 3. OtakuVerse PWA — achados da navegação real

1. **"Carregar mais" quase invisível no tema claro.** O botão existe (bom!), mas no light fica verde-água sobre verde-pálido — durante a auditoria ele passou despercebido na primeira passada. Revisar contraste (par `text-*`/`bg-*` hardcoded que não troca com o tema).
2. **Sinopse do hero em inglês.** App todo em PT-BR e o destaque abre com "Gold Roger was known as the Pirate King..." (AniList). Priorizar sinopse PT-BR (MangaDex/KakaManga têm pt-br); quando só houver EN, exibir com selo "EN".
3. **"LANÇAMENTO RECENTE" com Date A Live (2013).** O bloco "Últimos animes lançados" do Otakulogia traz título de 2013 como lançamento. Filtrar por ano recente na rota ou corrigir a ordenação da fonte.
4. **Dívida de consistência visual: 253 ocorrências de cores cravadas** (emerald/fuchsia/amber/rose/sky) em 26 arquivos, contra **2 variantes `light:`** no projeto inteiro. Nas telas testadas (home, Mangás, detalhe) o tema claro se segurou porque os componentes-chave usam tokens — mas qualquer componente pintado na mão quebra em light/amoled. É exatamente a **Camada A** do `DESIGN_BRIEF.md` (tokens semânticos antes da repaginada).
5. **Tags de mangá em inglês** ("Award Winning", "Sci-Fi", "Monsters") — pequeno mapa estático EN→PT resolve o tom.
6. **Positivos confirmados ao vivo:** acessibilidade surpreendentemente boa (nav rotulada, "Tema: Claro", "Meus favoritos (0)", botões "Ver X" nomeados), console sem erros, detalhe de mangá completo (autor, badges, sinopse PT-BR), bottom nav clara, tema dark/amoled/light com meta theme-color sincronizado e sync via QR.

---

## 4. Lacunas de funcionalidade (sem Arcade, sem Omni-Search)

| # | Lacuna | Onde | Esforço |
|---|---|---|---|
| 1 | Notificações de novo capítulo/episódio (WorkManager + notificação local no KAIRO; comparar `lastChapter` periodicamente) | KAIRO | M |
| 2 | UI de endpoints/DoH nos Ajustes (model pronto) | KAIRO | S |
| 3 | Paginação/scroll infinito em catálogos e buscas | KAIRO | S-M |
| 4 | Estados de erro com retry em buscas/catálogos | KAIRO | S |
| 5 | `imePadding` + adjustResize (teclado) | KAIRO | S |
| 6 | Fix do slider Webtoon | KAIRO | S |
| 7 | keepScreenOn no player/leitor | KAIRO | S |
| 8 | Download offline de episódios de anime (hoje só mangás+música) | KAIRO | L |
| 9 | Autoplay próximo episódio (fim de vídeo) | KAIRO | S |
| 10 | Pinch-zoom no leitor de mangá | KAIRO | M |
| 11 | Contraste do "Carregar mais" no light + varredura light de componentes pintados na mão | PWA | S |
| 12 | Sinopse PT-BR prioritária no hero | PWA | S |
| 13 | Filtro de ano em "Últimos animes lançados" | PWA | S |
| 14 | Camada A (tokens semânticos) antes da repaginada — ver DESIGN_BRIEF | PWA | M-L |
| 15 | Export/import do snapshot KAIRO↔PWA (favoritos e progresso via QR/JSON já existem no PWA) | ambos | M |

(S = pequeno, M = médio, L = grande)

---

## 5. Ordem de execução sugerida

1. **Bloco KAIRO-P0** (itens 5, 6, 2, 4 + feedback mínimo do §2/P1-2): ~1 sessão, tudo de baixo risco, cada fix isolado.
2. **Bloco KAIRO-config** (item 2 da tabela + alvos de toque + a11y das pills): destrava a válvula de escape de providers.
3. **Bloco PWA-rápido** (itens 11, 12, 13): três fixes cirúrgicos no repositório atual.
4. **Bloco KAIRO-polimento** (P2 + paginação + keepScreenOn).
5. **Camada A do PWA** quando as 4 decisões do DESIGN_BRIEF forem tomadas (não bloqueia nada acima).
