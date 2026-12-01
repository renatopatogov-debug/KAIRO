import { createHash } from "node:crypto";

// Cache em 2 camadas:
// - L1: Map LRU em memória com deduplicação singleflight.
// - L2 (opcional, ttlMs >= 30min): Upstash Redis REST ou Netlify Blobs HTTP API
//   para preservar catálogos caros entre cold starts sem dependências externas.
type Entry = { at: number; data: unknown };

const store = new Map<string, Entry>();
const inflight = new Map<string, Promise<unknown>>();
const MAX_ENTRIES = 600;
const L2_MIN_TTL_MS = 30 * 60_000;
const MAX_L2_BYTES = 1_500_000;

export const NO_STORE_HEADERS: Record<string, string> = {
  "Cache-Control": "private, no-cache, no-store, must-revalidate",
  "Netlify-CDN-Cache-Control": "no-store",
  "CDN-Cache-Control": "no-store",
};

/**
 * Headers para cache seguro na CDN da Netlify (com stale-while-revalidate)
 * e cache curto no navegador, isolado pelas chaves de query informadas.
 */
export function edgeCacheHeaders(
  edgeMaxAgeSec: number,
  swrSec = edgeMaxAgeSec * 3,
  varyQuery?: string,
  browserMaxAgeSec = 60,
): Record<string, string> {
  const headers: Record<string, string> = {
    "Cache-Control": `public, max-age=${browserMaxAgeSec}, stale-while-revalidate=${edgeMaxAgeSec}`,
    "Netlify-CDN-Cache-Control": `public, max-age=${edgeMaxAgeSec}, stale-while-revalidate=${swrSec}`,
    "CDN-Cache-Control": `public, max-age=${edgeMaxAgeSec}, stale-while-revalidate=${swrSec}`,
  };
  if (varyQuery) {
    headers["Netlify-Vary"] = `query=${varyQuery}`;
  }
  return headers;
}

/* ---------- Camada L2 Distribuída Opcional (Upstash Redis / Netlify Blobs) ---------- */

type L2Config =
  | { kind: "upstash"; url: string; token: string }
  | { kind: "blobs"; apiUrl: string; siteId: string; token: string };

function resolveL2Config(): L2Config | null {
  const upUrl = (process.env.UPSTASH_REDIS_REST_URL ?? "").trim().replace(/\/+$/, "");
  const upToken = (process.env.UPSTASH_REDIS_REST_TOKEN ?? "").trim();
  if (upUrl && upToken) {
    return { kind: "upstash", url: upUrl, token: upToken };
  }

  const manualSite = (process.env.NETLIFY_SITE_ID ?? "").trim();
  const manualToken = (process.env.NETLIFY_API_TOKEN ?? "").trim();
  if (manualSite && manualToken) {
    return {
      kind: "blobs",
      apiUrl: "https://api.netlify.com/api/v1",
      siteId: manualSite,
      token: manualToken,
    };
  }
  return null;
}

function l2HashKey(key: string): string {
  return "otv_" + createHash("sha256").update(key).digest("hex").slice(0, 32);
}

interface L2Envelope<T> {
  exp: number;
  v: T;
}

async function l2Get<T>(
  key: string,
): Promise<{ hit: true; data: T } | { hit: false }> {
  const cfg = resolveL2Config();
  if (!cfg) return { hit: false };
  const hKey = l2HashKey(key);

  try {
    let rawJson: string | null = null;
    if (cfg.kind === "upstash") {
      const res = await fetch(cfg.url, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${cfg.token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify(["GET", hKey]),
        cache: "no-store",
        signal: AbortSignal.timeout(1200),
      });
      if (!res.ok) return { hit: false };
      const body = (await res.json()) as { result?: string | null };
      rawJson = typeof body.result === "string" ? body.result : null;
    } else {
      const res = await fetch(
        `${cfg.apiUrl}/sites/${encodeURIComponent(cfg.siteId)}/blobs/otakuverse-cache/${encodeURIComponent(hKey)}`,
        {
          method: "GET",
          headers: { Authorization: `Bearer ${cfg.token}` },
          cache: "no-store",
          signal: AbortSignal.timeout(1200),
        },
      );
      if (!res.ok) return { hit: false };
      rawJson = await res.text();
    }

    if (!rawJson) return { hit: false };
    const env = JSON.parse(rawJson) as L2Envelope<T>;
    if (!env || typeof env.exp !== "number" || env.exp <= Date.now()) {
      return { hit: false };
    }
    return { hit: true, data: env.v };
  } catch {
    return { hit: false };
  }
}

async function l2Set<T>(key: string, data: T, ttlMs: number): Promise<void> {
  const cfg = resolveL2Config();
  if (!cfg) return;
  const hKey = l2HashKey(key);

  try {
    const serialized = JSON.stringify({
      exp: Date.now() + ttlMs,
      v: data,
    } satisfies L2Envelope<T>);
    if (serialized.length > MAX_L2_BYTES) return;

    if (cfg.kind === "upstash") {
      await fetch(cfg.url, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${cfg.token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify(["SET", hKey, serialized, "PX", String(ttlMs)]),
        cache: "no-store",
        signal: AbortSignal.timeout(1500),
      });
    } else {
      await fetch(
        `${cfg.apiUrl}/sites/${encodeURIComponent(cfg.siteId)}/blobs/otakuverse-cache/${encodeURIComponent(hKey)}`,
        {
          method: "PUT",
          headers: {
            Authorization: `Bearer ${cfg.token}`,
            "Content-Type": "application/json",
          },
          body: serialized,
          cache: "no-store",
          signal: AbortSignal.timeout(1500),
        },
      );
    }
  } catch {
    /* escrita L2 best-effort */
  }
}

/* ---------- Camada L1 RAM ---------- */

export function peekCached<T>(
  key: string,
  ttlMs: number,
): { hit: true; value: T } | { hit: false } {
  const entry = store.get(key);
  if (!entry) return { hit: false };
  if (Date.now() - entry.at < ttlMs) {
    store.delete(key);
    store.set(key, entry);
    return { hit: true, value: entry.data as T };
  }
  store.delete(key);
  return { hit: false };
}

export function setCached<T>(key: string, data: T): void {
  if (store.has(key)) {
    store.delete(key);
  } else if (store.size >= MAX_ENTRIES) {
    const oldest = store.keys().next().value;
    if (oldest !== undefined) store.delete(oldest);
  }
  store.set(key, { at: Date.now(), data });
}

export async function cached<T>(
  key: string,
  ttlMs: number,
  fn: () => Promise<T>,
): Promise<T> {
  const hit = store.get(key);
  const now = Date.now();
  if (hit) {
    if (now - hit.at < ttlMs) {
      // Move para o fim (LRU simples)
      store.delete(key);
      store.set(key, hit);
      return hit.data as T;
    }
    store.delete(key);
  }

  const running = inflight.get(key);
  if (running) {
    return running as Promise<T>;
  }

  const task: Promise<T> = (async () => {
    try {
      const useL2 = ttlMs >= L2_MIN_TTL_MS && resolveL2Config() !== null;
      if (useL2) {
        const l2Hit = await l2Get<T>(key);
        if (l2Hit.hit) {
          setCached(key, l2Hit.data);
          return l2Hit.data;
        }
      }

      const data = await fn();
      if (data !== undefined) {
        setCached(key, data);
        if (useL2) {
          void l2Set(key, data, ttlMs);
        }
      }
      return data;
    } finally {
      inflight.delete(key);
    }
  })();

  inflight.set(key, task);
  return task;
}
