// OtakuVerse — Service Worker v2
//
// Camadas:
//   1. Cross-origin                     → passa direto (não mexemos)
//   2. /__otv/* (manifestos de download)→ cache-only (servem offline)
//   3. /api/img  (páginas de mangá)     → cache-first no cache de DOWNLOADS
//   4. /api/{manga,anime,anilist}/*.json→ network-first com espelho em
//                                         otv-api-v1 (FIFO, trim 80) para
//                                         abrir catálogo visitado offline
//   5. demais /api/*                    → passa direto
//   6. estáticos (icons, manifest, sw)  → cache-first no cache do app
//   7. navegação                        → network-first com fallback pro shell
//
// Os caches otv-downloads-v1 e otv-api-v1 sobrevivem a updates do SW
// (só o cache de estáticos é limpo por versão).

const CACHE = "otv-v9";
const DL_CACHE = "otv-downloads-v5";
const API_CACHE = "otv-api-v5";
const ARCADE_CACHE = "otv-arcade-v2";
const API_CACHE_LIMIT = 80;

const API_JSON = /^\/api\/(manga|anime|anilist|arcade)\/(?!cover\/|page\/)/;

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE)
      .then((cache) =>
        cache.addAll([
          "/",
          "/manifest.webmanifest",
          "/icons/icon.svg",
          "/icons/icon-192.png",
          "/icons/icon-512.png",
        ]),
      )
      .then(() => self.skipWaiting()),
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    (async () => {
      const keys = await caches.keys();
      await Promise.all(
        keys
          .filter(
            (k) =>
              k !== CACHE &&
              k !== DL_CACHE &&
              k !== API_CACHE &&
              k !== ARCADE_CACHE,
          )
          .map((k) => caches.delete(k)),
      );
      await self.clients.claim();
    })(),
  );
});

/** FIFO trim do espelho de APIs. */
async function trimApiCache() {
  const cache = await caches.open(API_CACHE);
  const keys = await cache.keys();
  if (keys.length > API_CACHE_LIMIT) {
    await Promise.all(
      keys.slice(0, keys.length - API_CACHE_LIMIT).map((k) => cache.delete(k)),
    );
  }
}

async function apiMirror(url) {
  const cache = await caches.open(API_CACHE);
  const cached = await cache.match(url, { ignoreSearch: false });
  // Network-first: tenta a rede, cai pro espelho em caso de falha
  try {
    const res = await fetch(url, { cache: "no-store" });
    if (res.status === 200) {
      await cache.put(url, res.clone()).catch(() => {});
      trimApiCache(); // fire-and-forget
    }
    return res;
  } catch (err) {
    if (cached) return cached;
    throw err;
  }
}

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;

  const url = new URL(req.url);

  // 1. Cross-origin: deixa o navegador resolver
  if (url.origin !== self.location.origin) return;

  // 2. Manifestos de download: cache-only
  if (url.pathname.startsWith("/__otv/")) {
    event.respondWith(
      (async () => {
        const hit = await caches.open(DL_CACHE).then((c) => c.match(req));
        return hit ?? new Response("Not found", { status: 404 });
      })(),
    );
    return;
  }

  // 3a. Páginas de mangá baixadas: cache-first APENAS no DL_CACHE
  // (navegação normal nunca grava no DL_CACHE — só downloads explícitos).
  // Em /api/manga/page/{hash}/{fileName}, ignoramos ?b= / ?retry= porque o
  // path já identifica univocamente a página e o nó At-Home muda entre sessões.
  if (
    url.pathname === "/api/img" ||
    url.pathname.startsWith("/api/manga/page/")
  ) {
    const isMangaPagePath = url.pathname.startsWith("/api/manga/page/");
    event.respondWith(
      (async () => {
        const cache = await caches.open(DL_CACHE);
        const hit = await cache.match(req, { ignoreSearch: isMangaPagePath });
        if (hit) return hit;
        try {
          return await fetch(req);
        } catch {
          return new Response(null, { status: 504 });
        }
      })(),
    );
    return;
  }

  // 3b. Capas de mangá via proxy: network-first sem prender erros no cache local.
  if (url.pathname.startsWith("/api/manga/cover/")) {
    event.respondWith(
      fetch(req).catch(() => new Response(null, { status: 504 })),
    );
    return;
  }

  // 4. APIs de catálogo: network-first com espelho
  if (API_JSON.test(url.pathname)) {
    event.respondWith(
      apiMirror(req).catch(
        () => new Response(JSON.stringify({ error: "Offline" }), {
          status: 503,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    return;
  }

  // 5. Outras /api/*: direto
  if (url.pathname.startsWith("/api/")) return;

  // 6. Estáticos com hash/ícones/manifest: cache-first
  if (
    url.pathname.startsWith("/icons/") ||
    url.pathname === "/manifest.webmanifest" ||
    url.pathname.startsWith("/_next/static/")
  ) {
    event.respondWith(
      (async () => {
        const cache = await caches.open(CACHE);
        const hit = await cache.match(req);
        if (hit) return hit;
        const res = await fetch(req);
        if (res.status === 200) await cache.put(req, res.clone()).catch(() => {});
        return res;
      })(),
    );
    return;
  }

  // 6b. Jogos e apps do Arcade (/arcade/*): network-first com espelho offline
  if (url.pathname === "/arcade" || url.pathname.startsWith("/arcade/")) {
    event.respondWith(
      (async () => {
        const cache = await caches.open(ARCADE_CACHE);
        try {
          const res = await fetch(req);
          if (res.status === 200) await cache.put(req, res.clone()).catch(() => {});
          return res;
        } catch {
          const hit = await cache.match(req, { ignoreSearch: true });
          if (hit) return hit;
          if (req.mode === "navigate") {
            const shell = await caches.open(CACHE);
            return (await shell.match("/")) ?? Response.error();
          }
          return Response.error();
        }
      })(),
    );
    return;
  }

  // 7. Navegação: network-first com fallback pro shell
  if (req.mode === "navigate") {
    event.respondWith(
      (async () => {
        try {
          return await fetch(req);
        } catch {
          const cache = await caches.open(CACHE);
          return (await cache.match("/")) ?? Response.error();
        }
      })(),
    );
  }
});
