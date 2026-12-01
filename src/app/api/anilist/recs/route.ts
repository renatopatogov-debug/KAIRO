import { NextRequest, NextResponse } from "next/server";
import { fetchAnimeRecs } from "@/lib/anilist";
import { cached, edgeCacheHeaders, NO_STORE_HEADERS } from "@/lib/cache";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

export async function GET(req: NextRequest) {
  const sp = req.nextUrl.searchParams;
  const name = sp.get("name")?.trim() ?? "";
  const nameEn = sp.get("nameEn")?.trim() || null;
  if (!name && !nameEn) {
    return NextResponse.json(
      { error: "name obrigatório" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  try {
    const items = await cached(
      `anilist:recs:v2:${nameEn ?? ""}:${name}`,
      60 * 60 * 1000,
      () => fetchAnimeRecs(name, nameEn),
    );
    return NextResponse.json(
      { items },
      { headers: edgeCacheHeaders(1800, 7200, "name|nameEn") },
    );
  } catch (err) {
    return NextResponse.json(
      { error: err instanceof Error ? err.message : "Erro inesperado" },
      { status: 502, headers: NO_STORE_HEADERS },
    );
  }
}
