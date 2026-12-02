# OtakuVerse — API Reference

> Documento de referência vivo: TODAS as APIs externas usadas pelo projeto, todas as rotas internas, a camada de cache e o diário de investigações de fontes (incluindo as negativas — para nunca repetir trabalho).
> Última atualização: 2026-12-02 · Release v2.0.0 · 33 rotas · 14 libs server-side.

---

## 1. Arquitetura de acesso (regra de ouro)

O **browser nunca fala direto com as fontes**: tudo passa por rotas Next.js (`src/app/api/**/route.ts`) que viram **Netlify Functions** via `@netlify/plugin-nextjs`. Isso resolve CORS, esconde chaves (`TOMATO_TOKEN`, `GDRIVE_API_KEY`, `CF_TURN_*`) e permite cache.

- **Runtime:** rotas leituras simples em **Edge**; rotas com proxy de stream, sinalização P2P ou transformação pesada em **Node**.
- **Cache:** função `cached()` (`src/lib/cache.ts`) — L1 em RAM por instância, L2 opcional distribuído (Upstash Redis REST / Netlify Blobs) quando as env vars existem. Em serverless o L1 quase não aproveita — o cache que importa é o da **borda Netlify** (`Netlify-Vary` + `stale-while-revalidate`, configurado rota a rota no `netlify.toml`).
- **Timeouts upstream:** calibrados em `<= 6.5s` para não estourar o teto de 10s das Functions (exceção: recomendações com 26s).
- **Estado:** zero estado no servidor — listas, favoritos e histórico vivem no `localStorage` + Cache API do cliente (`src/lib/local-store.ts`).

---

## 2. APIs externas em produção

| API | Base URL | Lib | Uso no app |
|---|---|---|---|
| **AniList** (GraphQL) | `https://graphql.anilist.co` | `anilist.ts` | Catálogo trending, busca, enriquecimento (notas, títulos pt-BR, capa), recomendações, capas com fallback |
| **ani.zip** | `https://api.ani.zip/mappings?anilist_id={id}` | `anizip.ts` | Títulos localizados pt-BR, metadados por episódio |
| **AniSkip** | `https://api.aniskip.com/v2/skip-times/{malId}/{episode}` | `aniskip.ts` | Pular abertura/encerramento (atalho `S`) |
| **MangaDex** | `https://api.mangadex.org` | `mangadex.ts` | Catálogo/busca de mangás, capítulos e páginas (`chaptersForLang`: loop offset com `PAGE=500`, teto 3000) |
| **KakaManga** | `https://www.kakamanga.com` (CDN de imagens `img-r1.2xstorage.com` / `imgs-1.2xstorage.com`) | `kakamanga.ts` | 2ª fonte de mangás (fallback de capítulos); chaves compostas `kaka__{slug}__{chapterSlug}` |
| **Otakulogia** (GraphQL) | `https://api.otakulogia.com/graphql` | `otakulogia.ts` | Catálogo de animes (latest/category/detail/search) |
| **Tomato** | `https://prod-api.tomatoanimes.com` + `https://edge.betomato.com` (requer `TOMATO_TOKEN`) | `tomato.ts` | Player 1080p FHD com DUB/LEG e failover automático |
| **animesfhd** | `https://animesfhd.net` | `animesfhd.ts` | Fonte HLS (reproduzida via `hls.js` através do proxy `/api/hls`) |
| **Fallback anime** | `https://assistiranimesonline.net` + `https://animesonline.cloud`; player `https://myembed.biz/serie/{tmdbId}/{season}/{episode}` | `fallback-anime.ts` | Fontes de reserva (embed em `sandbox` contra pop-ups) |
| **Kitsu** | `https://kitsu.io/api/edge/manga` | `manga/cover/[mangaId]/[fileName]` | Fallback de capas de mangá (cadeia AniList → Kitsu → MangaDex) |
| **Google Drive API v3** | `https://www.googleapis.com/drive/v3/files` (requer `GDRIVE_API_KEY`) | `arcade/acervo` | Acervo Print & Play sem expor a chave no HTML |
| **Cloudflare TURN** | `https://rtc.live.cloudflare.com/v1/turn/keys/` (requer `CF_TURN_*`/`TURN_*`) | `ghostchat/ice` | Credenciais efêmeras TURN para NAT simétrico (GhostChat) |
| **Firebase RTDB** | `https://ghostapp-b5dfc-default-rtdb.firebaseio.com` | `ghostchat/signal`, `p2p/signal` | Sinalização WebRTC (salas/códigos de pareamento) |

---

## 3. Rotas internas (33)

### 3.1 AniList (4)

| Rota | Método | Params | Runtime | Cache CDN |
|---|---|---|---|---|
| `/api/anilist/trending` | GET | `limit` | edge | SWR, `Netlify-Vary: query=limit` |
| `/api/anilist/enrich` | GET | `name`, `nameEn` | edge | SWR, `query=name\|nameEn` |
| `/api/anilist/recs` | GET | `name`, `nameEn` | edge | SWR, `query=name\|nameEn` |
| `/api/anilist/batch` | POST | body com lista | node | **no-store** (POST) |

### 3.2 Anime — Otakulogia (5)

| Rota | Método | Params | Runtime | Cache CDN |
|---|---|---|---|---|
| `/api/anime/latest` | GET | `offset`, `limit`, `audioType` | edge | SWR |
| `/api/anime/category` | GET | `categoryId`, `offset`, `limit`, `audioType` | edge | SWR |
| `/api/anime/categories` | GET | — | edge | SWR |
| `/api/anime/detail` | GET | `cid`, `tid` | edge | SWR |
| `/api/anime/search` | GET | `q`, `offset`, `limit` | edge | SWR |

### 3.3 Anime — fontes alternativas (9)

| Rota | Método | Params | Runtime | Cache CDN |
|---|---|---|---|---|
| `/api/anime/sfhd-search` | GET | `q` | node | no-store |
| `/api/anime/sfhd-match` | GET | `title`, `mal` | node | no-store |
| `/api/anime/sfhd-detail` | GET | `seriesId` | node | no-store |
| `/api/anime/sfhd-source` | GET | `episodeId` | node | no-store |
| `/api/anime/sfhd-sub` | GET | `episodeId` | node | `max-age=3600`, `query=episodeId` |
| `/api/anime/fallback-search` | GET | `q` | node | no-store |
| `/api/anime/fallback-detail` | GET | `slug` | node | no-store |
| `/api/anime/tomato-match` | GET | `title`, `audio` | node | no-store |
| `/api/anime/tomato-source` | GET | `animeId`, `episodeId`, `seasonNumber`, `epNumber`, `audio` | node | no-store |

### 3.4 Mangá (8)

| Rota | Método | Params | Runtime | Cache CDN |
|---|---|---|---|---|
| `/api/manga/popular` | GET | `offset`, `limit`, `status`, `demographic`, `sort` | edge | SWR |
| `/api/manga/search` | GET | `q`, `offset`, `limit`, `status`, `demographic`, `sort` | edge | SWR |
| `/api/manga/detail` | GET | `id`, `lang`, `source` (`kakamanga` seleciona a 2ª fonte) | edge | SWR |
| `/api/manga/chapters` | GET | `id`, `lang` | edge | SWR |
| `/api/manga/pages` | GET | `chapterId` | node | no-store |
| `/api/manga/recommendations` | GET | `id` (cadeia AniList → MangaDex `nodes`) | edge | SWR |
| `/api/manga/page/[...slug]` | GET | `b` (b64 do alvo no CDN MangaDex/KakaManga) | node | no-store |
| `/api/manga/cover/[mangaId]/[fileName]` | GET | `title`, `al` | edge | TTL 7 dias, nunca cacheia placeholder/SVG |

### 3.5 Proxies de mídia (2)

| Rota | Método | Params | Runtime | Notas |
|---|---|---|---|---|
| `/api/hls` | GET | `u` | node | Proxy HLS do animesfhd (rewriting de playlist + segmentos) |
| `/api/img` | GET | `u` | node | Proxy de imagens com anti-hotlink (MangaDex/KakaManga) |

### 3.6 Skip, P2P e Arcade (5)

| Rota | Método | Params | Runtime | Notas |
|---|---|---|---|---|
| `/api/skip-times` | GET | `malId`, `ep`, `length` | edge | AniSkip |
| `/api/ghostchat/signal` | GET/POST | `code`, `key` | node | Sinalização Firebase, **no-store** |
| `/api/ghostchat/ice` | GET | — | node | TURN efêmero Cloudflare |
| `/api/p2p/signal` | GET/POST | `room`, `code`, `clientId` | node | Sinalização Pure P2P Share, **no-store** |
| `/api/arcade/acervo` | GET | `refresh` | edge | Google Drive, chave nunca vai ao HTML |

---

## 4. Variáveis de ambiente (`.env.example`)

| Var | Obrigatória? | Uso |
|---|---|---|
| `TOMATO_TOKEN` | opcional | Fonte Tomato 1080p |
| `GDRIVE_API_KEY` | opcional | Acervo Print & Play |
| `CF_TURN_*` / `TURN_*` | opcional | TURN para NAT simétrico (GhostChat/P2P) |
| Credenciais de L2 (Upstash/Blobs) | opcional | Cache distribuído via `cached()` |

Sem as opcionais o app degrada com elegância: fontes/TURN desativados e cache só L1 + borda.

---

## 5. Padrão para integrar uma fonte nova

1. **Lib server-side** em `src/lib/<fonte>.ts` com `BASE`, headers simulando browser e parsers.
2. **Chaves compostas** nos IDs: `<fonte>__{slug}__{chapterSlug}` (ex.: `kaka__...`) — permite misturar fontes na mesma UI sem colisão.
3. **Tudo via `cached()`** com TTL adequado; resultado vazio NUNCA é cacheado (bump `:v2:` na chave se precisar invalidar).
4. **Rota fina** em `src/app/api/...` expondo só o necessário + registrar `Netlify-Vary` no `netlify.toml` (GET) ou `no-store` (POST/stream).
5. **Failover no cliente:** a UI tenta a fonte primária e cai para as alternativas (padrão do player: Otakulogia → Tomato → animesfhd; padrão do mangá: MangaDex → KakaManga).

---

## 6. Diário de investigações de fontes (positivas E negativas)

| Fonte | Status | Conclusão |
|---|---|---|
| **MangaDex** | ✅ Ativa | Fonte primária de mangá; loop offset `PAGE=500` com teto 3000 capítulos |
| **KakaManga** | ✅ Ativa | 2ª fonte; venceu o ciclo de avaliação de 2026-10 |
| **comix.to** | 🔍 Avaliada | Ciclo da 2ª fonte; a escolhida foi KakaManga |
| **Otakulogia / Tomato / animesfhd / fallback** | ✅ Ativas | Failover triplo do player de anime |
| **Sakura Mangás** | ❌ Descartada | Cloudflare impenetrável; workaround é a extensão Mihon |
| **MangaMillion** | ❌ Descartada | Mesmo motivo (Cloudflare) |
| **NiAdd** (`br.niadd.com`) | ❌ Descartada (2026-11) | Investigação concluída sem integração — "bola pra frente" |
| **MangaPark** | ⚰️ Morto (2026-12) | `.com` → 302 para `.net`; `.net` inacessível; `.me` erro 436; comunidade reporta fim do site |
| **ComicPark** (`comicpark.org`) | ⚰️ Novelo fechado (2026-12) | O redirect do MangaPark levava aqui; o domínio agora cai em `forsale.godaddy.com` — **estacionado à venda**. Não há nada para integrar |
| **MangaPlus (Shueisha)** | 🟢 **Recomendada — ver §7** | API oficial, JSON, pt-BR oficial; pendente só o teste real nas Functions da Netlify |
| **Kamirama-Plugin** (GitHub) | ⏳ Lead pendente | Repositório de plugins a garimpar |

---

## 7. MangaPlus — rascunho de integração (próxima fonte recomendada)

API **oficial** da Shueisha (mesma que o site/app MangaPlus consome). Não precisa de RE agressiva nem de headers exóticos.

### 7.1 Endpoints (web API, JSON)

Base: `https://jumpg-webapi.tokyo-cdn.com/api` (a variante de app é `jumpg-api.tokyo-cdn.com/api`, protobuf, com `OS`/`VER`).

```
GET /title_list/all?format=json&lng=ptbr        → catálogo completo (Webtoon + Magazine)
GET /title_list/ranking?format=json&lng=ptbr    → ranking
GET /title_list/schedule?format=json&lng=ptbr   → calendário de lançamentos por dia da semana
GET /web/manga/detail?manga_id={id}&format=json → detalhes + capítulos por idioma
GET /web/page/viewer?chapter_id={id}&format=json → páginas do capítulo
```

- `lng=ptbr` é suportado **oficialmente** (tradução PT-BR da própria Shueisha).
- Respostas são protobuf-like envolto em JSON (`title_list_all.titleList[].title`, `titleDetailView.chapterList[]`).

### 7.2 Imagens embaralhadas (descrambling)

O viewer retorna `multi_page_image` com `encryptionKey` (0–63). As imagens vêm **embaralhadas**: 4 faixas horizontais, cada uma dividida em ladrilhos reordenados conforme a chave — o desencaixamento é client-side, idêntico ao que a extensão Mihon MangaPlus faz. O leitor Webtoon do OtakuVerse já renderiza via proxy (`/api/manga/page/...`), então o descramble pode entrar **na própria rota Node** (canvas server-side não existe — fazer no cliente com `<canvas>` no `reader.tsx` ou devolver a imagem já desfeita via Service Worker). Custo: pequeno atraso por página.

### 7.3 Riscos e mitigações

| Risco | Realidade | Mitigação |
|---|---|---|
| **Ban de IP de datacenter** | Confirmado: sandbox e faixas de nuvem recebem `403` do nginx (também relatado em `kerbaras/mangas` issue #28). IPs residenciais respondem normal | Primeiro teste: chamar de dentro de uma Netlify Function. Se as faixas da Netlify forem banidas, usar proxy intermediário barato (Cloudflare Worker / Deno Deploy) na frente |
| Catálogo | Só títulos Shueisha (One Piece, JJK, One-Punch Man, Boruto...), com janela de capítulos grátis por obra | Tratar como **fonte complementar** oficial, não substituta de MangaDex/KakaManga |
| Capas | CDN próprio | Reaproveitar `/api/img` |

### 7.4 Plano de integração (quando aprovado)

1. `src/lib/mangaplus.ts` — cliente JSON com chaves `mpls__{titleId}__{chapterId}`.
2. `source=mangaplus` em `/api/manga/detail|chapters`; descramble no `reader.tsx` via canvas.
3. Fallback: MangaDex → KakaManga → MangaPlus.
4. Registrar `Netlify-Vary` no `netlify.toml` e atualizar este doc.

---

## 8. Mapa rápido das libs (`src/lib`)

| Lib | Papel |
|---|---|
| `anilist.ts` | Cliente GraphQL AniList |
| `animesfhd.ts` | Fonte animesfhd (busca/detalhe/subs) |
| `aniskip.ts` | Tempos de abertura/encerramento |
| `anizip.ts` | Mapeamentos AniList → episódios/pt-BR |
| `cache.ts` | `cached()` L1/L2 + integração Netlify |
| `downloads.ts` | Downloads offline (persistência de storage) |
| `fallback-anime.ts` | Fontes de reserva + myembed |
| `image-proxy.ts` | Regras do proxy `/api/img` |
| `kakamanga.ts` | 2ª fonte de mangá |
| `local-store.ts` | Estado local (localStorage + Cache API) |
| `mangadex.ts` | Fonte primária de mangá |
| `otakulogia.ts` | Catálogo de anime |
| `tomato.ts` | Tomato 1080p |
| `utils.ts` | Helpers compartilhados |
