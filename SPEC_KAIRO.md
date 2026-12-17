# KAIRO — Especificação Técnica & Arquitetura Android Nativo (v1.0)

## 1. Visão do Produto
**KAIRO** é um app Android nativo dedicado (*Kotlin + Jetpack Compose + Media3 ExoPlayer*, *mobile-only*, *local-first*) que unifica **YouTube**, **Animes**, **Mangás**, **Cine** (filmes/séries) e **Música** em uma única interface AMOLED minimalista de alta fluidez.
- **Escopo estrito:** Apenas consumo de mídia (sem módulos de jogos/Arcade/P2P e sem versão web/desktop).
- **Filosofia:** Zero algoritmo, abertura instantânea via cache local ("Continuar de onde parou"), funcionamento resiliente offline e controle unificado de áudio/vídeo.

---

## 2. Identidade Visual & Design System (AMOLED + Techpunk Minimalista)
Inspiração contida em *Nothing OS* e *Teenage Engineering*: fundo preto absoluto fixo (`#000000`), bordas técnicas de `1dp`, tipografia legível no dia a dia e estética *dot-matrix* restrita à marca, badges e sinalização de estado.

### Tokens Obrigatórios
- `Background`: `#000000` (Preto AMOLED absoluto — fixo)
- `Surface`: `#0B0B0D` (Cards e superfícies clicáveis)
- `Surface2`: `#141418` (Elementos elevados / controles internos)
- `Line`: `#1E1E24` (Bordas técnicas padrão `1dp`)
- `LineStrong`: `#32323B` (Bordas em foco / destaque neutro)
- `Text`: `#F4F4F6` (Texto principal)
- `Muted`: `#84848F` (Metadados e textos secundários)
- `Accent`: `#D71921` (Nothing Red — padrão) ou `#FF5500` (Industrial Orange — opcional nos Ajustes)
- **Tipografia embarcada (`res/font/`):**
  - `Inter`: títulos, sinopses, listas e interface geral.
  - `JetBrains Mono`: durações, capítulos, contadores, tags técnicas e status.
  - `Silkscreen`: wordmark `KAIRO` e indicadores pontuais de sistema.

### Regras Visuais
1. Elementos estáticos ficam direto sobre `#000000`. Elementos interativos recebem `Surface` + borda `1dp` `Line`.
2. Área mínima de toque de `44dp–48dp` em botões de navegação, controles de mídia e filtros.
3. Proporções travadas (`3:4` para pôsteres de anime/mangá; `16:9` para YouTube) com placeholder escuro (`#0F0F12`).

---

## 3. Arquitetura de Informação & Fluxos de UX

### Cabeçalho Fixo (Topo)
- **Esquerda:** Logo `KAIRO` dot-matrix (toque retorna ao topo da aba Início).
- **Direita:**
  1. **Busca Global (Omni-Search):** Overlay único pesquisando em todos os módulos + biblioteca local, priorizando resultados da aba ativa no topo.
  2. **Modo Offline (Toggle 1 toque):** Filtra o app inteiro para mostrar apenas conteúdo salvo offline em disco (`filesDir/offline`). Ativado automaticamente em queda de rede (`ConnectivityManager`).
  3. **Menu / Ajustes:** Overlay com **Conta Google**, **Atualizações do App** (via GitHub Releases), **Cor de Destaque**, **Modo de Leitura de Mangá** e **Gerenciador de Armazenamento Offline** real.

### Barra Inferior Fixa (5 Abas Diretas: `Otaku · Cine · Início · YouTube · Música`)
1. **Início:** Carrossel horizontal **"Continuar de onde parou"** (carregado localmente em `<100ms`), áudio rápido, favoritos e visão agregada offline.
2. **YouTube:** Barra de busca no topo, canais acompanhados (via Atom RSS oficial sem algoritmo), fila pessoal, histórico/sincronização Google opcional e player Media3 nativo com **Picture-in-Picture (PiP)** e botão **2º Plano**.
3. **Otaku (Animes & Mangás):** Alternância direta entre **Animes** (Otakulogia + animesfhd + AniList + ani.zip + AniSkip com seletor de temporadas) e **Mangás** (MangaDex + KakaManga, leitor Webtoon/RTL/LTR com *prefetch* de 3 páginas e download offline em lote).
4. **Cine:** Filmes, séries, doramas e novelas (RedeCanais + fallback por `imdbId`), player `DUB`/`LEG`, favoritos, progresso e downloads offline.
5. **Música & Podcasts:** Barra de busca fixa no topo, sub-abas **`Hub` · `Playlists` · `Podcasts` · `Offline`**, playlists locais/YT Music, letras **LRCLIB** e reprodução contínua em segundo plano (`MediaSessionService`).

### Microinterações & Ergonomia (Obrigatórias)
- **Toque duplo na aba ativa:** Abre a Busca Global com foco automático no teclado.
- **Preservação de Scroll:** Cada aba guarda sua posição de lista/grid ao alternar entre abas.
- **Modo Offline Inteligente:** Abas sem itens baixados ficam esmaecidas (`alpha = 0.35`), abas com itens exibem contador discreto, e um banner mostra o espaço local real utilizado. Se a aba atual ficar vazia ao ativar o Offline, redireciona automaticamente para `Início`.

---

## 4. Gerenciador Central de Sessão de Mídia (`MediaManager`)
1. **Áudio Exclusivo:** Ao iniciar um vídeo (YouTube ou Anime), o `MediaManager` pausa automaticamente a Música em segundo plano (mantendo fila e posição) e transfere a sessão de mídia para o vídeo. Ao fechar o vídeo, a faixa anterior permanece pronta no mini-player para retomada com 1 toque.
2. **Mini-Player Persistente:** Quando há faixa ativa/pausada, o mini-player flutuante acompanha as 5 abas principais.
3. **Modo Imersivo (Leitor de Mangá + Música):** Cabeçalho, barra inferior e mini-player são ocultados automaticamente. Um toque único no centro da página revela o HUD de leitura com a **barra compacta de controle de música** (Play/Pause/Próxima).
