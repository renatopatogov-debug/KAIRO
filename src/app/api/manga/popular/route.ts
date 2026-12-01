import { NextRequest, NextResponse } from "next/server";
import { popularMangas } from "@/lib/mangadex";
import { cached, edgeCacheHeaders, NO_STORE_HEADERS } from "@/lib/cache";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

export async function GET(req: NextRequest) {
  const sp = req.nextUrl.searchParams;
  const offset = Math.max(0, Number(sp.get("offset") ?? 0) || 0);
  const limit = Math.min(32, Math.max(1, Number(sp.get("limit") ?? 20) || 20));
  const status = sp.get("status")?.trim() || "";
  const demographic = sp.get("demographic")?.trim() || "";
  const sort = sp.get("sort")?.trim() || "";

  try {
    const data = await cached(
      `manga:popular:${offset}:${limit}:${status}:${demographic}:${sort}`,
      15 * 60 * 1000,
      () => popularMangas(offset, limit, { status, demographic, sort }),
    );
    return NextResponse.json(data, {
      headers: edgeCacheHeaders(
        600,
        3600,
        "offset|limit|status|demographic|sort",
      ),
    });
  } catch (err) {
    return NextResponse.json(
      { error: err instanceof Error ? err.message : "Erro inesperado" },
      { status: 502, headers: NO_STORE_HEADERS },
    );
  }
}
