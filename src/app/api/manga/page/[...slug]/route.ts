import { NextRequest, NextResponse } from "next/server";
import {
  isCrossSiteHotlink,
  isHttpUrl,
  isSafeImageContentType,
  isSafePathSegment,
  streamImageProxyResponse,
} from "@/lib/image-proxy";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

const BROWSER_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

const PAGE_CACHE_HEADERS = {
  "Cache-Control": "public, max-age=604800, immutable",
  "Netlify-CDN-Cache-Control": "public, max-age=604800",
  "CDN-Cache-Control": "public, max-age=604800",
  "Netlify-Vary": "query=b",
};

function isUsableUpstream(res: Response): boolean {
  return res.ok && isSafeImageContentType(res.headers.get("content-type"));
}

export async function GET(
  req: NextRequest,
  props: { params: Promise<{ slug: string[] }> },
) {
  if (isCrossSiteHotlink(req)) {
    return NextResponse.json({ error: "Hotlink não permitido" }, { status: 403 });
  }
  const { slug } = await props.params;

  if (!slug || slug.length < 2 || !slug.every(isSafePathSegment)) {
    return NextResponse.json({ error: "Rota inválida" }, { status: 400 });
  }

  // --- Caso 1: KakaManga (/api/manga/page/kaka/{slug}/{chapterSlug}/{fileName}) ---
  if (slug[0] === "kaka" && slug.length >= 4) {
    const [, mangaSlug, chapterSlug, ...rest] = slug;
    const fileName = rest.join("/");
    const primaryUrl = `https://img-r1.2xstorage.com/${mangaSlug}/${chapterSlug}/${fileName}`;
    const fallbackUrl = `https://imgs-1.2xstorage.com/${mangaSlug}/${chapterSlug}/${fileName}`;

    try {
      let upstream = await fetch(primaryUrl, {
        headers: {
          "User-Agent": BROWSER_UA,
          Referer: "https://www.kakamanga.com/",
          Accept: "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
        },
        cache: "no-store",
        signal: AbortSignal.timeout(9_000),
      });

      if (!isUsableUpstream(upstream)) {
        const fbRes = await fetch(fallbackUrl, {
          headers: {
            "User-Agent": BROWSER_UA,
            Referer: "https://www.kakamanga.com/",
            Accept: "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
          },
          cache: "no-store",
          signal: AbortSignal.timeout(7_000),
        }).catch(() => null);

        if (fbRes && isUsableUpstream(fbRes)) {
          await upstream.body?.cancel().catch(() => {});
          upstream = fbRes;
        }
      }

      if (!upstream.ok) {
        await upstream.body?.cancel().catch(() => {});
        return NextResponse.json(
          { error: `KakaManga image HTTP ${upstream.status}` },
          { status: upstream.status === 404 ? 404 : 502 },
        );
      }

      return await streamImageProxyResponse(upstream, PAGE_CACHE_HEADERS, "image/webp");
    } catch {
      return NextResponse.json(
        { error: "Falha ao carregar página do KakaManga" },
        { status: 504 },
      );
    }
  }

  // --- Caso 2: MangaDex At-Home (/api/manga/page/{hash}/{fileName}) ---
  const [hash, ...restFiles] = slug;
  const fileName = restFiles.join("/");

  if (!hash || !fileName) {
    return NextResponse.json({ error: "Parâmetros de página ausentes" }, { status: 400 });
  }

  const baseParam = req.nextUrl.searchParams.get("b");
  let validBaseUrl: string | null = null;
  if (baseParam && isHttpUrl(baseParam)) {
    try {
      const u = new URL(baseParam);
      const h = u.hostname.toLowerCase();
      if (h.endsWith(".mangadex.org") || h.endsWith(".mangadex.network")) {
        validBaseUrl = u.origin;
      }
    } catch {
      // Ignora baseUrl inválida
    }
  }

  const primaryUrl = validBaseUrl
    ? `${validBaseUrl}/data/${hash}/${fileName}`
    : `https://uploads.mangadex.org/data/${hash}/${fileName}`;

  const cdnFallbackUrl = `https://uploads.mangadex.org/data/${hash}/${fileName}`;
  const dataSaverUrl = validBaseUrl
    ? `${validBaseUrl}/data-saver/${hash}/${fileName}`
    : `https://uploads.mangadex.org/data-saver/${hash}/${fileName}`;

  try {
    let upstream = await fetch(primaryUrl, {
      headers: {
        "User-Agent": "OtakuVerseDemo/1.0",
        Accept: "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
      },
      cache: "no-store",
      signal: AbortSignal.timeout(8_500),
    });

    // Se o nó At-Home falhou, tenta o CDN oficial da MangaDex
    if (!isUsableUpstream(upstream) && primaryUrl !== cdnFallbackUrl) {
      const fb = await fetch(cdnFallbackUrl, {
        headers: {
          "User-Agent": BROWSER_UA,
          Accept: "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
        },
        cache: "no-store",
        signal: AbortSignal.timeout(7_000),
      }).catch(() => null);

      if (fb && isUsableUpstream(fb)) {
        await upstream.body?.cancel().catch(() => {});
        upstream = fb;
      }
    }

    // Se ainda falhar, tenta a versão compactada (data-saver)
    if (!isUsableUpstream(upstream)) {
      const ds = await fetch(dataSaverUrl, {
        headers: {
          "User-Agent": "OtakuVerseDemo/1.0",
          Accept: "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
        },
        cache: "no-store",
        signal: AbortSignal.timeout(6_000),
      }).catch(() => null);

      if (ds && isUsableUpstream(ds)) {
        await upstream.body?.cancel().catch(() => {});
        upstream = ds;
      }
    }

    if (!upstream.ok) {
      await upstream.body?.cancel().catch(() => {});
      return NextResponse.json(
        { error: `MangaDex page HTTP ${upstream.status}` },
        { status: upstream.status === 404 ? 404 : 502 },
      );
    }

    return await streamImageProxyResponse(upstream, PAGE_CACHE_HEADERS, "image/jpeg");
  } catch {
    return NextResponse.json(
      { error: "Timeout ou falha ao carregar página de mangá" },
      { status: 504 },
    );
  }
}
