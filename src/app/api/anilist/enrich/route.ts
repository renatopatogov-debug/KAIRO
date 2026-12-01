import { NextResponse } from "next/server";
import { cached, edgeCacheHeaders, NO_STORE_HEADERS } from "@/lib/cache";
import { enrichAnime } from "@/lib/anilist";
import {
  fetchAniZipMapping,
  ptBrTitle,
  type AniZipMapping,
} from "@/lib/anizip";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

/**
 * GET /api/anilist/enrich?name=...&nameEn=...
 * Enriquecimento de um anime: dados do AniList (nota, gêneros, banner HD,
 * trailer, idMal) + título pt-BR e episódios localizados do ani.zip.
 */
export async function GET(req: Request) {
  const { searchParams } = new URL(req.url);
  const name = (searchParams.get("name") ?? "").trim();
  const nameEn = (searchParams.get("nameEn") ?? "").trim();
  if (!name && !nameEn) {
    return NextResponse.json(
      { error: "Informe name ou nameEn" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  const cacheKey = `anilist:enrich:${(nameEn || name).toLowerCase()}`;
  try {
    const result = await cached(cacheKey, 12 * 3600_000, async () => {
      const media = await enrichAnime(name, nameEn || null);
      let anizip: AniZipMapping | null = null;
      let titlePtBr: string | null = null;
      if (media?.id) {
        anizip = await fetchAniZipMapping(media.id);
        titlePtBr = ptBrTitle(anizip);
      }
      return { media, anizip, titlePtBr };
    });
    return NextResponse.json(result, {
      headers: result.media
        ? edgeCacheHeaders(3600, 43200, "name|nameEn", 300)
        : NO_STORE_HEADERS,
    });
  } catch (e) {
    return NextResponse.json(
      {
        media: null,
        anizip: null,
        titlePtBr: null,
        error: e instanceof Error ? e.message : "Erro enrich",
      },
      { status: 200, headers: NO_STORE_HEADERS },
    );
  }
}
