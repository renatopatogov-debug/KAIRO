// Cliente server-side da API pública do MangaDex (https://api.mangadex.org).
// Documentação: https://api.mangadex.org/docs/

import { fetchMangaRelationTitles } from "@/lib/anilist";

const API = "https://api.mangadex.org";

/** Ordem de preferência de idiomas para exibição dos capítulos. */
export const LANG_PRIORITY = ["pt-br", "en", "es-la", "es"];

/* ---------- Tipos ---------- */

export interface MangaItem {
  id: string;
  title: string;
  altTitlePtBr?: string | null;
  altTitleEn?: string | null;
  description?: string | null;
  year?: number | null;
  status?: string | null;
  contentRating?: string | null;
  tags: string[];
  coverUrl: string | null;
  originalLanguage?: string | null;
  followedCount?: number | null;
  lastChapter?: string | null;
}

export interface ChapterItem {
  id: string;
  chapter: string | null;
  title: string | null;
  lang: string;
  pages: number;
  group?: string | null;
  publishAt: string;
  externalUrl?: string | null;
}

export interface MangaDetailResult {
  manga: MangaItem;
  author?: string | null;
  chapters: ChapterItem[];
  /** Fonte real dos capítulos (definido pela route detail): "mangadex" | "kakamanga". */
  source?: string;
  /** Total de capítulos por idioma (todos os langs) — a UI busca por idioma sob demanda. */
  langTotals?: Record<string, number>;
  /** Idioma cujos capítulos já vêm carregados no campo "chapters". */
  loadedLang?: string;
}

export interface ChapterPages {
  chapterId: string;
  pages: string[];
  total: number;
}

/* ---------- Helpers ---------- */

interface RawManga {
  id: string;
  attributes: {
    title: Record<string, string>;
    altTitles: Record<string, string>[];
    description: Record<string, string>;
    year: number | null;
    status: string | null;
    contentRating: string | null;
    originalLanguage: string | null;
    lastChapter: string | null;
    links?: Record<string, string>;
    tags: { attributes: { name: Record<string, string> } }[];
  };
  relationships: { id: string; type: string; attributes?: { fileName?: string } }[];
}

function pickTitle(manga: RawManga): string {
  const attrs = manga.attributes;
  const pt = attrs.altTitles.find((t) => t["pt-br"])?.["pt-br"];
  const en = attrs.title.en ?? attrs.altTitles.find((t) => t.en)?.en;
  const any =
    Object.values(attrs.title).find(Boolean) ??
    attrs.altTitles.map((t) => Object.values(t).find(Boolean)).find(Boolean);
  return pt ?? en ?? any ?? "Sem título";
}

function pickCanonicalTitle(manga: RawManga): string {
  const attrs = manga.attributes;
  return (
    attrs.title.en ??
    attrs.altTitles.find((t) => t.en)?.en ??
    attrs.title["ja-ro"] ??
    attrs.title.ja ??
    attrs.title.ko ??
    pickTitle(manga)
  );
}

function pickDescription(manga: RawManga): string | null {
  const d = manga.attributes.description;
  return d["pt-br"] ?? d.en ?? null;
}

function coverUrl(manga: RawManga, size: "256" | "512", title?: string): string | null {
  const cover = manga.relationships?.find(
    (r) => r.type === "cover_art" && r.attributes?.fileName,
  );
  const fileName = cover?.attributes?.fileName ? `${cover.attributes.fileName}.${size}.jpg` : "cover.jpg";
  const params = new URLSearchParams();
  if (title) params.set("title", title);
  const al = manga.attributes.links?.al;
  if (al) params.set("al", al);
  const qs = params.toString() ? `?${params.toString()}` : "";
  return `/api/manga/cover/${manga.id}/${fileName}${qs}`;

}

function toMangaItem(manga: RawManga, size: "256" | "512" = "256"): MangaItem {
  const title = pickTitle(manga);
  const canonical = pickCanonicalTitle(manga);
  const attrs = manga.attributes;
  const altEn =
    attrs.title.en ??
    attrs.altTitles.find((t) => t.en)?.en ??
    attrs.title["ja-ro"] ??
    null;
  return {
    id: manga.id,
    title,
    altTitlePtBr: attrs.altTitles.find((t) => t["pt-br"])?.["pt-br"] ?? null,
    altTitleEn: altEn,
    description: pickDescription(manga),
    year: attrs.year,
    status: attrs.status,
    contentRating: attrs.contentRating,
    tags: attrs.tags
      .map((t) => t.attributes.name.en ?? Object.values(t.attributes.name)[0])
      .filter(Boolean)
      .slice(0, 8),
    coverUrl: coverUrl(manga, size, canonical),
    originalLanguage: attrs.originalLanguage,
    lastChapter: attrs.lastChapter,
  };
}

async function mdFetch<T>(path: string, params: URLSearchParams): Promise<T> {
  const res = await fetch(`${API}${path}?${params.toString()}`, {
    headers: { Accept: "application/json", "User-Agent": "OtakuVerseDemo/1.0" },
    cache: "no-store",
    signal: AbortSignal.timeout(6_500),
  });
  if (!res.ok) throw new Error(`MangaDex HTTP ${res.status}`);
  return (await res.json()) as T;
}

const COMMON_FILTERS = {
  "includes[]": "cover_art",
  "contentRating[]": ["safe", "suggestive"],
  hasAvailableChapters: "true",
};

function buildListParams(
  extra: Record<string, string | string[]>,
): URLSearchParams {
  const p = new URLSearchParams();
  for (const [k, v] of Object.entries(COMMON_FILTERS)) {
    if (Array.isArray(v)) v.forEach((item) => p.append(k, item));
    else p.append(k, v);
  }
  for (const [k, v] of Object.entries(extra)) {
    if (Array.isArray(v)) v.forEach((item) => p.append(k, item));
    else p.append(k, v);
  }
  return p;
}

interface MdListResponse {
  total: number;
  data: RawManga[];
}

/* ---------- Endpoints ---------- */

export interface MangaListFilter {
  status?: string | null;
  demographic?: string | null;
  sort?: string | null;
}

const VALID_MANGA_STATUS = new Set(["ongoing", "completed", "hiatus", "cancelled"]);
const VALID_MANGA_DEMO = new Set(["shounen", "shoujo", "seinen", "josei"]);
const ORDER_FIELD: Record<string, string> = {
  followed: "order[followedCount]",
  latest: "order[latestUploadedChapter]",
  rating: "order[rating]",
  relevance: "order[relevance]",
};

function applyMangaFilter(
  extra: Record<string, string | string[]>,
  filter: MangaListFilter | undefined,
  defaultSortKey: string,
): Record<string, string | string[]> {
  const out = { ...extra };
  if (filter?.status && VALID_MANGA_STATUS.has(filter.status)) {
    out["status[]"] = [filter.status];
  }
  if (filter?.demographic && VALID_MANGA_DEMO.has(filter.demographic)) {
    out["publicationDemographic[]"] = [filter.demographic];
  }
  const orderKey =
    (filter?.sort && ORDER_FIELD[filter.sort]) || ORDER_FIELD[defaultSortKey];
  if (orderKey) out[orderKey] = "desc";
  return out;
}

export async function searchMangas(
  q: string,
  offset: number,
  limit: number,
  filter?: MangaListFilter,
): Promise<{ total: number; items: MangaItem[] }> {
  const p = buildListParams(
    applyMangaFilter(
      {
        title: q,
        limit: String(Math.min(limit, 32)),
        offset: String(offset),
      },
      filter,
      "relevance",
    ),
  );
  const json = await mdFetch<MdListResponse>("/manga", p);
  return { total: json.total, items: json.data.map((m) => toMangaItem(m)) };
}

export async function popularMangas(
  offset: number,
  limit: number,
  filter?: MangaListFilter,
): Promise<{ total: number; items: MangaItem[] }> {
  const p = buildListParams(
    applyMangaFilter(
      {
        limit: String(Math.min(limit, 32)),
        offset: String(offset),
      },
      filter,
      "followed",
    ),
  );
  const json = await mdFetch<MdListResponse>("/manga", p);
  return { total: json.total, items: json.data.map((m) => toMangaItem(m)) };
}

export async function latestMangas(
  offset: number,
  limit: number,
): Promise<{ total: number; items: MangaItem[] }> {
  const p = buildListParams({
    limit: String(Math.min(limit, 32)),
    offset: String(offset),
    "order[latestUploadedChapter]": "desc",
  });
  const json = await mdFetch<MdListResponse>("/manga", p);
  return { total: json.total, items: json.data.map((m) => toMangaItem(m)) };
}

/**
 * Contagem de capítulos por idioma (limit=1, só o total). Rápido — 1 request
 * por idioma em paralelo. Usado pela UI pra saber quais abas existem sem ter
 * que baixar todas as listas de capítulos.
 */
export async function langTotals(
  id: string,
): Promise<Record<string, number>> {
  const entries = await Promise.all(
    LANG_PRIORITY.map(async (lang): Promise<[string, number]> => {
      const p = new URLSearchParams({ limit: "1" });
      p.append("translatedLanguage[]", lang);
      for (const cr of ["safe", "suggestive"])
        p.append("contentRating[]", cr);
      p.append("includeExternalUrl", "0");
      try {
        const json = await mdFetch<{ total: number }>(
          `/manga/${id}/feed`,
          p,
        );
        return [lang, json.total];
      } catch {
        return [lang, 0];
      }
    }),
  );
  return Object.fromEntries(entries);
}

function feedParams(lang: string): URLSearchParams {
  const p = new URLSearchParams({ limit: "500", "order[chapter]": "desc" });
  p.append("translatedLanguage[]", lang);
  for (const cr of ["safe", "suggestive"]) p.append("contentRating[]", cr);
  p.append("includeExternalUrl", "0");
  p.append("includes[]", "scanlation_group");
  return p;
}

/** Capítulos de UM idioma selecionado (pagina até 2.000 itens para séries longas). */
export async function chaptersForLang(
  id: string,
  lang: string,
): Promise<{ chapters: ChapterItem[]; total: number }> {
  type FeedItem = {
    id: string;
    attributes: {
      chapter: string | null;
      title: string | null;
      translatedLanguage: string;
      pages: number;
      publishAt: string;
      externalUrl: string | null;
    };
    relationships: { id: string; type: string; attributes?: { name?: string } }[];
  };
  const mapItem = (c: FeedItem): ChapterItem => ({
    id: c.id,
    chapter: c.attributes.chapter,
    title: c.attributes.title,
    lang: c.attributes.translatedLanguage,
    pages: c.attributes.pages,
    group:
      c.relationships.find((r) => r.type === "scanlation_group")?.attributes
        ?.name ?? null,
    publishAt: c.attributes.publishAt,
  });

  const p0 = feedParams(lang);
  p0.set("limit", "500");
  p0.set("offset", "0");
  const first = await mdFetch<{ total: number; data: FeedItem[] }>(
    `/manga/${id}/feed`,
    p0,
  );

  const allRaw: FeedItem[] = [...(first.data ?? [])];
  const maxTotal = Math.min(first.total ?? 0, 2000);
  if (maxTotal > 500) {
    const offsets: number[] = [];
    for (let off = 500; off < maxTotal; off += 500) offsets.push(off);
    const pages = await Promise.allSettled(
      offsets.map((off) => {
        const p = feedParams(lang);
        p.set("limit", "500");
        p.set("offset", String(off));
        return mdFetch<{ total: number; data: FeedItem[] }>(`/manga/${id}/feed`, p);
      }),
    );
    for (const res of pages) {
      if (res.status === "fulfilled" && res.value.data?.length) {
        allRaw.push(...res.value.data);
      }
    }
  }

  const seen = new Set<string>();
  const chapters: ChapterItem[] = [];
  for (const item of allRaw) {
    if (seen.has(item.id)) continue;
    seen.add(item.id);
    chapters.push(mapItem(item));
  }
  return { chapters, total: first.total };
}

/** Busca leve apenas dos metadados/capa de um mangá (ideal para previews OG). */
export async function mangaMetaSummary(id: string): Promise<MangaItem | null> {
  if (!/^[0-9a-f-]{36}$/i.test(id)) return null;
  try {
    const p = new URLSearchParams({ "includes[]": "cover_art" });
    const json = await mdFetch<{ data: RawManga }>(`/manga/${id}`, p);
    return toMangaItem(json.data, "512");
  } catch {
    return null;
  }
}

/**
 * Detalhe do mangá + capítulos do idioma selecionado.
 * Busca o idioma requisitado e, se estiver vazio, percorre os demais idiomas de LANG_PRIORITY.
 */
export async function mangaDetail(
  id: string,
  preferredLang?: string | null,
): Promise<MangaDetailResult> {
  const pManga = new URLSearchParams();
  for (const inc of ["cover_art", "author", "artist"]) pManga.append("includes[]", inc);
  const json = await mdFetch<{ data: RawManga }>("/manga/" + id, pManga);
  const manga = toMangaItem(json.data, "512");

  const authorRel = json.data.relationships?.find((r) => r.type === "author");
  const authorName = (
    authorRel?.attributes as { name?: string } | undefined
  )?.name;

  const targetLang = preferredLang?.trim() || "pt-br";
  let chapters: ChapterItem[] = [];
  let total = 0;
  let loadedLang = targetLang;
  const langTotalsMap: Record<string, number> = {};

  const fallbackOrder = [
    targetLang,
    ...LANG_PRIORITY.filter((l) => l !== targetLang),
  ];

  for (const lang of fallbackOrder) {
    try {
      const res = await chaptersForLang(id, lang);
      langTotalsMap[lang] = res.total;
      if (res.chapters.length > 0) {
        chapters = res.chapters;
        total = res.total;
        loadedLang = lang;
        break;
      }
    } catch {
      langTotalsMap[lang] = 0;
    }
  }

  return {
    manga,
    author: authorName ?? null,
    chapters,
    langTotals: { ...langTotalsMap, [loadedLang]: total },
    loadedLang,
  };
}

export async function chapterPages(chapterId: string): Promise<ChapterPages> {
  const res = await fetch(`${API}/at-home/server/${chapterId}`, {
    headers: { Accept: "application/json", "User-Agent": "OtakuVerseDemo/1.0" },
    cache: "no-store",
    signal: AbortSignal.timeout(7_500),
  });
  if (!res.ok) throw new Error(`MangaDex HTTP ${res.status}`);
  const json = (await res.json()) as {
    baseUrl: string;
    chapter: { hash: string; data: string[] };
  };
  const { baseUrl, chapter } = json;
  const pages = (chapter.data ?? []).map(
    (img) =>
      `/api/manga/page/${chapter.hash}/${img}?b=${encodeURIComponent(baseUrl)}`,
  );
  return { chapterId, pages, total: pages.length };
}

/**
 * Recomendações de mangá. O MangaDex não tem endpoint de relações/recomendações,
 * então a cadeia é: (1) título do mangá; (2) obras relacionadas no AniList
 * (sequências, spin-offs, adaptações); (3) cada título relacionado resolvido
 * de volta no MangaDex via busca (melhor match de relevância).
 */
export async function mangaRecommendations(
  id: string,
): Promise<MangaItem[]> {
  // 1. Título do próprio mangá (fetch leve, só o self).
  let candidates: string[] = [];
  let selfTitle: string;
  try {
    const pSelf = new URLSearchParams({ "includes[]": "cover_art" });
    const self = await mdFetch<{ data: RawManga }>(`/manga/${id}`, pSelf);
    selfTitle = pickTitle(self.data);
    // O título exibido (pt-br) pode não existir no AniList — tentamos
    // todos os candidatos: pt-br, en, romaji, nativo.
    candidates = [
      self.data.attributes.title.en,
      self.data.attributes.title["ja-ro"],
      self.data.attributes.title.ja,
      self.data.attributes.title.ko,
      self.data.attributes.title.zh,
      ...self.data.attributes.altTitles.map((t) => t.en),
    ]
      .filter((t): t is string => !!t)
      .slice(0, 4);
  } catch {
    return [];
  }

  // 2. Relacionadas no AniList (tenta candidatos até achar um Media com relações).
  let related: Awaited<ReturnType<typeof fetchMangaRelationTitles>> = [];
  for (const cand of candidates) {
    related = await fetchMangaRelationTitles(cand);
    if (related.length > 0) break;
  }
  if (related.length === 0) return [];

  // 3. Resolve cada título no MangaDex em lotes paralelos de 4 (preservando ordem).
  const seenIds = new Set<string>([id]);
  const seenTitles = new Set<string>([selfTitle.toLowerCase()]);
  const out: MangaItem[] = [];
  const BATCH_SIZE = 4;
  for (let i = 0; i < related.length && out.length < 10; i += BATCH_SIZE) {
    const batch = related.slice(i, i + BATCH_SIZE);
    const settled = await Promise.allSettled(
      batch.map((rel) => searchMangas(rel.title, 0, 1)),
    );
    for (const res of settled) {
      if (out.length >= 10) break;
      if (res.status !== "fulfilled") continue;
      const hit = res.value.items[0];
      if (
        hit &&
        !seenIds.has(hit.id) &&
        !seenTitles.has(hit.title.toLowerCase())
      ) {
        seenIds.add(hit.id);
        seenTitles.add(hit.title.toLowerCase());
        out.push(hit);
      }
    }
  }
  return out;
}
