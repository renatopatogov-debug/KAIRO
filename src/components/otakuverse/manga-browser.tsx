"use client";

import { useEffect, useState } from "react";
import { BookOpen, Filter, Loader2, SearchX, X } from "lucide-react";
import { fetchJson } from "./use-async";
import { MangaCard, GridSkeleton, type MangaItemUI } from "./cards";
import type { Nav } from "./types";

const PAGE = 24;

const STATUS_OPTIONS = [
  { value: "", label: "Todos os status" },
  { value: "ongoing", label: "Em andamento" },
  { value: "completed", label: "Concluído" },
  { value: "hiatus", label: "Em hiato" },
  { value: "cancelled", label: "Cancelado" },
];

const DEMOGRAPHIC_OPTIONS = [
  { value: "", label: "Todas demografias" },
  { value: "shounen", label: "Shounen" },
  { value: "seinen", label: "Seinen" },
  { value: "shoujo", label: "Shoujo" },
  { value: "josei", label: "Josei" },
];

const SORT_OPTIONS = [
  { value: "", label: "Ordenar: Padrão" },
  { value: "followed", label: "Mais populares" },
  { value: "latest", label: "Capítulos recentes" },
  { value: "rating", label: "Melhor avaliados" },
];

export function MangaBrowser({ nav }: { nav: Nav }) {
  const [term, setTerm] = useState("");
  const [debounced, setDebounced] = useState("");
  const [status, setStatus] = useState("");
  const [demographic, setDemographic] = useState("");
  const [sort, setSort] = useState("");

  useEffect(() => {
    const t = setTimeout(() => setDebounced(term.trim()), 450);
    return () => clearTimeout(t);
  }, [term]);

  const listKey = `${debounced ? `search:${debounced}` : "popular"}:${status}:${demographic}:${sort}`;

  const [result, setResult] = useState<{
    key: string;
    items: MangaItemUI[];
    total: number;
    error: string | null;
  } | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const [loadMoreError, setLoadMoreError] = useState<{
    key: string;
    message: string;
  } | null>(null);

  const items = result?.key === listKey ? result.items : [];
  const total = result?.key === listKey ? result.total : 0;
  const loading = result?.key !== listKey;
  const error = result?.key === listKey ? result.error : null;
  const activeLoadMoreError =
    loadMoreError?.key === listKey ? loadMoreError.message : null;

  const buildUrl = (offset: number) => {
    const params = new URLSearchParams({
      offset: String(offset),
      limit: String(PAGE),
    });
    if (debounced) params.set("q", debounced);
    if (status) params.set("status", status);
    if (demographic) params.set("demographic", demographic);
    if (sort) params.set("sort", sort);
    return (debounced ? "/api/manga/search?" : "/api/manga/popular?") + params.toString();
  };

  useEffect(() => {
    const controller = new AbortController();
    let alive = true;
    fetchJson<{ total: number; items: MangaItemUI[] }>(buildUrl(0), {
      signal: controller.signal,
    })
      .then((d) => {
        if (alive && !controller.signal.aborted)
          setResult({ key: listKey, items: d.items, total: d.total, error: null });
      })
      .catch((e) => {
        if (
          !alive ||
          controller.signal.aborted ||
          (e instanceof Error && e.name === "AbortError")
        ) {
          return;
        }
        setResult({
          key: listKey,
          items: [],
          total: 0,
          error: e instanceof Error ? e.message : "Erro",
        });
      });
    return () => {
      alive = false;
      controller.abort();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [listKey]);

  const loadMore = async () => {
    if (loadingMore) return;
    setLoadingMore(true);
    setLoadMoreError(null);
    const reqKey = listKey;
    try {
      const d = await fetchJson<{ total: number; items: MangaItemUI[] }>(
        buildUrl(items.length),
      );
      setResult((prev) => {
        if (!prev || prev.key !== reqKey) return prev;
        const seen = new Set(prev.items.map((x) => x.id));
        return {
          ...prev,
          items: [...prev.items, ...d.items.filter((x) => !seen.has(x.id))],
        };
      });
    } catch (e) {
      setLoadMoreError({
        key: reqKey,
        message: e instanceof Error ? e.message : "Erro ao carregar mais",
      });
    }
    setLoadingMore(false);
  };

  const hasFilters = Boolean(status || demographic || sort);

  return (
    <div className="space-y-6">
      <div className="flex items-center gap-2">
        <BookOpen className="h-6 w-6 text-emerald-400" />
        <h1 className="text-2xl font-bold">Mangás</h1>
        {!loading && (
          <span className="ml-auto text-sm text-muted-foreground">
            {total.toLocaleString("pt-BR")} títulos
          </span>
        )}
      </div>

      <div className="flex flex-wrap items-center gap-2.5">
        <div className="relative min-w-[220px] flex-1 max-w-md">
          <input
            value={term}
            onChange={(e) => setTerm(e.target.value)}
            placeholder="Buscar mangá por nome (via MangaDex)..."
            className="h-10 w-full rounded-lg border border-input bg-card/70 px-3 text-sm placeholder:text-muted-foreground focus:border-emerald-500/70 focus:outline-none focus:ring-1 focus:ring-emerald-500/70"
            aria-label="Buscar mangá por nome"
          />
          {debounced !== term.trim() && (
            <Loader2 className="absolute right-3 top-1/2 h-4 w-4 -translate-y-1/2 animate-spin text-muted-foreground" />
          )}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <Filter className="hidden h-4 w-4 text-muted-foreground sm:block" aria-hidden />
          <select
            value={status}
            onChange={(e) => setStatus(e.target.value)}
            aria-label="Filtrar por status"
            className="h-10 rounded-lg border border-input bg-card/80 px-2.5 text-xs font-medium text-foreground focus:border-emerald-500/70 focus:outline-none"
          >
            {STATUS_OPTIONS.map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>

          <select
            value={demographic}
            onChange={(e) => setDemographic(e.target.value)}
            aria-label="Filtrar por demografia"
            className="h-10 rounded-lg border border-input bg-card/80 px-2.5 text-xs font-medium text-foreground focus:border-emerald-500/70 focus:outline-none"
          >
            {DEMOGRAPHIC_OPTIONS.map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>

          <select
            value={sort}
            onChange={(e) => setSort(e.target.value)}
            aria-label="Ordenar mangás"
            className="h-10 rounded-lg border border-input bg-card/80 px-2.5 text-xs font-medium text-foreground focus:border-emerald-500/70 focus:outline-none"
          >
            {SORT_OPTIONS.map((o) => (
              <option key={o.value} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>

          {hasFilters ? (
            <button
              type="button"
              onClick={() => {
                setStatus("");
                setDemographic("");
                setSort("");
              }}
              className="inline-flex h-10 items-center gap-1 rounded-lg border border-border/70 bg-secondary/70 px-2.5 text-xs font-semibold text-muted-foreground transition-colors hover:text-foreground"
            >
              <X className="h-3.5 w-3.5" /> Limpar
            </button>
          ) : null}
        </div>
      </div>

      {loading ? (
        <GridSkeleton />
      ) : error ? (
        <div className="rounded-xl border border-destructive/40 bg-destructive/10 p-6 text-center text-sm text-destructive">
          Falha ao carregar: {error}
        </div>
      ) : items.length === 0 ? (
        <div className="flex flex-col items-center gap-3 rounded-xl border border-border/60 py-16 text-muted-foreground">
          <SearchX className="h-10 w-10" />
          <p className="text-sm">Nenhum mangá encontrado com os filtros selecionados.</p>
        </div>
      ) : (
        <>
          <div className="grid grid-cols-2 gap-x-3 gap-y-5 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6">
            {items.map((m) => (
              <MangaCard
                key={m.id}
                manga={m}
                onClick={() => nav.push({ t: "manga-detail", id: m.id })}
              />
            ))}
          </div>
          {items.length < total ? (
            <div className="flex flex-col items-center gap-2 pt-2">
              {activeLoadMoreError ? (
                <p className="text-xs text-destructive">
                  Falha ao carregar mais: {activeLoadMoreError}
                </p>
              ) : null}
              <button
                onClick={loadMore}
                disabled={loadingMore}
                className="inline-flex items-center gap-2 rounded-lg border border-emerald-500/40 bg-emerald-950/30 px-6 py-2.5 text-sm font-semibold text-emerald-300 transition-colors hover:bg-emerald-950/60 disabled:opacity-60"
              >
                {loadingMore ? (
                  <Loader2 className="h-4 w-4 animate-spin" />
                ) : null}
                {loadingMore
                  ? "Carregando..."
                  : activeLoadMoreError
                    ? "Tentar novamente"
                    : "Carregar mais"}
              </button>
            </div>
          ) : null}
        </>
      )}
    </div>
  );
}
