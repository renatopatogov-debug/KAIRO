# Política de Segurança (`SECURITY.md`)

## Versões Suportadas

| Versão / Branch | Status |
| --- | --- |
| `main` (`0.2.x`) | Suportada (recebe atualizações e correções) |
| Demais branches / versões antigas | Sem suporte |

---

## Como Reportar uma Vulnerabilidade

Por favor, **não** abra uma issue pública para relatar falhas de segurança.

1. Utilize o canal privado de avisos de segurança do GitHub (*Private vulnerability reporting*):
   - https://github.com/renatopatogov-debug/OtakuVerse-netlify-src/security/advisories/new
2. Inclua no relato:
   - Descrição clara do problema e impacto esperado;
   - Rota, arquivo ou componente afetado;
   - Passo a passo ou prova de conceito para reprodução.

---

## Escopo e Controles Implementados

- **Proxies de mídia e imagens (`/api/hls`, `/api/img`, `/api/manga/page/*`, `/api/manga/cover/*`):**
  - Bloqueio anti-hotlink (`isCrossSiteHotlink`) rejeitando requisições `cross-site` / `Referer` externo para proteger banda do servidor;
  - Validação estrita de protocolo (`http:` / `https:`) e *allowlist* de domínios autorizados (`hostAllowed` / `isAllowed`) para mitigar SSRF;
  - Validação de segmentos de rota contra *path traversal* e caracteres de controle (`isSafePathSegment`);
  - Verificação de `Content-Type` em imagens bloqueando HTML, SVG, XML e texto (`isSafeImageContentType`) e limite de 25 MB com streaming direto (`MAX_IMAGE_BYTES`).
- **Headers HTTP & Isolamento de Terceiros:**
  - `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: SAMEORIGIN` e `Permissions-Policy` configurados em [netlify.toml](netlify.toml);
  - `<iframe>` da fonte alternativa isolado com atributo `sandbox` por padrão contra pop-ups e redirecionamentos.
- **Comunicação & Transferência P2P (GhostChat, Pure P2P Share & Sync Biblioteca):**
  - Sinalização efêmera criptografada com AES-GCM-256 (chave derivada do segredo em fragmento/token) e verificação visual DTLS SAS (4 emojis);
  - Rotas de relay e ICE (`/api/ghostchat/*`, `/api/p2p/*`) com validação estrita de formato, limite de payload e *rate limiting* por IP.
- **Dados do usuário e persistência:**
  - Não há contas de usuário, senhas ou banco de dados de perfis no servidor; favoritos, histórico e downloads offline ficam armazenados localmente no navegador (`localStorage` e Cache API).
- **Variáveis de ambiente:**
  - `TOMATO_TOKEN`, `GDRIVE_API_KEY`, `CF_TURN_*` / `TURN_*` e chaves de cache L2 podem ser definidas via variáveis de ambiente no Netlify (ou `.env.local` em desenvolvimento, ignorado pelo `.gitignore`), evitando exposição em código cliente.

---

## Fora de Escopo

- Disponibilidade, *rate limits*, bloqueios de DNS/CDN ou conteúdo retornado por APIs públicas de terceiros (MangaDex, Otakulogia, AniList, Kitsu, ani.zip, AniSkip, animesfhd, KakaManga, Tomato e Google Drive).
- Problemas que exijam acesso físico ao dispositivo do usuário ou manipulação direta do próprio `localStorage` / DevTools.
