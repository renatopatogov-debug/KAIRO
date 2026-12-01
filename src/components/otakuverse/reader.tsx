"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  ChevronLeft,
  ChevronRight,
  Columns2,
  Eye,
  EyeOff,
  Loader2,
  Maximize2,
  ScrollText,
  WifiOff,
} from "lucide-react";
import { fetchJson, useAsync } from "./use-async";
import type { ChapterPages } from "@/lib/mangadex";
import type { Nav, StackItem } from "./types";
import {
  getWatchHistory,
  type ReaderModePref,
  type ReaderWidthPref,
  useProgressSaver,
  useReaderPrefs,
} from "@/lib/local-store";
import { getDownloadedPages } from "@/lib/downloads";
import { ChapterDlButton } from "./dl-button";
import { cn } from "@/lib/utils";

type ReaderItem = Extract<StackItem, { t: "reader" }>;

const WIDTH_CLASSES: Record<ReaderWidthPref, string> = {
  compact: "max-w-xl",
  standard: "max-w-3xl",
  full: "max-w-none w-full",
};

const WIDTH_LABELS: Record<ReaderWidthPref, string> = {
  compact: "Compacto",
  standard: "Padrão",
  full: "Tela 100%",
};

const MODE_LABELS: Record<ReaderModePref, string> = {
  webtoon: "Webtoon",
  rtl: "Mangá ←",
  ltr: "Ocidental →",
};

const warmedChapters = new Set<string>();
const warmedPages = new Set<string>();

function preloadImageUrl(url: string) {
  if (!url || warmedPages.has(url) || typeof Image === "undefined") return;
  warmedPages.add(url);
  if (warmedPages.size > 300) warmedPages.clear();
  const img = new Image();
  img.referrerPolicy = "no-referrer";
  img.src = url;
}

export function Reader({ item, nav }: { item: ReaderItem; nav: Nav }) {
  // Verifica imediatamente se o capítulo já foi salvo no cache offline
  const [cachedState, setCachedState] = useState<{
    chapterId: string;
    pages: string[] | null;
    checked: boolean;
  }>({ chapterId: item.chapterId, pages: null, checked: false });

  useEffect(() => {
    let alive = true;
    getDownloadedPages(item.chapterId).then((p) => {
      if (alive) {
        setCachedState({
          chapterId: item.chapterId,
          pages: p && p.length > 0 ? p : null,
          checked: true,
        });
      }
    });
    return () => {
      alive = false;
    };
  }, [item.chapterId]);

  const offlinePages =
    cachedState.chapterId === item.chapterId ? cachedState.pages : null;
  const cacheChecked =
    cachedState.chapterId === item.chapterId ? cachedState.checked : false;

  const { data, loading: netLoading, error } = useAsync<ChapterPages>(
    (signal) =>
      fetchJson(
        `/api/manga/pages?chapterId=${encodeURIComponent(item.chapterId)}`,
        { signal },
      ),
    `pages:${item.chapterId}`,
  );
  const loading =
    !offlinePages && (netLoading || (Boolean(error) && !cacheChecked));
  const pages = offlinePages ?? data?.pages ?? null;

  if (loading) {
    return (
      <div className="flex min-h-[45vh] items-center justify-center">
        <Loader2 className="h-8 w-8 animate-spin text-emerald-500" />
      </div>
    );
  }

  if (error && !pages) {
    return (
      <div className="rounded-xl border border-destructive/40 bg-destructive/10 p-6 text-center text-sm text-destructive">
        Falha ao carregar páginas: {error}
      </div>
    );
  }

  const safePages = pages ?? [];

  return (
    <ReaderSession
      key={item.chapterId}
      item={item}
      nav={nav}
      pages={safePages}
      offlineNotice={Boolean(error && safePages.length > 0)}
    />
  );
}

function ReaderSession({
  item,
  nav,
  pages,
  offlineNotice,
}: {
  item: ReaderItem;
  nav: Nav;
  pages: string[];
  offlineNotice: boolean;
}) {
  const [prefs, updatePrefs] = useReaderPrefs();
  const saveProgress = useProgressSaver(2);

  const [initialResumePage] = useState<number>(() => {
    if (!item.mangaId || pages.length === 0) return 1;
    const saved = getWatchHistory().find((e) => e.key === `mg:${item.mangaId}`);
    if (
      saved &&
      saved.episodeId === item.chapterId &&
      saved.position > 1 &&
      saved.position < pages.length
    ) {
      return Math.round(saved.position);
    }
    return 1;
  });

  // Restaura a página exata salva anteriormente para este capítulo (se houver)
  const [currentPage, setCurrentPage] = useState<number>(initialResumePage);

  const [chromeVisible, setChromeVisible] = useState(true);
  const showBars = !prefs.immersive || chromeVisible;

  const pageElsRef = useRef<Map<number, HTMLDivElement>>(new Map());
  const programmaticScrollRef = useRef(false);
  const didInitialScrollRef = useRef(false);
  const lastScrollYRef = useRef(0);
  const touchStart = useRef<{ x: number; y: number } | null>(null);
  const [swipeHint, setSwipeHint] = useState<"prev" | "next" | null>(null);

  const canPrev = item.index < item.chapters.length - 1;
  const canNext = item.index > 0;
  const totalPages = Math.max(1, pages.length);
  const clampedPage = Math.max(1, Math.min(totalPages, currentPage));
  const pct = Math.round((clampedPage / totalPages) * 100);

  const goRelative = useCallback(
    (delta: number) => {
      const idx = item.index + delta;
      const target = item.chapters[idx];
      if (!target) return;
      nav.replaceCurrent({
        t: "reader",
        chapterId: target.id,
        chapterLabel: target.chapter ? `Cap. ${target.chapter}` : "Capítulo",
        mangaTitle: item.mangaTitle,
        lang: item.lang,
        chapters: item.chapters,
        index: idx,
        mangaId: item.mangaId,
        mangaCoverUrl: item.mangaCoverUrl,
        chapterNumber: target.chapter,
      });
    },
    [item, nav],
  );

  // Salva histórico contínuo com número da página + total real de páginas
  const mangaHistoryBase = useMemo(() => {
    if (!item.mangaId) return null;
    const historyLang =
      item.lang === "pt-br" ||
      item.lang === "en" ||
      item.lang === "es" ||
      item.lang === "es-la"
        ? item.lang
        : "en";
    return {
      key: `mg:${item.mangaId}`,
      source: "manga" as const,
      title: item.mangaTitle,
      posterUrl: item.mangaCoverUrl ?? null,
      mangaId: item.mangaId,
      episodeId: item.chapterId,
      episodeNumber:
        item.chapterNumber != null &&
        item.chapterNumber !== "" &&
        Number.isFinite(Number(item.chapterNumber))
          ? Number(item.chapterNumber)
          : null,
      episodeTitle: item.chapterLabel,
      lang: historyLang as "pt-br" | "en" | "es" | "es-la",
    };
  }, [
    item.mangaId,
    item.chapterId,
    item.chapterLabel,
    item.chapterNumber,
    item.mangaTitle,
    item.mangaCoverUrl,
    item.lang,
  ]);

  const firstSaveSentRef = useRef(false);
  useEffect(() => {
    if (!mangaHistoryBase || pages.length === 0) return;
    const force = !firstSaveSentRef.current || clampedPage >= pages.length;
    firstSaveSentRef.current = true;
    saveProgress(mangaHistoryBase, clampedPage, pages.length, force);
  }, [mangaHistoryBase, clampedPage, pages.length, saveProgress]);

  // Posiciona scroll na abertura do capítulo (topo ou página retomada no Webtoon)
  useEffect(() => {
    if (didInitialScrollRef.current) return;
    didInitialScrollRef.current = true;
    if (prefs.mode === "webtoon" && clampedPage > 1) {
      const target = pageElsRef.current.get(clampedPage);
      if (target) {
        programmaticScrollRef.current = true;
        target.scrollIntoView({ behavior: "auto", block: "start" });
        setTimeout(() => {
          programmaticScrollRef.current = false;
        }, 450);
        return;
      }
    }
    window.scrollTo({ top: 0 });
  }, [prefs.mode, clampedPage]);

  // Webtoon: acompanha página atual no viewport com IntersectionObserver
  useEffect(() => {
    if (prefs.mode !== "webtoon" || pages.length === 0) return;
    if (typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (programmaticScrollRef.current) return;
        let bestPage: number | null = null;
        let bestRatio = -1;
        for (const entry of entries) {
          if (!entry.isIntersecting) continue;
          const pAttr = (entry.target as HTMLElement).dataset.readerPage;
          const num = Number(pAttr);
          if (num > 0 && entry.intersectionRatio > bestRatio) {
            bestRatio = entry.intersectionRatio;
            bestPage = num;
          }
        }
        if (bestPage !== null) {
          setCurrentPage(bestPage);
        }
      },
      { rootMargin: "-35% 0px -35% 0px", threshold: [0.01, 0.25, 0.5] },
    );

    for (const el of pageElsRef.current.values()) {
      observer.observe(el);
    }
    return () => observer.disconnect();
  }, [prefs.mode, pages.length]);

  // Modo Imersivo: esconde barras ao rolar para baixo e reexibe ao subir
  useEffect(() => {
    if (!prefs.immersive) return;
    lastScrollYRef.current = window.scrollY;
    const onScroll = () => {
      const y = window.scrollY;
      const delta = y - lastScrollYRef.current;
      lastScrollYRef.current = y;
      if (y < 50) {
        setChromeVisible(true);
      } else if (delta > 14) {
        setChromeVisible(false);
      } else if (delta < -14) {
        setChromeVisible(true);
      }
    };
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => window.removeEventListener("scroll", onScroll);
  }, [prefs.immersive]);

  // Prefetch das próximas 3 páginas + pré-aquecimento do próximo capítulo >= 80%
  useEffect(() => {
    for (let offset = 1; offset <= 3; offset++) {
      const nextUrl = pages[clampedPage - 1 + offset];
      if (nextUrl) preloadImageUrl(nextUrl);
    }
    if (canNext && clampedPage / totalPages >= 0.8) {
      const nextChap = item.chapters[item.index - 1];
      if (nextChap && !warmedChapters.has(nextChap.id)) {
        warmedChapters.add(nextChap.id);
        fetch(`/api/manga/pages?chapterId=${encodeURIComponent(nextChap.id)}`)
          .then((r) => (r.ok ? r.json() : null))
          .then((json: { pages?: string[] } | null) => {
            json?.pages?.slice(0, 2).forEach(preloadImageUrl);
          })
          .catch(() => {});
      }
    }
  }, [pages, clampedPage, totalPages, canNext, item.chapters, item.index]);

  const jumpToPage = useCallback(
    (pageNum: number) => {
      const target = Math.max(1, Math.min(totalPages, pageNum));
      setCurrentPage(target);
      if (prefs.mode === "webtoon") {
        const el = pageElsRef.current.get(target);
        if (el) {
          programmaticScrollRef.current = true;
          el.scrollIntoView({ behavior: "smooth", block: "start" });
          setTimeout(() => {
            programmaticScrollRef.current = false;
          }, 500);
        }
      } else {
        window.scrollTo({ top: 0, behavior: "smooth" });
      }
    },
    [totalPages, prefs.mode],
  );

  const stepPage = useCallback(
    (delta: number) => {
      const next = clampedPage + delta;
      if (next > totalPages) {
        if (canNext) goRelative(-1);
        return;
      }
      if (next < 1) {
        if (canPrev) goRelative(1);
        return;
      }
      jumpToPage(next);
    },
    [clampedPage, totalPages, canNext, canPrev, goRelative, jumpToPage],
  );

  // Atalhos de teclado no leitor (paginado & foco)
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.ctrlKey || e.metaKey || e.altKey) return;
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
      if (e.key.toLowerCase() === "h") {
        e.preventDefault();
        updatePrefs({ immersive: !prefs.immersive });
        setChromeVisible(true);
        return;
      }
      if (prefs.mode === "webtoon") return;
      if (e.key === "ArrowRight") {
        e.preventDefault();
        stepPage(prefs.mode === "rtl" ? -1 : 1);
      } else if (e.key === "ArrowLeft") {
        e.preventDefault();
        stepPage(prefs.mode === "rtl" ? 1 : -1);
      } else if (e.key === " ") {
        if (t && (t.tagName === "BUTTON" || t.tagName === "A")) return;
        e.preventDefault();
        stepPage(1);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [prefs.mode, prefs.immersive, updatePrefs, stepPage]);

  // Gestos de swipe horizontal para trocar capítulo
  const SWIPE_MIN = 80;
  const onTouchStart = (e: React.TouchEvent) => {
    const t = e.touches[0];
    touchStart.current = { x: t.clientX, y: t.clientY };
  };
  const onTouchMove = (e: React.TouchEvent) => {
    const s = touchStart.current;
    if (!s) return;
    const t = e.touches[0];
    const dx = t.clientX - s.x;
    if (dx < -SWIPE_MIN && canNext) setSwipeHint("next");
    else if (dx > SWIPE_MIN && canPrev) setSwipeHint("prev");
    else setSwipeHint(null);
  };
  const onTouchEnd = (e: React.TouchEvent) => {
    const s = touchStart.current;
    touchStart.current = null;
    setSwipeHint(null);
    if (!s || prefs.mode !== "webtoon") return;
    const t = e.changedTouches[0];
    const dx = t.clientX - s.x;
    const dy = t.clientY - s.y;
    if (Math.abs(dx) < SWIPE_MIN || Math.abs(dx) < Math.abs(dy) * 1.5) return;
    if (dx < 0 && canNext) goRelative(-1);
    else if (dx > 0 && canPrev) goRelative(1);
  };

  const nextWidth = (): ReaderWidthPref =>
    prefs.width === "standard"
      ? "full"
      : prefs.width === "full"
        ? "compact"
        : "standard";

  const nextMode = (): ReaderModePref =>
    prefs.mode === "webtoon"
      ? "rtl"
      : prefs.mode === "rtl"
        ? "ltr"
        : "webtoon";

  const activePageSrc = pages[clampedPage - 1];

  return (
    <div className="space-y-4 pb-16">
      {/* Barra superior do leitor (ocultável no Modo Imersivo) */}
      <div
        className={cn(
          "sticky top-[68px] z-40 flex flex-wrap items-center gap-2 rounded-xl border border-border/60 bg-card/95 px-3 py-2.5 backdrop-blur transition-all duration-200 sm:px-4 md:top-[65px]",
          !showBars && "pointer-events-none -translate-y-4 opacity-0",
        )}
      >
        <p className="min-w-0 flex-1 truncate text-sm font-semibold">
          {item.mangaTitle}{" "}
          <span className="font-normal text-muted-foreground">
            — {item.chapterLabel}
          </span>
        </p>

        <span className="rounded bg-secondary px-2 py-0.5 text-[10px] font-bold uppercase text-muted-foreground">
          {item.lang}
        </span>

        {/* Controles do leitor: Modo (Webtoon/RTL/LTR), Largura e Imersivo */}
        <div className="flex flex-wrap items-center gap-1">
          <button
            type="button"
            onClick={() => updatePrefs({ mode: nextMode() })}
            className="inline-flex items-center gap-1 rounded-lg border border-border/70 bg-secondary/70 px-2.5 py-1 text-xs font-semibold text-foreground transition-colors hover:border-emerald-500/50 hover:text-emerald-300"
            title="Alternar modo de leitura (Webtoon / Mangá RTL / Ocidental LTR)"
          >
            {prefs.mode === "webtoon" ? (
              <ScrollText className="h-3.5 w-3.5 text-emerald-400" />
            ) : (
              <Columns2 className="h-3.5 w-3.5 text-emerald-400" />
            )}
            {MODE_LABELS[prefs.mode]}
          </button>

          <button
            type="button"
            onClick={() => updatePrefs({ width: nextWidth() })}
            className="inline-flex items-center gap-1 rounded-lg border border-border/70 bg-secondary/70 px-2.5 py-1 text-xs font-semibold text-muted-foreground transition-colors hover:text-foreground"
            title="Alternar largura das páginas"
          >
            <Maximize2 className="h-3 w-3" />
            <span className="hidden sm:inline">{WIDTH_LABELS[prefs.width]}</span>
          </button>

          <button
            type="button"
            onClick={() => {
              const nextImm = !prefs.immersive;
              updatePrefs({ immersive: nextImm });
              setChromeVisible(true);
            }}
            aria-pressed={prefs.immersive}
            className={cn(
              "inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-xs font-semibold transition-colors",
              prefs.immersive
                ? "border-emerald-500/60 bg-emerald-950/40 text-emerald-300"
                : "border-border/70 bg-secondary/70 text-muted-foreground hover:text-foreground",
            )}
            title="Modo Imersivo (atalho H ou toque no centro da página)"
          >
            {prefs.immersive ? (
              <EyeOff className="h-3.5 w-3.5" />
            ) : (
              <Eye className="h-3.5 w-3.5" />
            )}
            <span className="hidden sm:inline">Foco</span>
          </button>
        </div>

        {pages.length > 0 && item.mangaId ? (
          <ChapterDlButton
            input={{
              chapterId: item.chapterId,
              mangaId: item.mangaId,
              mangaTitle: item.mangaTitle,
              mangaCoverUrl: item.mangaCoverUrl ?? null,
              chapterNumber: item.chapterNumber ?? null,
              label: item.chapterLabel,
              lang: item.lang,
            }}
          />
        ) : null}

        <div className="flex gap-1">
          <button
            onClick={() => goRelative(1)}
            disabled={!canPrev}
            className="rounded-lg border border-border p-1.5 text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground disabled:opacity-40"
            aria-label="Capítulo anterior (mais antigo)"
          >
            <ChevronLeft className="h-4 w-4" />
          </button>
          <button
            onClick={() => goRelative(-1)}
            disabled={!canNext}
            className="rounded-lg border border-border p-1.5 text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground disabled:opacity-40"
            aria-label="Próximo capítulo (mais novo)"
          >
            <ChevronRight className="h-4 w-4" />
          </button>
        </div>
      </div>

      {offlineNotice ? (
        <p className="flex items-center justify-center gap-2 rounded-xl border border-emerald-500/40 bg-emerald-950/30 p-2.5 text-center text-xs font-semibold text-emerald-300">
          <WifiOff className="h-3.5 w-3.5" />
          Sem internet — lendo do download salvo
        </p>
      ) : null}

      {pages.length === 0 ? (
        <div className="rounded-xl border border-border/60 bg-card/50 p-8 text-center text-sm text-muted-foreground">
          Este capítulo ainda não possui páginas disponíveis.
        </div>
      ) : prefs.mode === "webtoon" ? (
        <div
          className={cn(
            "relative mx-auto space-y-1 bg-black/50 py-1",
            WIDTH_CLASSES[prefs.width],
          )}
          onTouchStart={onTouchStart}
          onTouchMove={onTouchMove}
          onTouchEnd={onTouchEnd}
          onClick={() => {
            if (prefs.immersive) setChromeVisible((v) => !v);
          }}
        >
          {pages.map((src, i) => {
            const pNum = i + 1;
            return (
              <div
                key={src + i}
                data-reader-page={pNum}
                ref={(el) => {
                  if (el) pageElsRef.current.set(pNum, el);
                  else pageElsRef.current.delete(pNum);
                }}
              >
                <ReaderPage
                  src={src}
                  pageNum={pNum}
                  eager={pNum <= 2 || Math.abs(pNum - initialResumePage) <= 2}
                />
              </div>
            );
          })}
          {swipeHint ? (
            <div className="pointer-events-none sticky bottom-16 z-30 flex justify-center">
              <span className="flex items-center gap-1.5 rounded-full bg-black/80 px-4 py-2 text-xs font-semibold text-white shadow-lg">
                {swipeHint === "next" ? (
                  <>
                    <ChevronRight className="h-4 w-4" /> Soltar = próximo
                    capítulo
                  </>
                ) : (
                  <>
                    <ChevronLeft className="h-4 w-4" /> Soltar = capítulo
                    anterior
                  </>
                )}
              </span>
            </div>
          ) : null}
        </div>
      ) : (
        /* Modo Página Única (RTL / LTR) com zonas de toque e setas */
        <div
          className={cn(
            "mx-auto select-none overflow-hidden rounded-xl border border-border/60 bg-black",
            WIDTH_CLASSES[prefs.width],
          )}
        >
          <div className="relative">
            {activePageSrc ? (
              <ReaderPage
                key={`${activePageSrc}-${clampedPage}`}
                src={activePageSrc}
                pageNum={clampedPage}
                paginated
              />
            ) : null}

            {/* Zonas de toque/clique restritas à área da imagem: Esquerda · Centro · Direita */}
            <div className="absolute inset-0 z-10 grid grid-cols-3">
              <button
                type="button"
                onClick={() => stepPage(prefs.mode === "rtl" ? 1 : -1)}
                className="h-full w-full cursor-pointer text-left focus:outline-none"
                aria-label={
                  prefs.mode === "rtl" ? "Próxima página" : "Página anterior"
                }
              />
              <button
                type="button"
                onClick={() => setChromeVisible((v) => !v)}
                className="h-full w-full cursor-pointer focus:outline-none"
                aria-label="Mostrar ou ocultar barra de leitura"
              />
              <button
                type="button"
                onClick={() => stepPage(prefs.mode === "rtl" ? -1 : 1)}
                className="h-full w-full cursor-pointer text-right focus:outline-none"
                aria-label={
                  prefs.mode === "rtl" ? "Página anterior" : "Próxima página"
                }
              />
            </div>
          </div>

          <div className="flex items-center justify-between border-t border-white/10 bg-zinc-950/90 px-3 py-2 text-xs">
            <button
              type="button"
              onClick={() => stepPage(prefs.mode === "rtl" ? 1 : -1)}
              className="inline-flex items-center gap-1 rounded-lg border border-border/70 px-3 py-1 font-semibold hover:bg-secondary"
            >
              <ChevronLeft className="h-3.5 w-3.5" />
              {prefs.mode === "rtl" ? "Próx. pág." : "Pág. ant."}
            </button>
            <span className="font-semibold tabular-nums text-emerald-300">
              Pág. {clampedPage} / {totalPages}
            </span>
            <button
              type="button"
              onClick={() => stepPage(prefs.mode === "rtl" ? -1 : 1)}
              className="inline-flex items-center gap-1 rounded-lg border border-border/70 px-3 py-1 font-semibold hover:bg-secondary"
            >
              {prefs.mode === "rtl" ? "Pág. ant." : "Próx. pág."}
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      )}

      {canNext ? (
        <div className="flex justify-center pb-2">
          <button
            onClick={() => goRelative(-1)}
            className="rounded-lg bg-gradient-to-r from-emerald-600 to-teal-600 px-6 py-2.5 text-sm font-semibold text-white shadow-lg transition-transform hover:scale-[1.03]"
          >
            Próximo capítulo →
          </button>
        </div>
      ) : null}

      {/* Barra fixa inferior de progresso & seletor rápido de página */}
      {pages.length > 0 ? (
        <div
          className={cn(
            "fixed bottom-3 left-1/2 z-40 flex w-[min(92vw,34rem)] -translate-x-1/2 items-center gap-3 rounded-full border border-border/80 bg-card/95 px-4 py-2 text-xs shadow-2xl backdrop-blur-md transition-all duration-200",
            !showBars && "pointer-events-none translate-y-12 opacity-0",
          )}
        >
          <span className="shrink-0 font-bold tabular-nums text-emerald-400">
            {clampedPage}/{totalPages}
          </span>
          <input
            type="range"
            min={1}
            max={totalPages}
            value={clampedPage}
            onChange={(e) => jumpToPage(Number(e.target.value))}
            aria-label="Ir para página do capítulo"
            className="h-1.5 w-full cursor-pointer accent-emerald-500"
          />
          <span className="w-9 shrink-0 text-right font-semibold tabular-nums text-muted-foreground">
            {pct}%
          </span>
        </div>
      ) : null}
    </div>
  );
}

function ReaderPage({
  src,
  pageNum,
  paginated = false,
  eager = false,
}: {
  src: string;
  pageNum: number;
  paginated?: boolean;
  eager?: boolean;
}) {
  const [retryState, setRetryState] = useState<{
    src: string;
    nonce: number;
    failed: boolean;
  }>({ src, nonce: 0, failed: false });

  const isStale = retryState.src !== src;
  const failed = isStale ? false : retryState.failed;
  const nonce = isStale ? 0 : retryState.nonce;
  const currentSrc =
    nonce > 0
      ? `${src}${src.includes("?") ? "&" : "?"}retry=${nonce}`
      : src;

  return (
    <div
      className={cn(
        "relative flex w-full items-center justify-center bg-zinc-950/50",
        paginated ? "min-h-[65vh]" : "min-h-[250px]",
      )}
    >
      {failed ? (
        <div className="relative z-20 flex flex-col items-center justify-center p-8 text-center text-xs text-muted-foreground">
          <p>Não foi possível carregar a página {pageNum}.</p>
          <button
            onClick={(e) => {
              e.stopPropagation();
              setRetryState({ src, nonce: Date.now(), failed: false });
            }}
            className="mt-2.5 rounded-lg border border-border/70 bg-secondary/80 px-3.5 py-1.5 text-xs font-semibold text-foreground hover:bg-secondary"
          >
            Tentar novamente
          </button>
        </div>
      ) : (
        <img
          src={currentSrc}
          alt={`Página ${pageNum}`}
          loading={paginated || eager || pageNum <= 2 ? "eager" : "lazy"}
          referrerPolicy="no-referrer"
          onError={() => setRetryState({ src, nonce, failed: true })}
          className={cn(
            "mx-auto block select-none",
            paginated ? "max-h-[82vh] w-auto object-contain" : "w-full",
          )}
          draggable={false}
        />
      )}
    </div>
  );
}
