import type { Metadata } from "next";
import { OtakuVerseApp } from "@/components/otakuverse/otakuverse-app";
import { cached } from "@/lib/cache";
import { fetchAnimeDetail } from "@/lib/otakulogia";
import { mangaMetaSummary } from "@/lib/mangadex";
import { sfhdSeries } from "@/lib/animesfhd";
import { anipDetail } from "@/lib/fallback-anime";

type SearchParamsInput = Promise<Record<string, string | string[] | undefined>>;

function pickParam(
  sp: Record<string, string | string[] | undefined>,
  key: string,
): string {
  const val = sp[key];
  return Array.isArray(val) ? (val[0] ?? "").trim() : (val ?? "").trim();
}

function truncateDesc(raw: string | null | undefined, max = 160): string {
  const clean = (raw ?? "").replace(/\s+/g, " ").trim();
  if (!clean) {
    return "Animes e mangás em um só lugar — streaming, leitor offline e Arcade P2P.";
  }
  return clean.length > max ? `${clean.slice(0, max - 1)}…` : clean;
}

async function withTimeout<T>(task: Promise<T>, ms = 2500): Promise<T | null> {
  return Promise.race<T | null>([
    task.catch(() => null),
    new Promise<null>((resolve) => setTimeout(() => resolve(null), ms)),
  ]);
}

export async function generateMetadata({
  searchParams,
}: {
  searchParams: SearchParamsInput;
}): Promise<Metadata> {
  const sp = await searchParams;
  const v = pickParam(sp, "v");

  let title = "OtakuVerse — Animes & Mangás";
  let description =
    "Explore animes e mangás em um só lugar: busca, catálogo, episódios, leitor de mangás com downloads offline.";
  let imageUrl: string | null = "/icons/icon-512.png";

  if (v === "animes") {
    title = "Catálogo de Animes — OtakuVerse";
  } else if (v === "mangas") {
    title = "Catálogo de Mangás — OtakuVerse";
  } else if (v === "arcade") {
    title = "OtakuVerse Arcade — GhostChat, P2P & Jogos";
  } else if (v === "favorites") {
    title = "Meus Favoritos — OtakuVerse";
  } else if (v === "downloads") {
    title = "Downloads Offline — OtakuVerse";
  } else if (v === "search") {
    const q = pickParam(sp, "q");
    if (q) title = `Busca: ${q} — OtakuVerse`;
  } else if (v === "anime") {
    const cid = Number(pickParam(sp, "cid"));
    if (Number.isInteger(cid) && cid > 0) {
      const detail = await withTimeout(
        cached(`anime:detail:${cid}:*`, 15 * 60 * 1000, () =>
          fetchAnimeDetail(cid, null),
        ),
      );
      if (detail?.anime) {
        title = `${detail.anime.name} — OtakuVerse`;
        description = truncateDesc(detail.anime.synopsis);
        if (detail.anime.posterUrl) imageUrl = detail.anime.posterUrl;
      }
    }
  } else if (v === "manga") {
    const id = pickParam(sp, "id");
    if (id) {
      const manga = await withTimeout(
        cached(`manga:og:${id}`, 60 * 60 * 1000, () => mangaMetaSummary(id)),
      );
      if (manga) {
        title = `${manga.title} (Mangá) — OtakuVerse`;
        description = truncateDesc(manga.description);
        if (manga.coverUrl) imageUrl = manga.coverUrl;
      }
    }
  } else if (v === "sfhd") {
    const sid = pickParam(sp, "sid");
    if (sid) {
      const series = await withTimeout(sfhdSeries(sid));
      if (series) {
        title = `${series.title} (HLS) — OtakuVerse`;
        description = truncateDesc(series.description);
        if (series.backdropUrl || series.coverUrl) {
          imageUrl = series.backdropUrl || series.coverUrl;
        }
      }
    }
  } else if (v === "fallback") {
    const slug = pickParam(sp, "slug");
    if (slug) {
      const fb = await withTimeout(anipDetail(slug));
      if (fb) {
        title = `${fb.title} — OtakuVerse`;
        description = truncateDesc(fb.synopsis);
        if (fb.posterUrl) imageUrl = fb.posterUrl;
      }
    }
  }

  return {
    title,
    description,
    openGraph: {
      title,
      description,
      type: "website",
      siteName: "OtakuVerse",
      images: imageUrl ? [{ url: imageUrl }] : undefined,
    },
    twitter: {
      card: "summary_large_image",
      title,
      description,
      images: imageUrl ? [imageUrl] : undefined,
    },
  };
}

export default function HomePage() {
  return <OtakuVerseApp />;
}
