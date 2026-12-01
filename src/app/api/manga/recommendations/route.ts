import { NextRequest, NextResponse } from "next/server";
import { mangaRecommendations } from "@/lib/mangadex";
import { cached, edgeCacheHeaders, NO_STORE_HEADERS } from "@/lib/cache";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

export async function GET(req: NextRequest) {
  const id = req.nextUrl.searchParams.get("id")?.trim();
  if (!id || !/^[0-9a-f-]{36}$/i.test(id)) {
    return NextResponse.json(
      { error: "id inválido" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  try {
    const items = await cached(`manga:recs:v2:${id}`, 60 * 60 * 1000, () =>
      mangaRecommendations(id),
    );
    return NextResponse.json(
      { items },
      { headers: edgeCacheHeaders(1800, 7200, "id") },
    );
  } catch (err) {
    return NextResponse.json(
      { error: err instanceof Error ? err.message : "Erro inesperado" },
      { status: 502, headers: NO_STORE_HEADERS },
    );
  }
}
