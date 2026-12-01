"use client";

import { useEffect, useRef, useState } from "react";
import {
  ArrowLeft,
  BookOpen,
  Clapperboard,
  Clock,
  Download as DownloadIcon,
  Gamepad2,
  Heart,
  Loader2,
  Moon,
  Search,
  Sparkles,
  Sun,
  X,
} from "lucide-react";
import { cn } from "@/lib/utils";
import {
  addRecentSearch,
  clearRecentSearches,
  type ThemePref,
  useFavorites,
  useRecentSearches,
  useThemePref,
} from "@/lib/local-store";
import { useDownloads } from "@/lib/downloads";
import { Poster, type AnimeItemUI, type MangaItemUI } from "./cards";
import { fetchJson } from "./use-async";
import type { StackItem } from "./types";

const NEXT_THEME: Record<ThemePref, ThemePref> = {
  dark: "amoled",
  amoled: "light",
  light: "dark",
};

const THEME_LABELS: Record<ThemePref, string> = {
  dark: "Tema: Escuro",
  amoled: "Tema: Preto AMOLED",
  light: "Tema: Claro",
};

export function Header({
  current,
  canBack,
  onBack,
  onNavigate,
  onOpenItem,
  onSearch,
}: {
  current: StackItem;
  canBack: boolean;
  onBack: () => void;
  onNavigate: (item: StackItem) => void;
  onOpenItem?: (item: StackItem) => void;
  onSearch: (q: string) => void;
}) {
  const openTarget = onOpenItem ?? onNavigate;
  const searchQuery = current.t === "search" ? current.q : null;
  const [termState, setTermState] = useState<{
    queryKey: string | null;
    value: string;
  }>({ queryKey: searchQuery, value: searchQuery ?? "" });
  const term =
    searchQuery != null && termState.queryKey !== searchQuery
      ? searchQuery
      : termState.value;

  const [dropdownOpen, setDropdownOpen] = useState(false);
  const [debouncedTerm, setDebouncedTerm] = useState("");
  const [liveState, setLiveState] = useState<{
    q: string;
    animes: AnimeItemUI[];
    mangas: MangaItemUI[];
  } | null>(null);

  const formBoxRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);

  const { entries: favs } = useFavorites();
  const { entries: dls } = useDownloads();
  const recentSearches = useRecentSearches();
  const [theme, setTheme] = useThemePref();

  // Atalho global Ctrl+K / Cmd+K ou "/" para focar a busca instantânea
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const k = e.key.toLowerCase();
      if ((e.ctrlKey || e.metaKey) && k === "k") {
        e.preventDefault();
        inputRef.current?.focus();
        inputRef.current?.select();
        setDropdownOpen(true);
        return;
      }
      if (e.key === "Escape" && dropdownOpen) {
        setDropdownOpen(false);
        inputRef.current?.blur();
        return;
      }
      if (e.key === "/" && !e.ctrlKey && !e.metaKey && !e.altKey) {
        const t = e.target as HTMLElement | null;
        if (
          t &&
          (t.tagName === "INPUT" ||
            t.tagName === "TEXTAREA" ||
            t.tagName === "SELECT" ||
            t.isContentEditable)
        ) {
          return;
        }
        e.preventDefault();
        inputRef.current?.focus();
        setDropdownOpen(true);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [dropdownOpen]);

  // Fecha o dropdown ao clicar fora
  useEffect(() => {
    if (!dropdownOpen) return;
    const onPointerDown = (e: PointerEvent) => {
      if (formBoxRef.current && !formBoxRef.current.contains(e.target as Node)) {
        setDropdownOpen(false);
      }
    };
    window.addEventListener("pointerdown", onPointerDown);
    return () => window.removeEventListener("pointerdown", onPointerDown);
  }, [dropdownOpen]);

  // Debounce da busca instantânea (280ms)
  useEffect(() => {
    const trimmed = term.trim();
    const id = setTimeout(
      () => setDebouncedTerm(trimmed.length >= 2 ? trimmed : ""),
      280,
    );
    return () => clearTimeout(id);
  }, [term]);

  // Busca paralela de sugestões Anime + Mangá no dropdown
  useEffect(() => {
    if (!dropdownOpen || debouncedTerm.length < 2) return;
    const controller = new AbortController();
    let alive = true;
    const q = debouncedTerm;

    Promise.allSettled([
      fetchJson<{ items: AnimeItemUI[] }>(
        `/api/anime/search?q=${encodeURIComponent(q)}&limit=4`,
        { signal: controller.signal },
      ),
      fetchJson<{ items: MangaItemUI[] }>(
        `/api/manga/search?q=${encodeURIComponent(q)}&limit=4`,
        { signal: controller.signal },
      ),
    ]).then(([anRes, mgRes]) => {
      if (!alive || controller.signal.aborted) return;
      setLiveState({
        q,
        animes: anRes.status === "fulfilled" ? (anRes.value.items ?? []).slice(0, 4) : [],
        mangas: mgRes.status === "fulfilled" ? (mgRes.value.items ?? []).slice(0, 4) : [],
      });
    });

    return () => {
      alive = false;
      controller.abort();
    };
  }, [dropdownOpen, debouncedTerm]);

  const submitSearch = (query: string) => {
    const clean = query.trim();
    if (!clean) return;
    addRecentSearch(clean);
    setDropdownOpen(false);
    inputRef.current?.blur();
    onSearch(clean);
  };

  const liveLoading =
    dropdownOpen && debouncedTerm.length >= 2 && liveState?.q !== debouncedTerm;
  const liveAnimes = liveState?.q === debouncedTerm ? liveState.animes : [];
  const liveMangas = liveState?.q === debouncedTerm ? liveState.mangas : [];

  const active =
    current.t === "home"
      ? "home"
      : current.t === "animes" ||
          current.t === "anime-detail" ||
          current.t === "sfhd-detail" ||
          current.t === "fallback-detail"
        ? "animes"
        : current.t === "mangas" ||
            current.t === "manga-detail" ||
            current.t === "reader"
          ? "mangas"
          : current.t === "arcade"
            ? "arcade"
            : current.t === "favorites"
              ? "favorites"
              : current.t === "downloads"
                ? "downloads"
                : null;

  const tabs: {
    key: "home" | "animes" | "mangas" | "arcade" | "downloads";
    label: string;
    item: StackItem;
  }[] = [
    { key: "home", label: "Início", item: { t: "home" } },
    { key: "animes", label: "Animes", item: { t: "animes" } },
    { key: "mangas", label: "Mangás", item: { t: "mangas" } },
    { key: "arcade", label: "Arcade", item: { t: "arcade" } },
    { key: "downloads", label: "Downloads", item: { t: "downloads" } },
  ];

  const showMobileBottomNav = current.t !== "reader";

  return (
    <>
      <header className="sticky top-0 z-50 border-b border-border/60 bg-background/85 backdrop-blur-md">
        <div className="mx-auto flex w-full max-w-7xl items-center gap-2.5 px-3 py-2.5 sm:gap-3 sm:px-4 sm:py-3">
          {canBack ? (
            <button
              onClick={onBack}
              className="rounded-lg p-2 text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground"
              aria-label="Voltar"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
          ) : null}

          <button
            onClick={() => onNavigate({ t: "home" })}
            className="flex shrink-0 items-center gap-2"
            aria-label="OtakuVerse — Início"
          >
            <span className="relative flex h-8 w-8 items-center justify-center rounded-lg bg-gradient-to-br from-fuchsia-600 to-violet-700 shadow-md shadow-fuchsia-950/50">
              <Sparkles className="h-4 w-4 text-white" />
            </span>
            <span className="hidden text-lg font-extrabold tracking-tight sm:block">
              <span className="bg-gradient-to-r from-fuchsia-400 to-violet-400 bg-clip-text text-transparent">
                OtakuVerse
              </span>
            </span>
          </button>

          <nav className="hidden items-center gap-1 md:flex" aria-label="Navegação">
            {tabs.map((tab) => (
              <button
                key={tab.key}
                type="button"
                onClick={() => onNavigate(tab.item)}
                aria-current={active === tab.key ? "page" : undefined}
                className={cn(
                  "rounded-lg px-3 py-1.5 text-sm font-medium transition-colors",
                  active === tab.key
                    ? "bg-secondary text-foreground"
                    : "text-muted-foreground hover:text-foreground",
                )}
              >
                {tab.label}
              </button>
            ))}
          </nav>

          <div
            ref={formBoxRef}
            className="relative ml-auto flex w-full max-w-md items-center gap-1.5 sm:gap-2"
          >
            <form
              className="relative w-full"
              role="search"
              onSubmit={(e) => {
                e.preventDefault();
                submitSearch(term);
              }}
            >
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
              <input
                ref={inputRef}
                value={term}
                onFocus={() => setDropdownOpen(true)}
                onChange={(e) => {
                  setTermState({ queryKey: searchQuery, value: e.target.value });
                  setDropdownOpen(true);
                }}
                placeholder="Buscar animes e mangás..."
                className="h-10 w-full rounded-lg border border-input bg-card/70 pl-9 pr-8 text-sm text-foreground placeholder:text-muted-foreground focus:border-fuchsia-500/70 focus:outline-none focus:ring-1 focus:ring-fuchsia-500/70 lg:pr-14"
                aria-label="Buscar animes e mangás"
              />
              {term ? (
                <button
                  type="button"
                  onClick={() => {
                    setTermState({ queryKey: searchQuery, value: "" });
                    inputRef.current?.focus();
                  }}
                  className="absolute right-2 top-1/2 -translate-y-1/2 rounded p-1 text-muted-foreground hover:text-foreground"
                  aria-label="Limpar busca"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              ) : (
                <kbd className="pointer-events-none absolute right-2 top-1/2 hidden -translate-y-1/2 rounded border border-border/80 bg-secondary/70 px-1.5 py-0.5 text-[10px] font-semibold text-muted-foreground lg:inline">
                  Ctrl K
                </kbd>
              )}

              {/* Dropdown de busca instantânea */}
              {dropdownOpen &&
              (term.trim().length >= 2 || recentSearches.length > 0) ? (
                <div className="absolute left-0 right-0 top-[calc(100%+6px)] z-50 max-h-[75vh] overflow-y-auto rounded-xl border border-border/80 bg-popover p-2.5 text-popover-foreground shadow-2xl">
                  {term.trim().length < 2 ? (
                    <div className="space-y-1.5">
                      <div className="flex items-center justify-between px-1.5">
                        <span className="text-[11px] font-semibold uppercase tracking-wide text-muted-foreground">
                          Buscas recentes
                        </span>
                        <button
                          type="button"
                          onClick={clearRecentSearches}
                          className="text-[11px] text-muted-foreground hover:text-foreground"
                        >
                          Limpar
                        </button>
                      </div>
                      <div className="flex flex-wrap gap-1.5 px-1 pt-0.5">
                        {recentSearches.map((r) => (
                          <button
                            key={r}
                            type="button"
                            onClick={() => submitSearch(r)}
                            className="inline-flex items-center gap-1 rounded-full border border-border/70 bg-secondary/60 px-2.5 py-1 text-xs font-medium hover:border-fuchsia-500/50 hover:text-foreground"
                          >
                            <Clock className="h-3 w-3 text-muted-foreground" />
                            {r}
                          </button>
                        ))}
                      </div>
                    </div>
                  ) : liveLoading ? (
                    <div className="flex items-center justify-center gap-2 py-6 text-xs text-muted-foreground">
                      <Loader2 className="h-4 w-4 animate-spin text-fuchsia-400" />
                      Buscando sugestões...
                    </div>
                  ) : liveAnimes.length === 0 && liveMangas.length === 0 ? (
                    <div className="space-y-2 py-3 text-center">
                      <p className="text-xs text-muted-foreground">
                        Nenhuma sugestão rápida para “{debouncedTerm}”.
                      </p>
                      <button
                        type="button"
                        onClick={() => submitSearch(term)}
                        className="rounded-lg bg-fuchsia-600/90 px-3 py-1.5 text-xs font-semibold text-white hover:bg-fuchsia-500"
                      >
                        Pesquisar em todas as fontes (Enter)
                      </button>
                    </div>
                  ) : (
                    <div className="space-y-2.5">
                      {liveAnimes.length > 0 ? (
                        <div>
                          <p className="mb-1 px-1.5 text-[10px] font-bold uppercase tracking-wider text-fuchsia-400">
                            Animes
                          </p>
                          <div className="space-y-1">
                            {liveAnimes.map((a) => (
                              <button
                                key={a.id}
                                type="button"
                                onClick={() => {
                                  addRecentSearch(term.trim());
                                  setDropdownOpen(false);
                                  openTarget({
                                    t: "anime-detail",
                                    cid: a.upstreamCid,
                                  });
                                }}
                                className="flex w-full items-center gap-2.5 rounded-lg p-1.5 text-left transition-colors hover:bg-secondary/80"
                              >
                                <div className="h-11 w-8 shrink-0 overflow-hidden rounded border border-border/60">
                                  <Poster
                                    src={a.posterUrl ?? null}
                                    alt=""
                                    icon="anime"
                                    className="h-full w-full"
                                  />
                                </div>
                                <div className="min-w-0 flex-1">
                                  <p className="truncate text-xs font-semibold">
                                    {a.name}
                                  </p>
                                  <p className="text-[11px] text-muted-foreground">
                                    Anime{a.year ? ` · ${a.year}` : ""}
                                  </p>
                                </div>
                              </button>
                            ))}
                          </div>
                        </div>
                      ) : null}

                      {liveMangas.length > 0 ? (
                        <div>
                          <p className="mb-1 px-1.5 text-[10px] font-bold uppercase tracking-wider text-emerald-400">
                            Mangás
                          </p>
                          <div className="space-y-1">
                            {liveMangas.map((m) => (
                              <button
                                key={m.id}
                                type="button"
                                onClick={() => {
                                  addRecentSearch(term.trim());
                                  setDropdownOpen(false);
                                  openTarget({ t: "manga-detail", id: m.id });
                                }}
                                className="flex w-full items-center gap-2.5 rounded-lg p-1.5 text-left transition-colors hover:bg-secondary/80"
                              >
                                <div className="h-11 w-8 shrink-0 overflow-hidden rounded border border-border/60">
                                  <Poster
                                    src={m.coverUrl ?? null}
                                    alt=""
                                    icon="manga"
                                    className="h-full w-full"
                                  />
                                </div>
                                <div className="min-w-0 flex-1">
                                  <p className="truncate text-xs font-semibold">
                                    {m.title}
                                  </p>
                                  <p className="text-[11px] text-muted-foreground">
                                    Mangá{m.year ? ` · ${m.year}` : ""}
                                  </p>
                                </div>
                              </button>
                            ))}
                          </div>
                        </div>
                      ) : null}

                      <button
                        type="button"
                        onClick={() => submitSearch(term)}
                        className="w-full rounded-lg border border-border/70 bg-secondary/60 py-1.5 text-center text-xs font-semibold hover:bg-secondary"
                      >
                        Ver todos os resultados para “{term.trim()}” (Enter)
                      </button>
                    </div>
                  )}
                </div>
              ) : null}
            </form>

            {/* Alternar tema (Escuro / AMOLED / Claro) */}
            <button
              type="button"
              onClick={() => setTheme(NEXT_THEME[theme])}
              className="relative shrink-0 rounded-lg p-2 text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground"
              aria-label={THEME_LABELS[theme]}
              title={`${THEME_LABELS[theme]} (clique para alternar)`}
            >
              {theme === "light" ? (
                <Sun className="h-5 w-5 text-amber-500" />
              ) : (
                <Moon
                  className={cn(
                    "h-5 w-5",
                    theme === "amoled" && "text-fuchsia-400",
                  )}
                />
              )}
              {theme === "amoled" ? (
                <span className="absolute -bottom-0.5 right-0 rounded bg-fuchsia-600 px-1 text-[7px] font-extrabold leading-tight text-white">
                  OLED
                </span>
              ) : null}
            </button>

            {/* Downloads offline */}
            <button
              type="button"
              onClick={() => onNavigate({ t: "downloads" })}
              aria-current={active === "downloads" ? "page" : undefined}
              className={cn(
                "relative hidden shrink-0 rounded-lg p-2 transition-colors sm:inline-flex",
                active === "downloads"
                  ? "bg-secondary text-emerald-400"
                  : "text-muted-foreground hover:bg-secondary hover:text-emerald-300",
              )}
              aria-label={`Downloads offline (${dls.length})`}
              title="Downloads offline"
            >
              <DownloadIcon className="h-5 w-5" />
              {dls.length > 0 ? (
                <span className="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-emerald-600 px-1 text-[9px] font-bold text-white shadow">
                  {dls.length > 99 ? "99+" : dls.length}
                </span>
              ) : null}
            </button>

            {/* Favoritos (biblioteca local do navegador) */}
            <button
              type="button"
              onClick={() => onNavigate({ t: "favorites" })}
              aria-current={active === "favorites" ? "page" : undefined}
              className={cn(
                "relative shrink-0 rounded-lg p-2 transition-colors",
                active === "favorites"
                  ? "bg-secondary text-rose-400"
                  : "text-muted-foreground hover:bg-secondary hover:text-rose-300",
              )}
              aria-label={`Meus favoritos (${favs.length})`}
              title="Meus favoritos"
            >
              <Heart
                className={cn(
                  "h-5 w-5 transition-transform active:scale-90",
                  favs.length > 0 && "heart-pop",
                )}
                fill={favs.length > 0 ? "currentColor" : "none"}
              />
              {favs.length > 0 ? (
                <span className="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-600 px-1 text-[9px] font-bold text-white shadow">
                  {favs.length > 99 ? "99+" : favs.length}
                </span>
              ) : null}
            </button>
          </div>
        </div>
      </header>

      {/* Bottom Tab Bar nativa no Mobile (oculta dentro do leitor imersivo) */}
      {showMobileBottomNav ? (
        <nav
          className="fixed inset-x-0 bottom-0 z-50 flex border-t border-border/60 bg-background/95 pb-[env(safe-area-inset-bottom)] backdrop-blur-md md:hidden"
          aria-label="Navegação mobile"
        >
          {tabs.map((tab) => (
            <button
              key={tab.key}
              type="button"
              onClick={() => onNavigate(tab.item)}
              aria-current={active === tab.key ? "page" : undefined}
              className={cn(
                "relative flex flex-1 flex-col items-center justify-center gap-0.5 py-2 text-[10px] font-semibold transition-colors",
                active === tab.key
                  ? "text-fuchsia-400"
                  : "text-muted-foreground hover:text-foreground",
              )}
            >
              {tab.key === "home" ? (
                <Sparkles className="h-4 w-4" />
              ) : tab.key === "animes" ? (
                <Clapperboard className="h-4 w-4" />
              ) : tab.key === "mangas" ? (
                <BookOpen className="h-4 w-4" />
              ) : tab.key === "arcade" ? (
                <Gamepad2 className="h-4 w-4" />
              ) : (
                <DownloadIcon className="h-4 w-4" />
              )}
              <span>{tab.label}</span>
              {tab.key === "downloads" && dls.length > 0 ? (
                <span className="absolute right-[24%] top-1 flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-emerald-600 px-1 text-[8px] font-bold text-white">
                  {dls.length > 9 ? "9+" : dls.length}
                </span>
              ) : null}
            </button>
          ))}
        </nav>
      ) : null}
    </>
  );
}
