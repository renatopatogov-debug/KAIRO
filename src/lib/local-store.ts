// Persistência local do OtakuVerse (localStorage + store reativo).
//
// Três domínios:
//   - Histórico de leitura/audição (WatchEntry) → "otv:history:v1"
//   - Favoritos (FavEntry)                      → "otv:favorites:v1"
//   - Preferência de áudio (dub/leg)            → "otv:audio-pref:v1"
//
// Os stores são reativos: hooks usam useSyncExternalStore, então componentes
// (header, library, home) re-renderizam sozinhos quando qualquer tela salva
// progresso ou favorita algo. O formato das keys dos itens carrega a fonte no
// prefixo (ol: / sfhd: / tomato: / fb: / av: / mg:) — a UI usa isso para saber pra onde
// navegar ao retomar.

import {
  useCallback,
  useEffect,
  useRef,
  useSyncExternalStore,
} from "react";

/* ---------- Tipos ---------- */

export type WatchSource =
  | "otakulogia"
  | "sfhd"
  | "tomato"
  | "fallback"
  | "av"
  | "manga";

export interface WatchEntry {
  /** Chave única: `{fonte}:{ids...}:{episódio}` — ex. `ol:123:456`, `mg:<uuid>`. */
  key: string;
  source: WatchSource;
  title: string;
  posterUrl: string | null;
  thumbUrl?: string | null;
  cid?: number | null;
  seriesId?: string | null;
  slug?: string | null;
  mangaId?: string | null;
  episodeId: string;
  episodeNumber: number | null;
  episodeTitle: string | null;
  audio?: "dublado" | "legendado" | null;
  lang?: "pt-br" | "en" | "es" | "es-la" | null;
  /** Segundos assistidos / lidos até agora. */
  position: number;
  /** Duração total em segundos (0 para mangá). */
  duration: number;
  /** Epoch ms da última atualização (gerenciado pelo store). */
  updatedAt: number;
}

export interface FavEntry {
  key: string;
  kind: "anime" | "manga";
  title: string;
  posterUrl: string | null;
  cid?: number | null;
  seriesId?: string | null;
  slug?: string | null;
  mangaId?: string | null;
  /** Ex.: "LEG", "LEG+DUB", "DUB". */
  audioMix?: string | null;
  year?: number | null;
  /** Epoch ms da inclusão (gerenciado pelo store). */
  addedAt: number;
}

export type AudioPref = "dub" | "leg" | null;
export type PlayerModePref = "primary" | "tomato" | "sfhd";
export type VideoQualityPref = "SD" | "HD" | "FHD";

export interface SeriesPlayerPref {
  mode?: PlayerModePref;
  quality?: VideoQualityPref;
  updatedAt: number;
}

export type ReaderModePref = "webtoon" | "rtl" | "ltr";
export type ReaderWidthPref = "compact" | "standard" | "full";

export interface ReaderPrefs {
  mode: ReaderModePref;
  width: ReaderWidthPref;
  immersive: boolean;
}

/** Entrada aceita por saveWatchProgress (updatedAt é calculado aqui). */
export type WatchInput = Omit<WatchEntry, "updatedAt">;

/** Base aceita por useProgressSaver (position/duration chegam como argumentos). */
export type WatchProgressBase = Omit<
  WatchEntry,
  "updatedAt" | "position" | "duration"
>;

/* ---------- Infra de store reativo ---------- */

const HISTORY_KEY = "otv:history:v1";
const FAVS_KEY = "otv:favorites:v1";
const AUDIO_KEY = "otv:audio-pref:v1";
const SERIES_PREFS_KEY = "otv:series-prefs:v1";
const AUTONEXT_KEY = "otv:autoplay-next:v1";
const RATE_KEY = "otv:playback-rate:v1";
const READER_PREFS_KEY = "otv:reader-prefs:v1";
const HISTORY_LIMIT = 80;
const FAVS_LIMIT = 200;
const SERIES_PREFS_LIMIT = 100;

const EMPTY_WATCH: WatchEntry[] = [];
const EMPTY_FAVS: FavEntry[] = [];

function readJson<T>(key: string, fallback: T): T {
  if (typeof window === "undefined") return fallback;
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

function writeJson(key: string, value: unknown): void {
  if (typeof window === "undefined") return;
  try {
    window.localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Quota cheia / modo privado — falha silenciosa, o app segue funcionando.
  }
}

const listeners = new Set<() => void>();

function emit(): void {
  for (const fn of listeners) fn();
}

function subscribe(fn: () => void): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

/* Snapshots em cache (identidade estável é exigência do useSyncExternalStore). */

let watchCache: WatchEntry[] | null = null;
function getWatchSnapshot(): WatchEntry[] {
  if (watchCache === null) {
    watchCache = readJson<WatchEntry[]>(HISTORY_KEY, EMPTY_WATCH).sort(
      (a, b) => b.updatedAt - a.updatedAt,
    );
  }
  return watchCache;
}

let favsCache: FavEntry[] | null = null;
function getFavsSnapshot(): FavEntry[] {
  if (favsCache === null) {
    favsCache = readJson<FavEntry[]>(FAVS_KEY, EMPTY_FAVS).sort(
      (a, b) => b.addedAt - a.addedAt,
    );
  }
  return favsCache;
}

/* ---------- Histórico de progresso ---------- */

export function getWatchHistory(): WatchEntry[] {
  return getWatchSnapshot();
}

/** Salva/atualiza a posição de um episódio-capítulo e move pro topo do histórico. */
export function saveWatchProgress(input: WatchInput): void {
  const list = getWatchSnapshot().filter((e) => e.key !== input.key);
  const entry: WatchEntry = {
    ...input,
    // Mangá salva duration 0; garante números válidos p/ evitar NaN no pct.
    position: Number.isFinite(input.position) ? Math.max(0, input.position) : 0,
    duration: Number.isFinite(input.duration) ? Math.max(0, input.duration) : 0,
    updatedAt: Date.now(),
  };
  watchCache = [entry, ...list].slice(0, HISTORY_LIMIT);
  writeJson(HISTORY_KEY, watchCache);
  emit();
}

/** Considerado "concluído" quando ≥95% da duração foi consumida. */
export function isWatched(e: Pick<WatchEntry, "position" | "duration">): boolean {
  if (!e.duration || e.duration <= 0) return false;
  return e.position / e.duration >= 0.95;
}

/** Percentual 1–99 para exibição; null quando não há duração/progresso útil. */
export function watchPercent(
  e: Pick<WatchEntry, "position" | "duration">,
): number | null {
  if (!e.duration || e.duration <= 0) return null;
  const pct = Math.round((e.position / e.duration) * 100);
  if (pct <= 0) return null;
  return Math.min(pct, 99);
}

function removeWatchEntry(key: string): void {
  const next = getWatchSnapshot().filter((e) => e.key !== key);
  if (next.length === getWatchSnapshot().length) return;
  watchCache = next;
  writeJson(HISTORY_KEY, watchCache);
  emit();
}

function clearWatchHistory(): void {
  watchCache = EMPTY_WATCH;
  writeJson(HISTORY_KEY, watchCache);
  emit();
}

export function useWatchHistory(): {
  entries: WatchEntry[];
  remove: (key: string) => void;
  clear: () => void;
} {
  const entries = useSyncExternalStore(subscribe, getWatchSnapshot, () => EMPTY_WATCH);
  const remove = useCallback((key: string) => removeWatchEntry(key), []);
  const clear = useCallback(() => clearWatchHistory(), []);
  return { entries, remove, clear };
}

/* ---------- Favoritos ---------- */

export function useFavorites(): {
  entries: FavEntry[];
  isFav: (key: string) => boolean;
  toggle: (entry: Omit<FavEntry, "addedAt">) => void;
} {
  const entries = useSyncExternalStore(subscribe, getFavsSnapshot, () => EMPTY_FAVS);
  const isFav = useCallback(
    (key: string) => getFavsSnapshot().some((f) => f.key === key),
    [],
  );
  const toggle = useCallback((entry: Omit<FavEntry, "addedAt">) => {
    const list = getFavsSnapshot();
    if (list.some((f) => f.key === entry.key)) {
      favsCache = list.filter((f) => f.key !== entry.key);
    } else {
      const full: FavEntry = { ...entry, addedAt: Date.now() };
      favsCache = [full, ...list].slice(0, FAVS_LIMIT);
    }
    writeJson(FAVS_KEY, favsCache);
    emit();
  }, []);
  return { entries, isFav, toggle };
}

/* ---------- Preferência de áudio (LEG/DUB global) ---------- */

let audioCache: AudioPref | null | undefined;

function getAudioSnapshot(): AudioPref {
  if (audioCache === undefined) {
    const raw = readJson<AudioPref>(AUDIO_KEY, null);
    audioCache = raw === "dub" || raw === "leg" ? raw : null;
  }
  return audioCache;
}

export function usePreferredAudio(): readonly [
  AudioPref,
  (v: AudioPref) => void,
] {
  const pref = useSyncExternalStore<AudioPref>(
    subscribe,
    getAudioSnapshot,
    () => null,
  );
  const setPref = useCallback((v: AudioPref) => {
    audioCache = v;
    writeJson(AUDIO_KEY, v);
    emit();
  }, []);
  return [pref, setPref] as const;
}

/* ---------- Preferências do Player (Auto-próximo, velocidade, fonte por obra) ---------- */

let autoNextCache: boolean | undefined;

function getAutoNextSnapshot(): boolean {
  if (autoNextCache === undefined) {
    const raw = readJson<boolean | null>(AUTONEXT_KEY, null);
    autoNextCache = typeof raw === "boolean" ? raw : true;
  }
  return autoNextCache;
}

export function useAutoNextPref(): readonly [boolean, (v: boolean) => void] {
  const autoNext = useSyncExternalStore(subscribe, getAutoNextSnapshot, () => true);
  const setAutoNext = useCallback((v: boolean) => {
    autoNextCache = v;
    writeJson(AUTONEXT_KEY, v);
    emit();
  }, []);
  return [autoNext, setAutoNext] as const;
}

let rateCache: number | undefined;
const ALLOWED_RATES = new Set([1, 1.25, 1.5, 2]);

function getRateSnapshot(): number {
  if (rateCache === undefined) {
    const raw = readJson<number | null>(RATE_KEY, null);
    rateCache = typeof raw === "number" && ALLOWED_RATES.has(raw) ? raw : 1;
  }
  return rateCache;
}

export function usePlaybackRatePref(): readonly [number, (v: number) => void] {
  const rate = useSyncExternalStore(subscribe, getRateSnapshot, () => 1);
  const setRate = useCallback((v: number) => {
    const clean = ALLOWED_RATES.has(v) ? v : 1;
    rateCache = clean;
    writeJson(RATE_KEY, clean);
    emit();
  }, []);
  return [rate, setRate] as const;
}

let seriesPrefsCache: Record<string, SeriesPlayerPref> | null = null;

function getSeriesPrefsMap(): Record<string, SeriesPlayerPref> {
  if (seriesPrefsCache === null) {
    seriesPrefsCache = readJson<Record<string, SeriesPlayerPref>>(SERIES_PREFS_KEY, {});
  }
  return seriesPrefsCache;
}

export function getSeriesPlayerPref(seriesKey: string): SeriesPlayerPref | null {
  return getSeriesPrefsMap()[seriesKey] ?? null;
}

export function setSeriesPlayerPref(
  seriesKey: string,
  patch: Partial<Omit<SeriesPlayerPref, "updatedAt">>,
): void {
  const prevMap = getSeriesPrefsMap();
  const prevEntry = prevMap[seriesKey];
  const nextEntry: SeriesPlayerPref = {
    ...(prevEntry ?? {}),
    ...patch,
    updatedAt: Date.now(),
  };
  const entries = Object.entries({ ...prevMap, [seriesKey]: nextEntry })
    .sort((a, b) => b[1].updatedAt - a[1].updatedAt)
    .slice(0, SERIES_PREFS_LIMIT);
  seriesPrefsCache = Object.fromEntries(entries);
  writeJson(SERIES_PREFS_KEY, seriesPrefsCache);
  emit();
}

/* ---------- Preferências do Leitor de Mangá (Modo / Largura / Imersivo) ---------- */

const DEFAULT_READER_PREFS: ReaderPrefs = {
  mode: "webtoon",
  width: "standard",
  immersive: false,
};

let readerPrefsCache: ReaderPrefs | null = null;

function getReaderPrefsSnapshot(): ReaderPrefs {
  if (readerPrefsCache === null) {
    const raw = readJson<Partial<ReaderPrefs> | null>(READER_PREFS_KEY, null);
    const mode: ReaderModePref =
      raw?.mode === "rtl" || raw?.mode === "ltr" || raw?.mode === "webtoon"
        ? raw.mode
        : "webtoon";
    const width: ReaderWidthPref =
      raw?.width === "compact" || raw?.width === "standard" || raw?.width === "full"
        ? raw.width
        : "standard";
    const immersive = typeof raw?.immersive === "boolean" ? raw.immersive : false;
    readerPrefsCache = { mode, width, immersive };
  }
  return readerPrefsCache;
}

export function useReaderPrefs(): readonly [
  ReaderPrefs,
  (patch: Partial<ReaderPrefs>) => void,
] {
  const prefs = useSyncExternalStore(
    subscribe,
    getReaderPrefsSnapshot,
    () => DEFAULT_READER_PREFS,
  );
  const update = useCallback((patch: Partial<ReaderPrefs>) => {
    const next: ReaderPrefs = {
      ...getReaderPrefsSnapshot(),
      ...patch,
    };
    readerPrefsCache = next;
    writeJson(READER_PREFS_KEY, next);
    emit();
  }, []);
  return [prefs, update] as const;
}

/* ---------- Salvador de progresso com throttle ---------- */

/**
 * Hook do player: retorna saveProgress(entry, position, duration, force?).
 * Grava no máximo 1× a cada `intervalSeconds` (padrão 5s) para não martelar o
 * localStorage em todo timeupdate; o último tick pendente é gravado com
 * atraso (trailing), então nada se perde ao pausar/fechar. `force=true`
 * grava imediatamente (usado no primeiro tick, p/ entrar no histórico).
 */
export function useProgressSaver(intervalSeconds = 5) {
  type Pending = { entry: WatchProgressBase; position: number; duration: number };
  const lastWriteRef = useRef<number>(0);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const pendingRef = useRef<Pending | null>(null);
  const completedKeyRef = useRef<string>("");
  const lastKnownDurRef = useRef<Record<string, number>>({});

  const flush = useCallback(() => {
    timerRef.current = null;
    const item = pendingRef.current;
    if (!item) return;
    pendingRef.current = null;
    lastWriteRef.current = Date.now();
    saveWatchProgress({
      ...item.entry,
      position: item.position,
      duration: item.duration,
    });
  }, []);

  useEffect(() => {
    return () => {
      if (timerRef.current) {
        clearTimeout(timerRef.current);
        timerRef.current = null;
      }
      flush();
    };
  }, [flush]);

  return useCallback(
    (
      entry: WatchProgressBase,
      position: number,
      duration: number,
      force = false,
    ): void => {
      const validDur =
        Number.isFinite(duration) && duration > 1
          ? duration
          : (lastKnownDurRef.current[entry.key] ?? duration);
      if (Number.isFinite(validDur) && validDur > 1) {
        lastKnownDurRef.current[entry.key] = validDur;
      }

      const isEnding = validDur > 0 && position >= validDur;
      if (isEnding) {
        completedKeyRef.current = entry.key;
      } else if (completedKeyRef.current === entry.key) {
        // Se já concluiu este episódio, ignora ticks tardios de timeupdate no fim
        // a menos que o usuário tenha voltado manualmente para antes de 90%.
        if (!force && validDur > 0 && position >= validDur * 0.9) {
          return;
        }
        completedKeyRef.current = "";
      }

      pendingRef.current = {
        entry,
        position: isEnding ? validDur : position,
        duration: validDur,
      };
      const now = Date.now();
      if (
        force ||
        isEnding ||
        now - lastWriteRef.current >= intervalSeconds * 1000
      ) {
        if (timerRef.current) {
          clearTimeout(timerRef.current);
          timerRef.current = null;
        }
        flush();
        return;
      }
      if (!timerRef.current) {
        timerRef.current = setTimeout(
          flush,
          Math.max(0, lastWriteRef.current + intervalSeconds * 1000 - now),
        );
      }
    },
    [flush, intervalSeconds],
  );
}

/* ---------- Tema (Dark / AMOLED / Claro) ---------- */

export type ThemePref = "dark" | "amoled" | "light";
const THEME_KEY = "otv:theme:v1";

export function applyThemeDom(theme: ThemePref): void {
  if (typeof document === "undefined") return;
  const html = document.documentElement;
  html.classList.remove("dark", "amoled");
  if (theme === "dark") {
    html.classList.add("dark");
  } else if (theme === "amoled") {
    html.classList.add("dark", "amoled");
  }
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) {
    meta.setAttribute(
      "content",
      theme === "amoled" ? "#000000" : theme === "light" ? "#f8fafc" : "#09090b",
    );
  }
}

let themeCache: ThemePref | undefined;

function getThemeSnapshot(): ThemePref {
  if (themeCache === undefined) {
    const raw = readJson<ThemePref | null>(THEME_KEY, null);
    themeCache =
      raw === "amoled" || raw === "light" || raw === "dark" ? raw : "dark";
  }
  return themeCache;
}

export function useThemePref(): readonly [ThemePref, (t: ThemePref) => void] {
  const theme = useSyncExternalStore<ThemePref>(
    subscribe,
    getThemeSnapshot,
    () => "dark",
  );
  const setTheme = useCallback((next: ThemePref) => {
    themeCache = next;
    writeJson(THEME_KEY, next);
    applyThemeDom(next);
    emit();
  }, []);
  return [theme, setTheme] as const;
}

/* ---------- Histórico de buscas recentes ---------- */

const RECENT_SEARCHES_KEY = "otv:recent-searches:v1";
const EMPTY_SEARCHES: string[] = [];
let searchesCache: string[] | null = null;

function getSearchesSnapshot(): string[] {
  if (searchesCache === null) {
    const raw = readJson<string[]>(RECENT_SEARCHES_KEY, EMPTY_SEARCHES);
    searchesCache = Array.isArray(raw)
      ? raw.filter((s) => typeof s === "string" && s.trim().length > 0).slice(0, 6)
      : EMPTY_SEARCHES;
  }
  return searchesCache;
}

export function addRecentSearch(q: string): void {
  const clean = q.trim();
  if (clean.length < 2) return;
  const next = [
    clean,
    ...getSearchesSnapshot().filter(
      (x) => x.toLowerCase() !== clean.toLowerCase(),
    ),
  ].slice(0, 6);
  searchesCache = next;
  writeJson(RECENT_SEARCHES_KEY, next);
  emit();
}

export function clearRecentSearches(): void {
  searchesCache = EMPTY_SEARCHES;
  writeJson(RECENT_SEARCHES_KEY, EMPTY_SEARCHES);
  emit();
}

export function useRecentSearches(): string[] {
  return useSyncExternalStore(subscribe, getSearchesSnapshot, () => EMPTY_SEARCHES);
}

/* ---------- Backup JSON & Sincronização da Biblioteca ---------- */

export interface LibraryBackupPayload {
  version: 1;
  exportedAt: number;
  favorites: FavEntry[];
  history: WatchEntry[];
  audioPref: AudioPref;
  theme?: ThemePref;
  readerPrefs?: ReaderPrefs;
  autoNext?: boolean;
  playbackRate?: number;
}

export function exportLibraryBackup(): LibraryBackupPayload {
  return {
    version: 1,
    exportedAt: Date.now(),
    favorites: getFavsSnapshot(),
    history: getWatchSnapshot(),
    audioPref: getAudioSnapshot(),
    theme: getThemeSnapshot(),
    readerPrefs: getReaderPrefsSnapshot(),
    autoNext: getAutoNextSnapshot(),
    playbackRate: getRateSnapshot(),
  };
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return Boolean(v) && typeof v === "object" && !Array.isArray(v);
}

export function importLibraryBackup(
  rawPayload: unknown,
  mode: "merge" | "replace" = "merge",
): { favsImported: number; historyImported: number } {
  if (!isRecord(rawPayload)) {
    throw new Error("Arquivo de backup inválido.");
  }

  const rawFavs = Array.isArray(rawPayload.favorites) ? rawPayload.favorites : [];
  const rawHist = Array.isArray(rawPayload.history) ? rawPayload.history : [];

  const validFavs: FavEntry[] = [];
  for (const item of rawFavs) {
    if (!isRecord(item)) continue;
    if (typeof item.key !== "string" || typeof item.title !== "string") continue;
    if (item.kind !== "anime" && item.kind !== "manga") continue;
    validFavs.push({
      ...(item as unknown as FavEntry),
      addedAt: typeof item.addedAt === "number" ? item.addedAt : Date.now(),
    });
  }

  const validHist: WatchEntry[] = [];
  for (const item of rawHist) {
    if (!isRecord(item)) continue;
    if (typeof item.key !== "string" || typeof item.title !== "string") continue;
    if (typeof item.episodeId !== "string") continue;
    validHist.push({
      ...(item as unknown as WatchEntry),
      position: typeof item.position === "number" && Number.isFinite(item.position) ? item.position : 0,
      duration: typeof item.duration === "number" && Number.isFinite(item.duration) ? item.duration : 0,
      updatedAt: typeof item.updatedAt === "number" ? item.updatedAt : Date.now(),
    });
  }

  if (mode === "replace") {
    favsCache = validFavs
      .sort((a, b) => b.addedAt - a.addedAt)
      .slice(0, FAVS_LIMIT);
    watchCache = validHist
      .sort((a, b) => b.updatedAt - a.updatedAt)
      .slice(0, HISTORY_LIMIT);
  } else {
    const favMap = new Map<string, FavEntry>();
    for (const f of [...getFavsSnapshot(), ...validFavs]) {
      const prev = favMap.get(f.key);
      if (!prev || f.addedAt >= prev.addedAt) favMap.set(f.key, f);
    }
    favsCache = [...favMap.values()]
      .sort((a, b) => b.addedAt - a.addedAt)
      .slice(0, FAVS_LIMIT);

    const histMap = new Map<string, WatchEntry>();
    for (const h of [...getWatchSnapshot(), ...validHist]) {
      const prev = histMap.get(h.key);
      if (!prev || h.updatedAt >= prev.updatedAt) histMap.set(h.key, h);
    }
    watchCache = [...histMap.values()]
      .sort((a, b) => b.updatedAt - a.updatedAt)
      .slice(0, HISTORY_LIMIT);
  }

  writeJson(FAVS_KEY, favsCache);
  writeJson(HISTORY_KEY, watchCache);

  if (rawPayload.audioPref === "dub" || rawPayload.audioPref === "leg" || rawPayload.audioPref === null) {
    audioCache = rawPayload.audioPref;
    writeJson(AUDIO_KEY, audioCache);
  }
  if (rawPayload.theme === "dark" || rawPayload.theme === "amoled" || rawPayload.theme === "light") {
    themeCache = rawPayload.theme;
    writeJson(THEME_KEY, themeCache);
    applyThemeDom(themeCache);
  }
  if (typeof rawPayload.autoNext === "boolean") {
    autoNextCache = rawPayload.autoNext;
    writeJson(AUTONEXT_KEY, autoNextCache);
  }
  if (typeof rawPayload.playbackRate === "number" && ALLOWED_RATES.has(rawPayload.playbackRate)) {
    rateCache = rawPayload.playbackRate;
    writeJson(RATE_KEY, rateCache);
  }

  emit();
  return {
    favsImported: validFavs.length,
    historyImported: validHist.length,
  };
}
