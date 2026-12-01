"use client";

import { useEffect, useRef, useState } from "react";
import {
  AlertTriangle,
  Loader2,
  Sparkles,
  TvMinimalPlay,
} from "lucide-react";
import { fetchJson } from "./use-async";
import { HlsPlayer } from "./hls-player";
import { normalizeAudio } from "./library";
import {
  epNumFromTitle,
  type SfhdMatchItem,
  zipEpisode,
  zipTitlePtBr,
} from "./anime-detail-helpers";
import {
  useVideoControls,
  VideoExtraBar,
  VideoOsdOverlay,
} from "./video-enhancements";
import type { AniListMedia } from "@/lib/anilist";
import type { AniZipMapping } from "@/lib/anizip";
import type { SkipTimes } from "@/lib/aniskip";
import type { SfhdSourcesResult } from "@/lib/animesfhd";
import type { AnimeCatalogDetail, EpisodeInfo } from "@/lib/otakulogia";
import type { TomatoMatchItem, TomatoStreamResult } from "@/lib/tomato";
import {
  type AudioPref,
  useProgressSaver,
} from "@/lib/local-store";
import { cn } from "@/lib/utils";

export type PlayerMode = "primary" | "tomato" | "sfhd";
export type VideoQuality = "SD" | "HD" | "FHD";

type TomatoFetchResult =
  | { key: string; status: "ready"; data: TomatoStreamResult }
  | { key: string; status: "error"; message: string };

type SfhdFetchResult =
  | { key: string; status: "ready"; data: SfhdSourcesResult; seriesId: string }
  | { key: string; status: "error"; message: string };

export function AnimePlayerPanel({
  anime,
  ep,
  startAt,
  seasonNumber,
  quality,
  mode,
  media,
  anizip,
  audioPref,
  sfhdPick,
  tomatoPick,
  nextLabel,
  onNextEpisode,
  onQualityChange,
  onModeChange,
}: {
  anime: AnimeCatalogDetail["anime"];
  ep: EpisodeInfo;
  startAt: number;
  seasonNumber: number;
  quality: VideoQuality;
  mode: PlayerMode;
  media: AniListMedia | null;
  anizip: AniZipMapping | null;
  audioPref: AudioPref;
  sfhdPick: SfhdMatchItem | null;
  tomatoPick: TomatoMatchItem | null;
  nextLabel?: string | null;
  onNextEpisode?: () => void;
  onQualityChange: (q: VideoQuality, persist?: boolean) => void;
  onModeChange: (m: PlayerMode, persist?: boolean) => void;
}) {
  const primaryContainerRef = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const seekAppliedForKeyRef = useRef<string>("");
  const resumeTimeOnSwitchRef = useRef<number | null>(null);
  const saveProgress = useProgressSaver(5);

  const playingEpNum = epNumFromTitle(ep.title) ?? ep.episodeNumber ?? null;
  const malId = media?.idMal ?? null;
  const streamKey = `${ep.id}:${quality}`;

  const [failedStreamKey, setFailedStreamKey] = useState<string>("");

  /* ----- Skip times (AniSkip) ----- */
  const skipKey =
    malId && playingEpNum ? `${ep.id}:${malId}:${playingEpNum}` : "";
  const lengthMin = zipEpisode(anizip, playingEpNum)?.length ?? null;
  const [skipState, setSkipState] = useState<{
    key: string;
    skip: SkipTimes | null;
  }>({ key: "", skip: null });

  useEffect(() => {
    if (!skipKey) return;
    const controller = new AbortController();
    let alive = true;
    const [, malIdStr, epStr] = skipKey.split(":");
    const lenParam = lengthMin ? `&length=${lengthMin * 60}` : "";
    fetchJson<{ skip: SkipTimes | null }>(
      `/api/skip-times?malId=${malIdStr}&ep=${epStr}${lenParam}`,
      { signal: controller.signal },
    )
      .then((r) => {
        if (alive && !controller.signal.aborted) {
          setSkipState({ key: skipKey, skip: r.skip ?? null });
        }
      })
      .catch(() => {});
    return () => {
      alive = false;
      controller.abort();
    };
  }, [skipKey, lengthMin]);

  const skip = skipState.key === skipKey ? skipState.skip : null;

  /* ----- Fonte Tomato (1080p FHD) ----- */
  const tomatoKey =
    mode === "tomato" && tomatoPick && playingEpNum
      ? `${ep.id}:${tomatoPick.id}:${playingEpNum}:${seasonNumber}:${audioPref}`
      : "";
  const [tomatoRes, setTomatoRes] = useState<TomatoFetchResult | null>(null);

  useEffect(() => {
    if (!tomatoKey || !tomatoPick || !playingEpNum) return;
    const controller = new AbortController();
    let alive = true;
    fetchJson<TomatoStreamResult>(
      `/api/anime/tomato-source?animeId=${tomatoPick.id}&epNumber=${playingEpNum}&seasonNumber=${seasonNumber}&audio=${audioPref || ""}`,
      { signal: controller.signal },
    )
      .then((res) => {
        if (!res?.sources?.length) {
          throw new Error("Sem fontes no Tomato para este episódio");
        }
        if (alive && !controller.signal.aborted) {
          setTomatoRes({ key: tomatoKey, status: "ready", data: res });
        }
      })
      .catch((e) => {
        if (
          !alive ||
          controller.signal.aborted ||
          (e instanceof Error && e.name === "AbortError")
        ) {
          return;
        }
        setTomatoRes({
          key: tomatoKey,
          status: "error",
          message:
            e instanceof Error
              ? e.message
              : "Falha ao resolver stream do Tomato",
        });
      });
    return () => {
      alive = false;
      controller.abort();
    };
  }, [tomatoKey, tomatoPick, playingEpNum, seasonNumber, audioPref]);

  const tomatoStatus = !tomatoKey
    ? { status: "idle" as const }
    : tomatoRes?.key === tomatoKey
      ? tomatoRes
      : { status: "loading" as const };

  /* ----- Fallback HLS (animesfhd) ----- */
  const sfhdKey =
    mode === "sfhd" && sfhdPick && playingEpNum
      ? `${ep.id}:${sfhdPick.seriesId}:${playingEpNum}`
      : "";
  const [sfhdRes, setSfhdRes] = useState<SfhdFetchResult | null>(null);

  useEffect(() => {
    if (!sfhdKey || !sfhdPick || !playingEpNum) return;
    const controller = new AbortController();
    let alive = true;
    (async () => {
      try {
        const det = await fetchJson<{ episodes: { id: string; number: number }[] }>(
          `/api/anime/sfhd-detail?seriesId=${encodeURIComponent(sfhdPick.seriesId)}`,
          { signal: controller.signal },
        );
        const matchEp = det.episodes.find((e) => e.number === playingEpNum);
        if (!matchEp) {
          throw new Error(`Episódio ${playingEpNum} ainda não disponível na fonte HLS`);
        }
        const src = await fetchJson<SfhdSourcesResult>(
          `/api/anime/sfhd-source?episodeId=${encodeURIComponent(matchEp.id)}`,
          { signal: controller.signal },
        );
        if (!src?.sources?.length) throw new Error("Sem fontes HLS agora");
        if (alive && !controller.signal.aborted) {
          setSfhdRes({
            key: sfhdKey,
            status: "ready",
            data: src,
            seriesId: sfhdPick.seriesId,
          });
        }
      } catch (e) {
        if (
          !alive ||
          controller.signal.aborted ||
          (e instanceof Error && e.name === "AbortError")
        ) {
          return;
        }
        setSfhdRes({
          key: sfhdKey,
          status: "error",
          message:
            e instanceof Error ? e.message : "Falha ao resolver HLS",
        });
      }
    })();
    return () => {
      alive = false;
      controller.abort();
    };
  }, [sfhdKey, sfhdPick, playingEpNum]);

  const fallbackStatus = !sfhdKey
    ? { status: "idle" as const }
    : sfhdRes?.key === sfhdKey
      ? sfhdRes
      : { status: "loading" as const };

  const usingHls =
    tomatoStatus.status === "ready" || fallbackStatus.status === "ready";

  const vc = useVideoControls({
    epKey: `ol:${anime.upstreamCid}:${streamKey}`,
    videoRef,
    containerRef: primaryContainerRef,
    skipTimes: skip,
    enabled: !usingHls,
    onNextEpisode,
  });

  /* ----- Progresso local (Otakulogia MP4) ----- */
  const olEntry = {
    key: `ol:${anime.upstreamCid}:${ep.id}`,
    source: "otakulogia" as const,
    title: anime.name,
    posterUrl: media?.coverImage?.extraLarge || anime.posterUrl || null,
    thumbUrl: ep.thumbnailLarge || null,
    cid: anime.upstreamCid,
    episodeId: ep.id,
    episodeNumber: playingEpNum,
    episodeTitle: zipTitlePtBr(anizip, playingEpNum) ?? ep.title ?? null,
    audio:
      normalizeAudio(ep.audioType) === "dub"
        ? ("dublado" as const)
        : ("legendado" as const),
  };

  const onTimeUpdate = () => {
    const v = videoRef.current;
    const t = v?.currentTime ?? 0;
    vc.updateSkipForTime(t);
    if (v && v.duration > 0 && Number.isFinite(v.duration)) {
      saveProgress(olEntry, t, v.duration);
    }
  };

  const onVideoEnded = () => {
    const v = videoRef.current;
    const dur =
      v?.duration && Number.isFinite(v.duration) ? Math.floor(v.duration) : 1;
    saveProgress(olEntry, dur, dur, true);
    vc.triggerEndedAutoNext();
  };

  const urlFor = (targetEp: EpisodeInfo) =>
    quality === "FHD"
      ? targetEp.videoUrlFhd || targetEp.videoUrl
      : quality === "SD"
        ? targetEp.videoUrlSd || targetEp.videoUrl
        : targetEp.videoUrl;

  const primaryUrl = urlFor(ep) || null;
  const primaryFailed =
    failedStreamKey === streamKey || (mode === "primary" && !primaryUrl);

  // Se o episódio não possui URL MP4 primária na Otakulogia, aciona o failover automático.
  useEffect(() => {
    if (mode !== "primary" || primaryUrl) return;
    if (!tomatoPick && !sfhdPick) return;
    const t = setTimeout(() => {
      if (tomatoPick) {
        onModeChange("tomato", false);
      } else if (sfhdPick) {
        onModeChange("sfhd", false);
      }
    }, 0);
    return () => clearTimeout(t);
  }, [mode, primaryUrl, tomatoPick, sfhdPick, onModeChange]);

  return (
    <div className="overflow-hidden rounded-2xl border border-fuchsia-500/30 bg-black shadow-2xl shadow-fuchsia-950/30">
      {tomatoStatus.status === "ready" ? (
        <div className="space-y-2 px-2 pt-2 sm:px-3 sm:pt-3">
          <HlsPlayer
            key={`tomato-stream-${tomatoStatus.data.episodeId}`}
            sources={tomatoStatus.data.sources}
            title={`${anime.name} ep ${tomatoStatus.data.episodeNumber || playingEpNum || ""}`}
            startAt={startAt}
            skipTimes={skip}
            nextLabel={nextLabel}
            onNextEpisode={onNextEpisode}
            poster={
              ep.thumbnailLarge ||
              zipEpisode(anizip, playingEpNum)?.image ||
              null
            }
            onProgress={(p, d) => {
              saveProgress(
                {
                  key: `tomato:${tomatoStatus.data.animeId}:${tomatoStatus.data.episodeId}`,
                  source: "tomato",
                  title: anime.name,
                  posterUrl:
                    media?.coverImage?.extraLarge || anime.posterUrl || null,
                  cid: anime.upstreamCid,
                  episodeId: ep.id,
                  episodeNumber: playingEpNum,
                  episodeTitle:
                    zipTitlePtBr(anizip, playingEpNum) ?? ep.title ?? null,
                  audio: tomatoStatus.data.isDubbed
                    ? ("dublado" as const)
                    : ("legendado" as const),
                },
                p,
                d,
              );
            }}
            onEnded={() => {
              saveProgress(
                {
                  key: `tomato:${tomatoStatus.data.animeId}:${tomatoStatus.data.episodeId}`,
                  source: "tomato",
                  title: anime.name,
                  posterUrl:
                    media?.coverImage?.extraLarge || anime.posterUrl || null,
                  cid: anime.upstreamCid,
                  episodeId: ep.id,
                  episodeNumber: playingEpNum,
                  episodeTitle:
                    zipTitlePtBr(anizip, playingEpNum) ?? ep.title ?? null,
                  audio: tomatoStatus.data.isDubbed
                    ? ("dublado" as const)
                    : ("legendado" as const),
                },
                1,
                1,
                true,
              );
            }}
          />
          <p className="flex items-center gap-1.5 px-1 pb-1 text-[11px] text-rose-400">
            <Sparkles className="h-3.5 w-3.5" />
            Tocando pela fonte Tomato (1080p FHD
            {tomatoStatus.data.isDubbed ? " · dublado" : " · legendado"}).
          </p>
        </div>
      ) : fallbackStatus.status === "ready" ? (
        <div className="space-y-2 px-2 pt-2 sm:px-3 sm:pt-3">
          <HlsPlayer
            key={`sfhd-fb-${fallbackStatus.data.episodeId}`}
            sources={fallbackStatus.data.sources}
            subtitleVttUrl={fallbackStatus.data.subtitleVttUrl}
            title={`${anime.name} ep ${fallbackStatus.data.episodeNumber || playingEpNum || ""}`}
            startAt={startAt}
            skipTimes={skip}
            nextLabel={nextLabel}
            onNextEpisode={onNextEpisode}
            poster={
              ep.thumbnailLarge ||
              zipEpisode(anizip, playingEpNum)?.image ||
              null
            }
            onProgress={(p, d) => {
              if (!sfhdPick) return;
              saveProgress(
                {
                  key: `sfhd:${fallbackStatus.seriesId}:${fallbackStatus.data.episodeId}`,
                  source: "sfhd",
                  title: anime.name,
                  posterUrl:
                    media?.coverImage?.extraLarge || anime.posterUrl || null,
                  cid: anime.upstreamCid,
                  seriesId: fallbackStatus.seriesId,
                  episodeId: ep.id,
                  episodeNumber:
                    fallbackStatus.data.episodeNumber || playingEpNum,
                  episodeTitle:
                    zipTitlePtBr(anizip, playingEpNum) ?? ep.title ?? null,
                  audio:
                    normalizeAudio(sfhdPick.category) === "dub"
                      ? ("dublado" as const)
                      : ("legendado" as const),
                },
                p,
                d,
              );
            }}
            onEnded={() => {
              if (!sfhdPick) return;
              saveProgress(
                {
                  key: `sfhd:${fallbackStatus.seriesId}:${fallbackStatus.data.episodeId}`,
                  source: "sfhd",
                  title: anime.name,
                  posterUrl:
                    media?.coverImage?.extraLarge || anime.posterUrl || null,
                  cid: anime.upstreamCid,
                  seriesId: fallbackStatus.seriesId,
                  episodeId: ep.id,
                  episodeNumber:
                    fallbackStatus.data.episodeNumber || playingEpNum,
                  episodeTitle:
                    zipTitlePtBr(anizip, playingEpNum) ?? ep.title ?? null,
                  audio:
                    normalizeAudio(sfhdPick.category) === "dub"
                      ? ("dublado" as const)
                      : ("legendado" as const),
                },
                1,
                1,
                true,
              );
            }}
          />
          <p className="flex items-center gap-1.5 px-1 pb-1 text-[11px] text-sky-300">
            <TvMinimalPlay className="h-3.5 w-3.5" />
            Tocando pela fonte HLS (animesfhd.net
            {sfhdPick?.category === "dublado" ? " · dublado" : " · legendado"})
            — ativa automaticamente quando o vídeo principal falha.
          </p>
        </div>
      ) : (
        <>
          <div
            ref={primaryContainerRef}
            onPointerUp={vc.onContainerPointerUp}
            className="relative bg-black"
          >
            <video
              key={streamKey}
              ref={videoRef}
              src={primaryUrl ?? undefined}
              controls
              autoPlay
              playsInline
              preload="metadata"
              poster={
                ep.thumbnailLarge ||
                zipEpisode(anizip, playingEpNum)?.image ||
                undefined
              }
              onTimeUpdate={onTimeUpdate}
              onEnded={onVideoEnded}
              onLoadedMetadata={() => {
                const v = videoRef.current;
                vc.syncRateToVideo();
                const targetSeek = resumeTimeOnSwitchRef.current ?? startAt;
                if (
                  v &&
                  seekAppliedForKeyRef.current !== streamKey &&
                  targetSeek > 1 &&
                  v.duration > 0 &&
                  targetSeek < v.duration - 5
                ) {
                  v.currentTime = targetSeek;
                  resumeTimeOnSwitchRef.current = null;
                }
                seekAppliedForKeyRef.current = streamKey;
              }}
              onPlaying={() => vc.syncRateToVideo()}
              onError={() => {
                setFailedStreamKey(streamKey);
                if (tomatoPick) {
                  onModeChange("tomato", false);
                } else if (sfhdPick) {
                  onModeChange("sfhd", false);
                }
              }}
              className="aspect-video w-full bg-black"
            >
              Seu navegador não suporta reprodução de vídeo.
            </video>
            <VideoOsdOverlay
              feedback={vc.activeFeedback}
              skipAction={vc.skipAction}
              onSkipClick={vc.triggerSkip}
              countdown={vc.countdown}
              nextLabel={nextLabel}
              onNextNow={onNextEpisode}
              onCancelNext={vc.cancelCountdown}
            />
            {primaryFailed ? (
              <div className="pointer-events-none absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/90 to-transparent p-3">
                <p className="flex items-center gap-2 text-xs font-semibold text-amber-300">
                  <AlertTriangle className="h-3.5 w-3.5" />
                  Fonte principal falhou
                  {tomatoStatus.status === "loading"
                    ? " — ativando Tomato (1080p)..."
                    : fallbackStatus.status === "loading"
                      ? " — ativando HLS (animesfhd)..."
                      : tomatoPick
                        ? " — Tomato ativado acima"
                        : sfhdPick
                          ? " — HLS ativado acima"
                          : " — sem fontes alternativas casadas"}
                </p>
              </div>
            ) : null}
          </div>
          <VideoExtraBar
            rate={vc.rate}
            onRateChange={vc.applyRate}
            pipSupported={vc.pipSupported}
            pipActive={vc.pipActive}
            onTogglePiP={vc.togglePiP}
            autoNext={vc.autoNext}
            onAutoNextChange={vc.setAutoNext}
            nextLabel={nextLabel}
            onNextEpisode={onNextEpisode}
          />
        </>
      )}
      <div className="flex flex-wrap items-center gap-3 px-4 py-3">
        <p className="min-w-0 flex-1 truncate text-sm font-medium">
          {zipTitlePtBr(anizip, playingEpNum) ??
            ep.title ??
            `Episódio ${ep.episodeNumber ?? ""}`}
        </p>
        {fallbackStatus.status !== "ready" &&
        tomatoStatus.status !== "ready" ? (
          <div className="flex items-center gap-1 rounded-lg bg-secondary p-1">
            {(["SD", "HD", "FHD"] as const).map((q) => {
              const available =
                q === "FHD"
                  ? ep.videoUrlFhd
                  : q === "SD"
                    ? ep.videoUrlSd
                    : ep.videoUrl;
              if (!available) return null;
              return (
                <button
                  key={q}
                  onClick={() => {
                    const v = videoRef.current;
                    if (v && v.currentTime > 1 && Number.isFinite(v.currentTime)) {
                      resumeTimeOnSwitchRef.current = v.currentTime;
                    }
                    onQualityChange(q, true);
                  }}
                  className={cn(
                    "rounded px-2.5 py-1 text-xs font-bold transition-colors",
                    quality === q
                      ? "bg-fuchsia-600 text-white"
                      : "text-muted-foreground hover:text-foreground",
                  )}
                >
                  {q}
                </button>
              );
            })}
          </div>
        ) : primaryUrl ? (
          <button
            onClick={() => onModeChange("primary", true)}
            className="rounded-lg border border-border/70 bg-secondary/70 px-2.5 py-1.5 text-xs font-semibold text-muted-foreground transition-colors hover:bg-secondary hover:text-foreground"
            title="Voltar ao player principal"
          >
            Player principal
          </button>
        ) : null}
        {tomatoPick && tomatoStatus.status !== "ready" ? (
          <button
            onClick={() => onModeChange("tomato", true)}
            disabled={tomatoStatus.status === "loading"}
            className="flex items-center gap-1.5 rounded-lg border border-rose-500/50 bg-rose-950/40 px-2.5 py-1.5 text-xs font-semibold text-rose-300 transition-colors hover:bg-rose-950/70 disabled:opacity-60"
            title="Trocar para a fonte Tomato (1080p FHD)"
          >
            {tomatoStatus.status === "loading" ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <Sparkles className="h-3.5 w-3.5 text-rose-400" />
            )}
            Tomato
          </button>
        ) : null}
        {sfhdPick && fallbackStatus.status !== "ready" ? (
          <button
            onClick={() => onModeChange("sfhd", true)}
            disabled={fallbackStatus.status === "loading"}
            className="flex items-center gap-1.5 rounded-lg border border-sky-500/50 bg-sky-950/40 px-2.5 py-1.5 text-xs font-semibold text-sky-300 transition-colors hover:bg-sky-950/70 disabled:opacity-60"
            title="Trocar para a fonte HLS do animesfhd.net"
          >
            {fallbackStatus.status === "loading" ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <TvMinimalPlay className="h-3.5 w-3.5" />
            )}
            HLS
          </button>
        ) : null}
        {fallbackStatus.status !== "ready" &&
        tomatoStatus.status !== "ready" &&
        ep.videoUrl ? (
          <a
            href={urlFor(ep) ?? "#"}
            target="_blank"
            rel="noreferrer"
            className="text-xs text-muted-foreground underline-offset-2 hover:underline"
          >
            abrir em nova aba
          </a>
        ) : null}
      </div>
      {tomatoStatus.status === "error" ? (
        <p className="mx-4 mb-3 rounded-lg border border-destructive/40 bg-destructive/10 px-3 py-2 text-xs text-destructive">
          Tomato falhou: {tomatoStatus.message}
        </p>
      ) : null}
      {fallbackStatus.status === "error" ? (
        <p className="mx-4 mb-3 rounded-lg border border-destructive/40 bg-destructive/10 px-3 py-2 text-xs text-destructive">
          Fallback HLS falhou: {fallbackStatus.message}
        </p>
      ) : null}
    </div>
  );
}
