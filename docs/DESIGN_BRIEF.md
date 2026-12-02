# KAIRO — Design Brief da Repaginada

> Raio-X da UI atual + plano em 2 camadas + direções de estilo. Decisões pendentes marcadas com **[DECIDIR]**.

## 1. Raio-X da UI (auditoria 2026-12)

| Métrica | Valor |
|---|---|
| Linhas de código nos componentes otakuverse | **10.693** (30 arquivos) |
| Maiores componentes | `library-sync-dialog` (977), `manga-detail` (808), `reader` (785), `anime-detail` (700), `player-panel` (646) |
| Cores de destaque cravadas nas classes | **5 famílias**: emerald (~82 ocorrências), fuchsia (~60), amber (~35), rose (~30), sky (~25) |
| Sistema de tokens (`globals.css`) | **Existe mas é ignorado pelos componentes** — `--primary`, `--card`, `--accent` etc. definidos no estilo shadcn, mapedos via `@theme inline`, sem uso real |
| Temas | Escuro, AMOLED (preto puro) e Claro, via classe `.dark` |

**Conclusão:** a identidade visual está distribuída em centenas de classes Tailwind cravadas. Trocar o tema hoje = revisar componente por componente. A repaginada precisa de uma **camada de tokens primeiro** para que o redesenho (e as próximas repaginadas) virem mudança de 1 arquivo.

## 2. Plano em 2 camadas

### Camada A — Centralização de tokens (engenharia, invisível ao usuário)

1. Definir **tokens semânticos** em `globals.css` por tema: `--accent` (cor de marca), `--accent-2` (secundária), `--success`, `--warning`, `--info`, `--surface-1/2/3` (elevações), `--glass` (translúcido), além dos existentes.
2. Mapear as 5 famílias cravadas para os tokens com **mapeamento conservador**:
   - emerald → `--success`/`--accent` conforme contexto (botões de ação vs. badges de DUB)
   - fuchsia/rose → `--accent`/`--accent-2` (marca, favoritos, LEG)
   - amber → `--warning` (DUB, avisos)
   - sky → `--info` (links, legendas)
3. Substituição por componente, um PR por componente (`develop` → `main`), começando pelos pequenos (`cards`, `header`, `hero`) para validar o padrão.
4. Regra nova para o projeto: **nenhuma cor cravada em componente novo** — só tokens.

### Camada B — Redesign visual (visível)

Aplicado por cima dos tokens: espaçamentos, raios, sombras, glassmorphism, tipografia, animações e a nova paleta escolhida em **[DECIDIR]**.

## 3. Direções de estilo — **[DECIDIR]** (escolher 1)

### (a) "Lapidar o OtakuVerse"
Manter a identidade atual (verde/fúcsia/âmbar) e só refinar: espaçamentos consistentes, cards com borda sutil + glow no hover, glass nos overlays do player e reader, transições suaves. Zero rebrand. Menor esforço, evolução natural do que os usuários já conhecem.

### (b) "KAIRO Neo" (rebrand completo)
Nova identidade: **violeta elétrico + ciano sobre grafite**, logo novo, splash novo, nome KAIRO no manifest/TWA. Visual "hub futurista" — gradientes discretos, cantos generosos, destaque neon nos elementos ativos. Inclui gerar novo ícone/splash.

### (c) "AMOLED Minimalista"
Preto puro como personagem: tipografia grande, bordas finas (1px, 8% opacidade), **um único accent**, cards sem sombra só com borda, vibe player de música premium. O tema Claro acompanha com papel quente. Foco em legibilidade e bateria (AMOLED).

## 4. Escopo da Camada B — **[DECIDIR]**

- **Opção 1 — Shell:** home, header, hero, cards, bottom tab bar, buscas, favoritos/biblioteca
- **Opção 2 — Shell + leitura/reprodução:** Opção 1 + skin do player (controles, overlay), leitor de mangá (barras, modos), dialogs
- **Opção 3 — Tudo:** Opção 2 + Arcade view e dialogs de sync/P2P

## 5. Rebrand — **[DECIDIR]**

- [ ] App passa a se chamar **KAIRO** dentro do APK? (manifest, splash, ícones, nome na tela inicial)
- [ ] Gerar novo logo/ícone (posso gerar por IA e refinar)
- [ ] `package.json` name → `kairo`? (cosmético)

## 6. Ordem sugerida de execução

1. Camada A completa (tokens + PRs de substituição)
2. Decisão de estilo aplicada (1 PR na `develop` muda tudo)
3. Camada B por área, priorizada pelas "dores" do usuário
4. Rebrand (se aprovado) por último — nome, ícone, splash
