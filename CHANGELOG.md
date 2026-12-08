# Changelog

Todas as alterações relevantes do **KAIRO** são documentadas neste arquivo.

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
