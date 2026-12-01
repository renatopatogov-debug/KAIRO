"use client";

import { useState } from "react";
import { Loader2 } from "lucide-react";
import { fetchJson, useAsync } from "./use-async";
import { Poster } from "./cards";
import { openAnime } from "./hero";
import type { Nav } from "./types";
import type { AniListMedia } from "@/lib/anilist";

export function AnimeRecs({
  name,
  nameEn,
  nav,
}: {
  name: string;
  nameEn?: string | null;
  nav: Nav;
}) {
  const { data, loading } = useAsync<{ items: AniListMedia[] }>(
    (signal) =>
      fetchJson(
        `/api/anilist/recs?name=${encodeURIComponent(name)}${
          nameEn ? `&nameEn=${encodeURIComponent(nameEn)}` : ""
        }`,
        { signal },
      ),
    `anilist-recs:${name}`,
  );
  const [openingId, setOpeningId] = useState<number | null>(null);

  const items = data?.items ?? [];
  if (loading || items.length === 0) return null;

  return (
    <section className="space-y-3">
      <h2 className="text-lg font-bold">Recomendados pra você</h2>
      <div className="no-scrollbar -mx-1 flex gap-3 overflow-x-auto px-1 pb-1">
        {items.map((m) => {
          const title = m.title.english ?? m.title.romaji ?? "Sem título";
          const isOpening = openingId === m.id;
          return (
            <button
              key={m.id}
              onClick={async () => {
                if (openingId !== null) return;
                setOpeningId(m.id);
                try {
                  await openAnime(m, nav);
                } finally {
                  setOpeningId(null);
                }
              }}
              disabled={openingId !== null}
              className="group w-28 shrink-0 rounded-xl text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-75"
              aria-label={`Abrir ${title} no OtakuVerse`}
              title={`Abrir "${title}"`}
            >
              <div className="relative aspect-[2/3] w-full overflow-hidden rounded-xl border border-border/60 bg-card shadow-sm transition-all duration-200 group-hover:-translate-y-1 group-hover:border-fuchsia-500/60 group-hover:shadow-lg">
                <Poster
                  src={m.coverImage?.large ?? m.coverImage?.extraLarge ?? null}
                  alt={title}
                  icon="anime"
                  className="h-full w-full"
                />
                {isOpening ? (
                  <span className="absolute inset-0 flex items-center justify-center bg-black/55 backdrop-blur-[1px]">
                    <Loader2 className="h-5 w-5 animate-spin text-fuchsia-400" />
                  </span>
                ) : null}
              </div>
              <p className="mt-2 line-clamp-2 text-xs font-medium leading-tight group-hover:text-fuchsia-300">
                {title}
              </p>
              {m.seasonYear ? (
                <p className="text-[11px] text-muted-foreground">
                  {m.seasonYear}
                </p>
              ) : null}
            </button>
          );
        })}
      </div>
      <p className="text-[11px] text-muted-foreground">
        Toque em um título para abrir direto no catálogo (ou buscar se ainda não estiver indexado).
      </p>
    </section>
  );
}
