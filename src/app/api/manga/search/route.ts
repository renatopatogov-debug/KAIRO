import { NextRequest, NextResponse } from "next/server";
import { searchMangas } from "@/lib/mangadex";
import { cached, edgeCacheHeaders, NO_STORE_HEADERS } from "@/lib/cache";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

export async function GET(req: NextRequest) {
  const sp = req.nextUrl.searchParams;
  const q = (sp.get("q") ?? "").trim();
  const offset = Math.max(0, Number(sp.get("offset") ?? 0) || 0);
  const limit = Math.min(32, Math.max(1, Number(sp.get("limit") ?? 20) || 20));
  const status = sp.get("status")?.trim() || "";
  const demographic = sp.get("demographic")?.trim() || "";
  const sort = sp.get("sort")?.trim() || "";

  if (!q) {
    return NextResponse.json(
      { error: "Parâmetro 'q' é obrigatório" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  try {
    const data = await cached(
      `manga:search:${q}:${offset}:${limit}:${status}:${demographic}:${sort}`,
      10 * 60 * 1000,
      () => searchMangas(q, offset, limit, { status, demographic, sort }),
    );
    return NextResponse.json(data, {
      headers: edgeCacheHeaders(
        300,
        1800,
        "q|offset|limit|status|demographic|sort",
      ),
    });
  } catch (err) {
    return NextResponse.json(
      { error: err instanceof Error ? err.message : "Erro inesperado" },
      { status: 502, headers: NO_STORE_HEADERS },
    );
  }
}
