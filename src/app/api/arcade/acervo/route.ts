import { NextRequest, NextResponse } from "next/server";
import { cached, edgeCacheHeaders, NO_STORE_HEADERS } from "@/lib/cache";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

interface DriveFileEntry {
  id: string;
  name: string;
  webViewLink?: string;
  thumbnailLink?: string;
  mimeType?: string;
  size?: string;
}

const DEFAULT_GDRIVE_KEY = "AIzaSyCLscTYHULt_5Ai0ZqLCJclW05tD2B6pnc";
const DEFAULT_FOLDER_ID = "1sZZgnW_XaNiyKSzhYatP3AXClPaI2rjW";

async function fetchAcervoFiles(): Promise<{
  jogos: DriveFileEntry[];
  capas: DriveFileEntry[];
}> {
  const apiKey = (process.env.GDRIVE_API_KEY ?? "").trim() || DEFAULT_GDRIVE_KEY;
  const folderId =
    (process.env.GDRIVE_FOLDER_ID ?? "").trim() || DEFAULT_FOLDER_ID;

  const arquivos: DriveFileEntry[] = [];
  let pageToken = "";

  for (let page = 0; page < 5; page++) {
    const params = new URLSearchParams({
      q: `'${folderId}' in parents and trashed=false`,
      fields: "nextPageToken,files(id,name,webViewLink,thumbnailLink,mimeType,size)",
      pageSize: "1000",
      key: apiKey,
    });
    if (pageToken) params.set("pageToken", pageToken);

    const res = await fetch(
      `https://www.googleapis.com/drive/v3/files?${params.toString()}`,
      { cache: "no-store", signal: AbortSignal.timeout(7_500) },
    );
    const json = (await res.json().catch(() => null)) as {
      error?: { message?: string };
      files?: DriveFileEntry[];
      nextPageToken?: string;
    } | null;

    if (!res.ok || json?.error) {
      throw new Error(
        json?.error?.message || `Google Drive HTTP ${res.status}`,
      );
    }

    if (Array.isArray(json?.files)) {
      arquivos.push(...json.files);
    }
    pageToken = json?.nextPageToken ?? "";
    if (!pageToken) break;
  }

  const jogos = arquivos.filter(
    (f) =>
      !String(f.mimeType || "").includes("image") &&
      !String(f.mimeType || "").includes("folder"),
  );
  const capas = arquivos.filter((f) =>
    String(f.mimeType || "").includes("image"),
  );

  return { jogos, capas };
}

export async function GET(req: NextRequest) {
  const refresh = req.nextUrl.searchParams.get("refresh") === "1";

  try {
    const cacheKey = refresh
      ? `arcade:acervo:fresh:${Date.now()}`
      : "arcade:acervo:v1";
    const data = await cached(cacheKey, 6 * 60 * 60 * 1000, fetchAcervoFiles);

    return NextResponse.json(data, {
      headers: refresh
        ? NO_STORE_HEADERS
        : edgeCacheHeaders(3600, 21600, "refresh", 300),
    });
  } catch (err) {
    return NextResponse.json(
      { error: err instanceof Error ? err.message : "Erro ao consultar Drive" },
      { status: 502, headers: NO_STORE_HEADERS },
    );
  }
}
