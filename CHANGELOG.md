# Changelog

Todas as alterações relevantes do **KAIRO** são documentadas neste arquivo.

## [1.3.2] — 2026-12-11

### Reforço de API (Otaku & Cine)
- **Otaku — Novos fallbacks PT-BR e Global (`AnimeProvider`):** adicionados **AnimesDigital** (`animesdigital.org`) e **AnimesOnlineCC** (`animesonlinecc.to`) com extração unificada de vídeo via **Blogger** (`1080p`/`720p`/`360p` MP4), além de **`9anime.mov`** (MP4 direto com cache curto de 15 min) como último recurso quando nenhuma fonte PT-BR retornar stream.
- **Cine — Fallback por `imdbId` (`CineProvider`):** integração da cadeia **Plenoflu → Vaiquecol (`FirePlayer`)** entregando streams **HLS multi-áudio** quando o RedeCanais falhar ou retornar vazio.
- **Testes:** novos testes unitários cobrindo `AnimeFallbackParsers`, `Plenoflu` e `FirePlayer` em `KairoCoreAndParsersTest`.

## [1.3.1] — 2026-12-10

### Correções de API & Busca Global
- **Capas ausentes em Otaku (`AnimeProvider`):** sanitização de URLs inválidas terminadas em `/images/` ou `/` retornadas pela Otakulogia (HTTP 403) e preenchimento automático via **AniList** / **TVMaze** no catálogo, categorias, busca e detalhes.
- **OmniSearch (`OmniSearchOverlay`):** seletor horizontal de prioridade (`Tudo`, `Música`, `Animes`, `Mangás`, `Cine`, `YouTube`, `Biblioteca`), contadores ao vivo por módulo, reordenação instantânea sem refazer rede e cards iniciais clicáveis.

## [1.3.0] — 2026-12-10
- Melhorias de UX/UI, acessibilidade (TalkBack e alvos mínimos de toque), polimento de layout, player e diálogos de confirmação.

## [1.2.7] — 2026-12-08

### Música Hi-Fi, JioSaavn 320 kbps, Deezer ISRC & Audio Pipeline
- **Suporte a Add-ons Lossless (Opentune / BitChord):** leitura automática de `/manifest.json`, `/search` com ISRC, `/stream/{id}` e validação do cabeçalho binário `fLaC` antes de reproduzir, com failover automático.
- **Upgrade AAC 320 kbps opcional via JioSaavn direto:** descriptografia nativa (`DES/ECB`) e matching estrito (título limpo, artista, duração e filtro anti-remix/techno), ativável nos Ajustes.
- **Metadados & ISRC via Deezer (`api.deezer.com`):** limpeza de títulos/artistas de clipes do YouTube e extração de ISRC para precisão no matching.
- **Painel Audio Pipeline real no Player:** inspeção ao vivo de Fonte, Container/Codec, Bitrate, Sample Rate, ISRC, Decoder Media3, Resampler AudioTrack, DSP (`LoudnessEnhancer`) e Dispositivo/Rota de saída reais.

### Cine
- **Cinemeta (`v3-cinemeta.strem.io`):** enriquecimento automático via `imdbId` com nota IMDb, duração exata, elenco completo e direção na ficha técnica.

## [1.2.6] — 2026-12-07

### Correções & Detalhes no Cine
- Reescrita automática dos pôsteres `/tmdb/t/p/...` do RedeCanais para o CDN `https://image.tmdb.org/t/p/...` (eliminando erros HTTP 403 no carregamento de capas).
- Corrigida a extração de títulos e cards relacionados em `rc-watch-related` (ignorando regras `#pm-related` do `<head>` e priorizando o título real de cada card em `<h3><a>`).
- Adicionado **índice rápido** (`Ficha & Sinopse`, `Episódios`, `Relacionados`) e **Ficha Técnica + Sinopse PT-BR enriquecida** (via JSON-LD/HTML, iTunes BR, IMDb Suggestion, TVMaze e Wikipedia PT).

## [1.2.5] — 2026-12-07

### Nova Aba Cine
- Nova organização de 5 abas na navegação inferior (`Otaku | Cine | Início | YouTube | Música`) mantendo animes e mangás isolados na aba **Otaku**.
- Novo provedor e tela **Cine** (`CineProvider` / `CineTabView`) com catálogo de filmes, séries, doramas e novelas, player integrado (`DUB`/`LEG`), favoritos, histórico de progresso, busca unificada no Omni-Search e recomendações por similaridade.

### Otaku & Provedores
- Integração opcional de conta **Tomato** na aba **Otaku** para animes e mangás (`TomatoAuthManager` com login v3 + hCaptcha / Token Manual, *refresh* automático, cofre criptografado e failover transparente para fontes abertas).
- Correções de compilação e tipagem nos provedores `AnimeProvider`, `MangaProvider` e `TomatoProvider`.

## [1.2.0] — 2026-12-07

### Estabilidade & Segurança
- Persistência serializada em `KairoStore` via canal conflatado em `Dispatchers.IO`, eliminando corridas de gravação e leitura síncrona no startup.
- Criptografia de cookies de sessão Google no aparelho com **Android Keystore (`AES/GCM/NoPadding`)** (`KairoSecretVault`).
- Regras de backup (`backup_rules.xml` e `data_extraction_rules.xml`) excluindo cookies Google, mídia offline e relatórios de crash do backup em nuvem.
- Log circular local e captura de último crash em arquivo local (`KairoDiagnostics` / `KairoCrashReporter`), com visualização, cópia e compartilhamento em **Ajustes** (zero telemetria).

### UX, Biblioteca & Qualidade
- Backup e restauração da biblioteca em `.json` via **SAF** (sem permissões adicionais e sem sobrescrever downloads físicos locais).
- Estados explícitos de erro com botão **Tentar Novamente** em YouTube, Animes, Mangás, telas de detalhe e Omni-Search.
- Verificação periódica de novos episódios e capítulos em segundo plano via `JobScheduler` (`KairoReleaseMonitor` / `KairoReleaseJobService`).
- Suíte de testes de contrato HTTP via `MockWebServer` (`ProviderContractTests`), `LICENSE` (GPL-3.0) e documentação atualizada.

## [1.1.2] — 2026-12-07
- Mini-player de vídeo flutuante e arrastável **dentro do aplicativo** mantendo o mesmo `ExoPlayer` sem recarregar stream.
- Retorno de áudio YouTube em 2º plano para o player de vídeo no segundo exato (`VOLTAR PARA O VÍDEO`), sem salvar vídeos longos como progresso de podcast nem poluir a lista de músicas.

## [1.1.1] — 2026-12-06
- Fontes PT-BR adicionais: **AnimesTVS** (MP4 direto) e **AnimeFire** (HLS) com failover paralelo em animes; **MangaLivre** (`mangalivre.blog`) e **MangaLer** (`mangaler.site`) com troca manual/automática em mangás.
- Correção do guard de failover no `VideoPlayerOverlay`, restauração de séries em favoritos/histórico (`AnimeProvider.restoreSeriesId`) e atualização de versão padrão.

## [1.1.0] — 2026-12-05
- Cache offline selado para episódios de anime via Media3 `SimpleCache`, remoção fácil de downloads de mangá nos Ajustes e qualidade de áudio **Auto** por padrão.

## [1.0.0] — Initial Release
- Lançamento inicial Android nativo (YouTube, Animes, Mangás e Música/Podcasts em interface AMOLED minimalista com atualizador in-app via GitHub Releases).
