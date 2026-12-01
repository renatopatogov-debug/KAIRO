import { NextResponse } from "next/server";
import { cached, NO_STORE_HEADERS, peekCached, setCached } from "@/lib/cache";
import { fetchScores, normalizeTitle } from "@/lib/anilist";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

const SCORE_TTL_MS = 12 * 3600_000;

/**
 * POST { titles: string[] } → { results: (number|null)[] }
 * Notas do AniList (averageScore 0-100) alinhadas por índice, com cache
 * unitário por título normalizado para reaproveitar hits entre páginas.
 * Enhancement only: em qualquer falha devolve results null com 200,
 * para nunca quebrar a UI das listas.
 */
export async function POST(req: Request) {
  let rawTitles: string[] = [];
  try {
    const body = await req.json();
    rawTitles = Array.isArray(body?.titles)
      ? body.titles
          .slice(0, 24)
          .map((t: unknown) => (typeof t === "string" ? t.trim() : ""))
      : [];
  } catch {
    return NextResponse.json({ results: null }, { headers: NO_STORE_HEADERS });
  }

  if (rawTitles.length === 0) {
    return NextResponse.json({ results: [] }, { headers: NO_STORE_HEADERS });
  }

  const results: (number | null)[] = rawTitles.map(() => null);
  const missingByNorm = new Map<string, { rawTitle: string; indices: number[] }>();

  rawTitles.forEach((title, idx) => {
    const norm = normalizeTitle(title);
    if (!norm) return;
    const hit = peekCached<number | null>(`anilist:score:${norm}`, SCORE_TTL_MS);
    if (hit.hit) {
      results[idx] = hit.value;
      return;
    }
    const bucket = missingByNorm.get(norm);
    if (bucket) {
      bucket.indices.push(idx);
    } else {
      missingByNorm.set(norm, { rawTitle: title, indices: [idx] });
    }
  });

  if (missingByNorm.size === 0) {
    return NextResponse.json({ results }, { headers: NO_STORE_HEADERS });
  }

  try {
    const entries = [...missingByNorm.entries()];
    const inflightKey = `anilist:batch-miss:${entries.map(([n]) => n).join("¦")}`;
    const fetched = await cached(inflightKey, 30_000, () =>
      fetchScores(entries.map(([, v]) => v.rawTitle)),
    );
    entries.forEach(([norm, bucket], i) => {
      const score = fetched[i] ?? null;
      setCached(`anilist:score:${norm}`, score);
      for (const idx of bucket.indices) {
        results[idx] = score;
      }
    });
    return NextResponse.json({ results }, { headers: NO_STORE_HEADERS });
  } catch {
    return NextResponse.json({ results }, { headers: NO_STORE_HEADERS });
  }
}
