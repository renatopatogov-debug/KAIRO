# Changelog

Todas as alterações relevantes do **KAIRO** são documentadas neste arquivo.

## [1.6.2] — 2027-01-01

### Cine (Filmes & Séries) — Agilidade, Metadados PT-BR e Fallbacks
- **Detalhes progressivos em 2 estágios:** a tela do filme/série libera o botão Assistir e os episódios assim que a página carrega e enriquece sinopse PT-BR, nota e `imdbId` em segundo plano (propagando o `imdbId` para o player caso o usuário clique rápido em Assistir).
- **Metadados PT-BR via pool Popcorn (`fusme.link`, `jfper.link`, `uxert.link`, `yrkde.link`):** substitui o `iTunes Search BR` (que deixou de retornar resultados) para trazer títulos, sinopses e pôsteres oficiais do TMDB em português (`?locale=pt`), além de redundância de `tmdb_id` para o Vaiquecol e catálogo/busca reserva caso o Cinemeta fique fora do ar.
- **Hierarquia de fallbacks mais rápida:** domínio padrão do RedeCanais atualizado para `www.redecanais.am`, cooldown de 2 min por espelho caído com corrida paralela nos espelhos reserva, cancelamento imediato de sockets OkHttp em corridas/timeouts, teto de `3 s` nas prateleiras complementares e de `2 s` no Pluto TV durante buscas.
- **Reprodução resiliente e mais ágil:** failover automático no ExoPlayer quando o servidor principal falha na reprodução, resolução paralela de `imdbId` (IMDb + TVMaze + Cinemeta, incluindo suporte a títulos com subtítulo PT-BR e desenhos/séries de animação no Cinemeta), corrida paralela Plenoflu × Vaiquecol direto para filmes e `EmbedGatewayHelper` paralelo com teto global de `3,5 s`, DoH habilitado, remoção de `myembed.biz` e atualização de `superflixapi.today`.

### Mangás, Player & Segurança
- **Domínios atualizados:** `www.mangagoku.com` (ex-`kakamanga.com`) e `mangaonline.plus` (ex-`mangaler.site`), preservando favoritos e histórico existentes.
- **Leitor e Player:** tela mantida acesa no leitor de mangás, pausa automática ao desconectar fone/Bluetooth ou apagar a tela (`ON_STOP`), proteção contra reprodução em segundo plano após carregamento tardio e diálogo de confirmação antes de apagar downloads de Cine, Animes e Mangás.
- **Segurança:** login Tomato restrito ao host principal, limpeza dos cookies do WebView após salvar a sessão Google no cofre cifrado e exclusão de `kairo_tidal_session.xml` e `app_webview` do backup do Android.

## [1.6.1] — 2026-12-27

### Player de Vídeo
- **Botão opcional Transmitir para TV:** atalho no cabeçalho do player (oculto por padrão) ativável em **Ajustes → QUALIDADE & ECONOMIA DE DADOS → Botão Transmitir para TV no player**.
- **Espelhamento e app externo:** abre as configurações de transmissão do Android (`ACTION_CAST_SETTINGS`, com fallback para `ACTION_DISPLAY_SETTINGS`) ou envia streams diretos (`http://`/`https://`) para players externos (VLC, Web Video Cast, Kodi), pausando o player interno só após abrir o seletor.
- **Proteções:** oculta a opção externa quando o vídeo separa áudio e imagem (ex.: YouTube) ou está carregando/com erro, avisa quando a fonte exige cabeçalhos próprios, fecha o diálogo automaticamente ao trocar de vídeo, minimizar ou entrar em PiP e ajusta o quebra-linha do cabeçalho (`540dp`) quando o botão está visível.

## [1.6.0] — 2026-12-25

### Fontes alternativas (sempre como reserva)
- **TIDAL direto na Música:** entra apenas como reserva final (depois de Add-on Hi-Fi, JioSaavn 320k, servidor próprio, YouTube e SoundCloud), usando as credenciais do próprio usuário (`developer.tidal.com`) salvas no cofre criptografado (`KairoSecretVault`). Novo card nos Ajustes com device flow, teste de conexão, desconexão e remoção de credenciais.
- **Gateways de embed no Cine:** quando RedeCanais e Plenoflu não têm o título, o app tenta a cadeia de reserva por IMDb ID (`vidsrc.sh`, `cinesrc.st`, `myembed.biz`, `superflixapi.boats`). Hosts que devolvem verificação anti-bot entram em pausa automática e são pulados sem tentar resolver captcha.

### Estabilidade, downloads e segurança
- **Correção de crash na inicialização debug (Android 17):** `KairoRootScreen` dividido em composables menores por aba e overlay, evitando `VerifyError`.
- **Reprodução mais confiável:** progresso salvo na sessão que estava tocando de fato, posição preservada ao trocar de servidor e pausa automática ao dispensar o PiP.
- **Downloads e armazenamento:** controle individual por job, escrita atômica de arquivos, páginas vazias de mangá tratadas como falha, proteção de curtidas/playlists/downloads ao limpar histórico e backup automático de snapshots corrompidos antes de substituir.
- **Segurança & leitor:** redação ampliada de segredos nos diagnósticos, recusa em salvar cookie Google em texto puro se a criptografia falhar e busca pelo slider corrigida no modo webtoon.

## [1.5.9] — 2026-12-21

### Fontes mais robustas
- **MangaDex com verificação anti-bot:** quando a API devolve a página de verificação no lugar de dados, o app reconhece, avisa ("MangaDex está pedindo verificação anti-bot…") e usa as outras fontes, em vez de mostrar lista vazia. O app não tenta passar pela verificação.
- **Pausa por fonte:** depois de um bloqueio ou de limite de requisições (erro 429), o app para de insistir naquele endereço por um tempo, respeitando o `Retry-After`.
- **Aviso "fonte indisponível" na aba Mangás**, com botão TENTAR.
- **Testar fontes** agora também cobre MangaDex (confere se veio JSON de verdade), fontes alternativas de mangá e o catálogo de animes.
- Respostas em HTML no lugar de JSON são reconhecidas também em Cine, Anime e Música.

### Correção de nota
- Na 1.5.8, o texto "tentar de novo volta a funcionar na hora" estava impreciso: o cache já não guardava resultados vazios. O que mudou de fato no YouTube foi a mensagem de erro com o motivo.

## [1.5.8] — 2026-12-21

### YouTube
- **Aviso claro quando o vídeo não abre:** estreias que ainda não começaram e vídeos restritos mostram o motivo informado pelo YouTube; tentar de novo volta a funcionar na hora.
- **Datas amigáveis** ("há 3 dias") e **barra de progresso** nos vídeos já começados.
- **Novidades de até 40 canais** seguidos (antes 12), carregadas aos poucos.
- O "X" da busca também limpa os resultados.

### Acabamento
- Mini player sem transparência.
- Cartões de anime sem texto cortado; o cartão do Cine não chuta mais "Filme".
- Menos termos técnicos na Música.
- Controles do vídeo respondem ao primeiro toque (o toque duplo continua avançando 10 s).

## [1.5.7] — 2026-12-21

### Desempenho
- **Disco, vinil e equalizador mais leves:** com música tocando e a tela parada, o app desenha cerca de 4 vezes menos quadros, e os enfeites param quando o app sai da frente.
- **Player de música abre melhor:** é montado antes de começar a subir, e a consulta da saída de áudio não trava mais a tela.

### Polimento
- **Fichas de anime, filme e mangá** abrem crescendo a partir da capa tocada.
- **Animações padronizadas:** mesmos tempos e a mesma resposta aos gestos em todo o app.

## [1.5.6] — 2026-12-18

### Visual
- **Barras sem transparência:** a barra de abas, o cabeçalho e os Ajustes têm fundo sólido; títulos dos cartões não aparecem mais "fantasmas" por trás.
- **Texto mais legível:** nenhum texto abaixo de 12 (selos DUB/1080P, metadados dos cartões).
- **Cantos uniformes:** de 17 arredondamentos diferentes para 3 (selos, botões, cartões).
- **Rótulos mais claros:** "BUSCANDO EM" na Música, saída "CELULAR" no player, "Versão" na ficha do Cine.

### Correções
- **Séries tratadas como anime:** títulos como *O Conto da Aia* eram desviados para o Otaku e não tocavam; agora abrem e tocam no Cine.
- **Ficha com dados errados:** a busca no IMDb não troca mais uma série por um curta de nome parecido (elenco, título original e nota corretos).
- **Gêneros em português:** também nas séries (Ação e aventura, Ficção científica e fantasia) e nas fichas de anime e mangá.
- **Títulos de episódio limpos:** sem o sufixo "- Assistir Episódio…".
- **Mini player sem tranco:** ao arrastar para baixo, ele desce e some direto, sem voltar ao lugar antes de esconder.

## [1.5.5] — 2026-12-18

### Usabilidade
- **Ajustes sem rótulos cortados:** qualidade do áudio, cor de destaque e modo de leitura de mangá agora quebram linha em vez de cortar o texto ("Auto · Padrão (OPUS/AAC)", "Industrial Orange", "Ocidental (LTR)"), incluindo a opção selecionada.
- **Status de mangá em português:** "completed"/"ongoing" viram "Completo"/"Em andamento" no catálogo, na ficha e no Continuar.

### Correções (Cine)
- **Tela não apaga mais no meio do vídeo:** filmes, séries, animes e YouTube mantêm a tela acesa enquanto tocam (ou carregam para tocar). Pausado, a tela volta a apagar no tempo normal do aparelho.
- **"Abrir com verificação" só aparece quando funciona:** antes surgia para qualquer título do catálogo alternativo, mesmo os que o Plenoflu não tem (ex.: *Caveman*), e a página só dizia "conteúdo não disponível". Agora o app confere antes se a página tem servidores. Sem nenhuma fonte, a mensagem diz isso claramente.
- **Player com erro mais limpo:** o botão de play central e a barra de tempo (00:00 / --:--, ±10 s, velocidade) não aparecem mais quando não há vídeo; o play ficava por cima da mensagem de erro.
- **Tela de verificação:** cabeçalho com fundo próprio e texto legível, fundo escuro enquanto a página carrega (antes ficava uma faixa branca) e ocupação correta da tela.
- **Ficha do catálogo alternativo:** gêneros em português (Comédia, Romance, Ficção científica...).

### Desempenho
- **Menos engasgos ao gravar a biblioteca:** a gravação do arquivo da biblioteca (progresso, favoritos, histórico) prendia uma trava que a própria tela usa, e a interface esperava o disco a cada 5 s durante vídeos e a cada % de download. Agora a gravação acontece fora dessa trava, junta várias mudanças em uma só (700 ms) e é feita na hora quando o app vai para segundo plano.
- **Sem pedidos repetidos na rede:** quando a tela, o pré-carregamento e a busca pedem a mesma coisa ao mesmo tempo, sai só uma requisição e todos usam o resultado. Isso também diminui o risco de bloqueio anti-robô no RedeCanais.
- **Cache em memória mais esperto:** quando lota, remove primeiro o que venceu e depois o que foi usado há mais tempo (LRU). Antes, removia itens quaisquer, às vezes o catálogo aberto na tela.
- **Player de vídeo mais leve:** a posição do vídeo, que muda a cada 500 ms, agora só redesenha a barra de progresso, o tempo e o botão de pular abertura. Antes, a tela inteira do player se refazia duas vezes por segundo.
- **Menos redesenho da tela principal:** o progresso de vídeos e podcasts é salvo a cada 15 s (antes 5 s) e sempre na hora de pausar ou fechar. Cada salvamento redesenhava o app inteiro atrás do player.
- **Limpeza de cache sem capas piscando:** a manutenção automática não apaga mais as imagens da memória nem o cache de disco inteiro só por passar um pouco do limite (Coil e OkHttp já se limitam sozinhos); isso fica para quando o aparelho está sem espaço ou você pede. Na abertura do app, ela espera 8 s para não disputar o disco com as primeiras telas, e conta o espaço menos vezes.
- **Pré-carregamento que não atrapalha a tela:** espera 2,5 s, pula as 8 primeiras capas (a tela já baixa essas), baixa no máximo 2 por vez (antes saíam até 24 juntas) e só aquece o disco, sem decodificar a imagem inteira. O aquecimento por hábito não raspa mais o RedeCanais em segundo plano.

## [1.5.4] — 2026-12-18

### Novidades
- **Música — reserva pelo SoundCloud:** se YouTube, JioSaavn e servidores próprios falharem, o app procura a faixa completa no SoundCloud (API pública). O casamento é estrito: duração dentro de ±6 s, nada de prévias de 30 s, remix, cover, *sped up* ou ao vivo que o pedido não tenha. Sem correspondência confiável, não toca nada em vez de tocar a música errada. Em teste com 14 músicas, 9 foram encontradas e nenhuma veio errada.
- **Cine — Pluto TV (grátis e legal):** nova categoria "Pluto TV · Grátis" com ~3.100 filmes e séries dublados do catálogo brasileiro da Pluto TV, sem conta. As buscas do Cine também mostram até 8 resultados da Pluto TV no fim da lista.
- **Cine — "Abrir com verificação" (última reserva):** quando nenhuma fonte automática tem o título, o player oferece abrir a página do Plenoflu num navegador interno. O próprio usuário escolhe o servidor e confirma a verificação do site; quando o vídeo começa, ele passa para o player do KAIRO. O app não resolve nem contorna captcha: só observa o endereço do vídeo depois da verificação. Pop-ups e trocas de página por anúncios ficam bloqueados.
- **Cine — reserva pelo YouTube:** quando RedeCanais, Plenoflu e o catálogo alternativo falham, o app procura o filme ou episódio inteiro publicado no YouTube antes de oferecer a verificação manual. O casamento é estrito: título exato (sem continuações como "2" ou "Parte"), sem trailer/resumo/crítica, ano compatível e duração dentro de ±10% (no mínimo 60 min para filmes). Em teste ao vivo, achou *Tropa de Elite*, *Coringa* e *Os Trapalhões na Guerra dos Planetas*, e recusou a sequência errada. Muitos desses vídeos são de terceiros e podem sair do ar.
- **Ajustes → Saúde das fontes:** inclui o SoundCloud e a Pluto TV.

### Correções
- **Cine — catálogo alternativo:** quando o vaiquecol não tem um título que o Plenoflu lista (ex.: *Misery*), o app procura o mesmo filme ou episódio no RedeCanais antes de desistir. A busca usa primeiro o **nome brasileiro** que o Plenoflu mostra na página ("Louca Obsessão", "A Origem", "Coringa"), depois o nome original, e só aceita um resultado com o mesmo nome e o ano igual (ou ±1). Antes, buscava pelo nome em inglês e conferia só o ano, então podia não achar nada ou pegar o filme errado. Em teste, 3 dos 5 títulos que o vaiquecol não tinha passaram a tocar pelo RedeCanais.

### Investigado e descartado
- Instâncias públicas de Piped/Invidious: as 14 testadas estavam fora do ar ou recusando acesso (dez/2026).
- Servidores superflix, streambetter e vidsrc do Plenoflu: exigem captcha.
- Varredura de players brasileiros (dez/2026): WarezCDN, PlayerFlix, Pobreflix e EmbedFlix estão fora do ar ou com domínio à venda/estacionado; Megacineon e BoraAssistir usam só o Plenoflu. Internet Archive tem só 4 filmes em português.

## [1.5.3] — 2026-12-17

### Correções
- **Cine — vídeo pelo Plenoflu/vaiquecol:** muitos títulos (principalmente lançamentos) davam "Não foi possível extrair o vídeo". O player do vaiquecol traz no script ofuscado o ID do arquivo antes do hash real, e o app usava o primeiro. Agora o script é desempacotado e o hash da chamada `FirePlayer(...)` é usado, com os outros como reserva.

## [1.5.2] — 2026-12-17

### Novidades
- **Cine — catálogo alternativo:** se o RedeCanais cair ou não tiver o título buscado, a aba Cine passa a listar títulos do **Cinemeta** (por ID do IMDb) e toca pelo Plenoflu → vaiquecol. É um segundo caminho completo, de outro operador. Um aviso aparece uma vez por sessão quando ele está em uso. Favoritos e "continuar assistindo" funcionam com esses títulos.
- **Cine — reserva do Plenoflu:** se o próprio Plenoflu cair, o vídeo é buscado direto no vaiquecol (`embed2/{imdb}` para filmes e `embed2/{tmdb}-{t}-{e}` para séries).
- **Ajustes → Saúde das fontes:** botão que testa agora o YouTube (cliente principal de áudio), a JioSaavn, o servidor HiFi configurado, o RedeCanais, o Plenoflu e o Cinemeta, com status e latência de cada um. O app também registra no log local quando o YouTube passa a recusar o cliente principal de áudio.

### Segurança
- **Atualizador in-app (`AppUpdateManager`):** o APK baixado agora só é instalado após conferir o **SHA-256** publicado no `.sha256` da release, o nome do pacote e a **assinatura** (mesmo certificado da versão instalada). Downloads só são aceitos de `github.com/renatopatogov-debug/KAIRO/releases/download/` e redirecionamentos HTTPS→HTTP são bloqueados.
- **Tráfego sem TLS (`KairoCleartextPolicy`):** todos os clientes OkHttp (APIs, imagens e streams) promovem automaticamente `http://` para `https://` em hosts públicos; HTTP puro fica restrito a `localhost`, IPs de LAN e `*.local` (servidores self-hosted).
- **Backup:** sessão cifrada do Tomato (`kairo_tomato_session.xml`) excluída do backup em nuvem e da transferência entre aparelhos.
- **`KairoAudioService`:** apps externos conectados à sessão de mídia recebem apenas controles de transporte (play/pause/próxima/anterior/seek); o controle completo fica restrito ao próprio KAIRO e a controladores confiáveis do sistema.

### Correções
- **Leitor de mangá (modo Webtoon):** rolagem rápida não trava mais nem deixa páginas em branco. Cada página reserva sua altura antes de carregar e é decodificada no máximo na largura da tela × 4096 px (o Coil 3.0 não limita o tamanho do bitmap; tiras longas estouravam memória e o limite de textura da GPU).
- **Música — retomada após erro:** quando a URL de áudio expira (pausa longa, troca de rede), a nova tentativa automática continua do ponto onde parou em vez de reiniciar a faixa.
- **Música — HiFi:** durações em milissegundos (formato Monochrome/Tidal) eram lidas como segundos e todos os candidatos eram descartados; agora são normalizadas. Hosts públicos mais lentos não entram mais em *cooldown* só por perderem a corrida para outro host.
- **Cine:** fechar a tela durante o carregamento não dispara mais tentativas em todos os espelhos nem o fallback Plenoflu (o cancelamento era engolido).
- **Cine — séries pelo Plenoflu:** o fallback de séries estava quebrado (o Plenoflu trocou `/tv/{imdb}/{t}/{e}`, que agora dá 404, por `/tvshow/...` com a lista de servidores via `getOptions`). Adaptado ao formato novo, com escolha de áudio dublado/legendado conforme a preferência.
- **Música — HiFi público removido:** o host padrão `tracks.monochrome.st` passou a exigir sessão (`401 SESSION_REQUIRED`) e só atrasava o início das faixas na qualidade HiFi. HiFi agora depende de um Add-on configurado nos Ajustes; sem ele, a cadeia segue para JioSaavn 320k e YouTube.

### Manutenção
- Arquivos de UI muito grandes divididos por tela (`HomeTabView`, `YouTubeTabView`, `OtakuTabsViews`, `MusicDetailOverlays`, `SettingsOverlay`, `AnimeDetailOverlay`, `MangaDetailOverlay`, `MangaReaderOverlay`, `VideoPlayerOverlay`), sem mudança de comportamento.
- Removidos os operadores `!!` restantes (`AnimeProvider`, `MangasTabView`).
- Novos testes para `KairoCleartextPolicy`, para a validação de checksum/origem do atualizador, para o catálogo Cinemeta e para o novo formato de séries do Plenoflu.

## [1.5.1] — 2026-12-16
- Escala responsiva revisada em cabeçalhos, HUDs, modais e áreas inferiores (*insets*).

## [1.5.0] — 2026-12-16
- **Biblioteca:** controles de histórico, fila de downloads e melhorias de UX nos favoritos.
- **Cache inteligente:** pré-carregamento (`KairoSmartPrefetcher`) e presets de cache.
- **Cine:** DNS-over-HTTPS e *failover* entre espelhos do RedeCanais.

## [1.4.4] — 2026-12-16
- Serviço de download em segundo plano (`KairoDownloadService`), prévia na aba Início, botão **Próxima** na tela de bloqueio e actions do CI atualizadas para Node 24.

## [1.4.3] — 2026-12-16
- Downloads do **Cine** em área isolada, telas de detalhe offline unificadas e remoção de faixas da playlist por toque longo.
- YouTube: suporte ao novo padrão de assinatura no `YouTubeEjsParser`.

## [1.4.2] — 2026-12-15
- DNS IPv4-first por padrão; fallback **MWEB + PO Token + EJS** no YouTube.
- Recuperação de capas de anime quebradas e pipelines de áudio/rede paralelizados.

## [1.4.1] — 2026-12-15
- Carregamento mais rápido em Cine/Música, melhores fallbacks de capas de anime e corrida entre hosts HiFi públicos (o primeiro a responder vence).

## [1.4.0] — 2026-12-15
- Movimento tátil, mini-player recolhível, *pager*, *pull-to-refresh* e modo de baixo consumo estrito.

## [1.3.3] — 2026-12-13
- YouTube: sincronização de canais inscritos e vídeos curtidos da Conta Google.
- UI: *reflow* com `FlowRow`, validação de URLs, anéis de foco e transições de overlays.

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
