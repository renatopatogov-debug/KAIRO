# Política de Segurança (`SECURITY.md`)

## Versões Suportadas

| Versão / Canal | Status |
| --- | --- |
| `main` / Release assinada mais recente (`com.kairo.app`, `1.5.x`) | Suportada (recebe correções e atualizações) |
| Builds `debug` avulsas ou versões antigas | Sem suporte oficial |

---

## Como Reportar uma Vulnerabilidade

Por favor, **não** abra uma issue pública para relatar falhas de segurança.

1. Utilize o canal privado do GitHub (*Private vulnerability reporting*):
   - https://github.com/renatopatogov-debug/KAIRO/security/advisories/new
2. Inclua no relato:
   - Descrição clara do problema e impacto esperado;
   - Arquivo, componente ou provider afetado;
   - Passo a passo para reprodução.

---

## Escopo e Controles Implementados (Android)

- **Comunicação direta sem proxy intermediário (`KairoHttpClient`):**
  - Todas as requisições saem diretamente do dispositivo via `OkHttpClient`, respeitando a política configurada em [network_security_config.xml](app/src/main/res/xml/network_security_config.xml);
  - `KairoCleartextPolicy` promove `http://` para `https://` em qualquer host público e bloqueia redirecionamentos HTTPS→HTTP; HTTP sem TLS só é usado com `localhost`, IPs de LAN e `*.local` (servidores self-hosted configurados pelo usuário);
  - `KairoDnsPolicy` isola o DNS-over-HTTPS (Cloudflare `1.1.1.1`) exclusivamente aos domínios `mangadex.org` / `mangadex.network` quando ativado, mantendo os demais domínios no DNS direto do sistema.
- **Credenciais e dados do usuário (Local-First):**
  - Favoritos, histórico, progresso e downloads offline permanecem armazenados localmente em `filesDir` e Jetpack DataStore (`KairoStore` / `OfflineManager`);
  - O login opcional com Conta Google (`GoogleLoginOverlay` + `GoogleAuthManager`) autentica por `WebView` local e utiliza `SAPISIDHASH` diretamente contra os endpoints do YouTube/YT Music, sem servidor backend próprio nem armazenamento em nuvem de terceiros.
- **Integridade de Builds e Atualização In-App (`AppUpdateManager`):**
  - Builds de Release ([release.yml](.github/workflows/release.yml)) são compiladas com R8/ProGuard, assinadas com keystore fixo protegido via GitHub Actions Secrets, validadas com `apksigner verify` e acompanhadas de checksum `.sha256`;
  - O atualizador interno consulta exclusivamente `https://api.github.com/repos/renatopatogov-debug/KAIRO/releases/latest`, aceita downloads apenas de `github.com/renatopatogov-debug/KAIRO/releases/download/`, baixa o `.apk` em `cacheDir/updates/`, confere o **SHA-256** contra o `.sha256` da release, o nome do pacote e o certificado de assinatura (igual ao instalado) e só então aciona o instalador do Android via `FileProvider` não exportado (`${applicationId}.fileprovider`) mediante permissão explícita `REQUEST_INSTALL_PACKAGES`.

---

## Fora de Escopo

- Disponibilidade, *rate limits*, bloqueios regionais/ISP ou alterações de contrato em APIs e CDNs públicas de terceiros (YouTube/YT Music, AniList, ani.zip, AniSkip, Kitsu, Otakulogia, AnimesTVS, AnimeFire, animesfhd, MangaDex, MangaLivre, MangaLer, KakaManga, RedeCanais, Cinemeta, Deezer, JioSaavn e LRCLIB).
- Vulnerabilidades que exijam acesso físico ao aparelho desbloqueado, permissões `root` ou adulteração local do armazenamento do aplicativo.
