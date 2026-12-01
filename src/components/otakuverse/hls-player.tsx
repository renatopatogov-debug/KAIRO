"use client";

// Player de vídeo HLS (m3u8) / MP4 para as fontes do animesfhd.net e Tomato.
// - Chrome/Firefox: hls.js (MediaSource Extensions), import dinâmico.
// - Safari: HLS nativo via video.src.
// - Fontes ordenadas por preferência; em erro fatal tenta a próxima uma
//   única vez antes de exibir o erro (evita loop).
// - Inclui atalhos de teclado, duplo-toque (±10s), velocidade (1x–2x), PiP,
//   AniSkip OP/ED e contagem automática para o próximo episódio.

import { useEffect, useMemo, useRef, useState } from "react";
import { Loader2, RefreshCw, ServerCog, Wifi } from "lucide-react";
import type { SkipTimes } from "@/lib/aniskip";
import {
  useVideoControls,
  VideoExtraBar,
  VideoOsdOverlay,
} from "./video-enhancements";

export interface PlayerSource {
  label: string;
  provider: string;
  playUrl: string;
  direct: boolean;
}

type PlayStatus = "loading" | "ready" | "error";

interface StatusState {
  key: string;
  value: PlayStatus;
  message?: string;
}

export function HlsPlayer({
  sources,
  initialIndex = 0,
  poster,
  subtitleVttUrl,
  title,
  onProgress,
  onEnded,
  startAt,
  skipTimes,
  nextLabel,
  onNextEpisode,
}: {
  sources: PlayerSource[];
  initialIndex?: number;
  poster?: string | null;
  subtitleVttUrl?: string | null;
  title: string;
  /** Progresso do vídeo (throttle interno de ~5s). Chamado no timeupdate. */
  onProgress?: (position: number, duration: number) => void;
  /** Vídeo terminou (marcar como assistido). */
  onEnded?: () => void;
  /** Segundo para onde pular assim que a duração estiver disponível. */
  startAt?: number;
  /** Tempos de abertura/encerramento (AniSkip). */
  skipTimes?: SkipTimes | null;
  /** Rótulo do próximo episódio (ex.: "EP 5") para botão e autoplay countdown. */
  nextLabel?: string | null;
  /** Callback ao avançar para o próximo episódio (botão ou fim do countdown). */
  onNextEpisode?: () => void;
}) {
  const [sourceState, setSourceState] = useState<{
    sig: string;
    idx: number;
  }>({ sig: "", idx: initialIndex });
  const [nonce, setNonce] = useState(0); // re-tentativas da mesma fonte
  const [status, setStatus] = useState<StatusState>({
    key: "",
    value: "loading",
  });
  const containerRef = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const failedRef = useRef<Set<string>>(new Set());
  const lastSaveRef = useRef(0);
  const seekedForKeyRef = useRef<string>("");
  const resumeTimeRef = useRef<number>(startAt ?? 0);
  const usingHlsJsRef = useRef(false);

  const signature = useMemo(
    () => sources.map((s) => s.playUrl).join("|"),
    [sources],
  );

  const idx =
    sourceState.sig === signature && sourceState.idx < sources.length
      ? sourceState.idx
      : Math.min(initialIndex, Math.max(0, sources.length - 1));

  const setIdx = (nextIdx: number) => {
    const v = videoRef.current;
    if (v && v.currentTime > 1 && Number.isFinite(v.currentTime)) {
      resumeTimeRef.current = v.currentTime;
    }
    setSourceState({ sig: signature, idx: nextIdx });
  };

  const isTomatoOnly =
    sources.length > 0 && sources.every((s) => s.provider === "Tomato");

  const failAndAdvance = (curFailKey: string, curActiveKey: string) => {
    const v = videoRef.current;
    if (v && v.currentTime > 1 && Number.isFinite(v.currentTime)) {
      resumeTimeRef.current = v.currentTime;
    }
    failedRef.current.add(curFailKey);
    const next = sources.findIndex(
      (_, i) => !failedRef.current.has(`${i}|${sources[i].playUrl}`),
    );
    if (next >= 0) {
      setSourceState({ sig: signature, idx: next });
    } else {
      setStatus({
        key: curActiveKey,
        value: "error",
        message: isTomatoOnly
          ? "Todas as qualidades/fontes do Tomato falharam para este episódio."
          : "Todas as fontes deste episódio falharam (os proxies do animesfhd podem estar fora do ar agora).",
      });
    }
  };

  const src = sources[idx];
  const playUrl = src?.playUrl ?? "";
  // Chave de FALHA (sem nonce): usada pelo failover para marcar fontes mortas
  const failKey = `${idx}|${playUrl}`;
  // Chave de MONTAGEM (com nonce): remonta <video> também em re-tentativas
  const activeKey = `${nonce}|${failKey}`;
  const currentStatus: PlayStatus =
    status.key === activeKey ? status.value : "loading";

  const vc = useVideoControls({
    epKey: `${title}|${activeKey}`,
    videoRef,
    containerRef,
    skipTimes,
    onNextEpisode,
  });

  const handleLoadedMetadata = () => {
    const v = videoRef.current;
    vc.syncRateToVideo();
    const targetTime = resumeTimeRef.current || startAt || 0;
    if (v && targetTime > 1 && seekedForKeyRef.current !== activeKey) {
      if (v.duration > 0 && targetTime < v.duration - 5) {
        v.currentTime = targetTime;
      }
      seekedForKeyRef.current = activeKey;
    }
  };

  const handleTimeUpdate = () => {
    const v = videoRef.current;
    if (!v) return;
    if (v.currentTime > 0 && Number.isFinite(v.currentTime)) {
      resumeTimeRef.current = v.currentTime;
    }
    vc.updateSkipForTime(v.currentTime);
    if (!onProgress) return;
    const now = Date.now();
    if (now - lastSaveRef.current < 5000) return;
    lastSaveRef.current = now;
    if (v.duration > 0 && Number.isFinite(v.duration)) {
      onProgress(v.currentTime, v.duration);
    }
  };

  useEffect(() => {
    failedRef.current = new Set();
    resumeTimeRef.current = startAt ?? 0;
    seekedForKeyRef.current = "";
    // Só reinicia ao trocar a lista de fontes (`signature`); `startAt` pode mudar
    // a cada save de progresso sem que o player deva esquecer fontes já falhas.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [signature]);

  useEffect(() => {
    const video = videoRef.current;
    if (!video || !playUrl) return;
    let destroyed = false;
    let hlsInstance: { destroy: () => void } | null = null;
    usingHlsJsRef.current = false;

    // Watchdog: se o vídeo não começou em 12s, trata como falha e pula
    // para a próxima fonte — independente do hls.js sinalizar erro ou não.
    const watchdog = setTimeout(() => {
      if (destroyed) return;
      const started = video.readyState >= 2 || video.currentTime > 0;
      if (started) return;
      failAndAdvance(failKey, activeKey);
    }, 12_000);

    (async () => {
      try {
        const isM3u8 = playUrl.includes(".m3u8") || playUrl.includes("m3u8");
        if (!isM3u8) {
          // Arquivo de vídeo direto (MP4/WebM) — reprodução nativa sem HLS parser
          video.src = playUrl;
          video.play().catch(() => {});
          return;
        }

        const mod = await import("hls.js");
        const HlsCtor = mod.default;
        if (destroyed) return;

        if (HlsCtor.isSupported()) {
          usingHlsJsRef.current = true;
          // Timeouts curtos: fontes proxy do animesfhd costumam falhar com
          // 502 — queremos detectar rápido e pular para a próxima fonte.
          const hls = new HlsCtor({
            enableWorker: true,
            manifestLoadingTimeOut: 10_000,
            manifestLoadingMaxRetry: 1,
            manifestLoadingRetryDelay: 500,
            levelLoadingTimeOut: 10_000,
            levelLoadingMaxRetry: 1,
            fragLoadingTimeOut: 20_000,
            fragLoadingMaxRetry: 2,
          });
          hlsInstance = hls;
          hls.on(HlsCtor.Events.ERROR, (_evt, data) => {
            if (destroyed) return;
            const details = data.details ?? "";
            // Erros de MANIFEST disparam failover imediato — mesmo sem
            // fatal (o hls.js pode passar muito tempo re-tentando um 502
            // antes de declarar fatal, travando o player em "carregando").
            const manifestFail =
              details === "manifestLoadError" ||
              details === "manifestLoadTimeOut" ||
              details === "manifestParsingError" ||
              details === "manifestIncompatibleCodecsError";
            if (!manifestFail && !data.fatal) return;
            failAndAdvance(failKey, activeKey);
          });
          hls.loadSource(playUrl);
          hls.attachMedia(video);
        } else if (video.canPlayType("application/vnd.apple.mpegurl")) {
          video.src = playUrl; // HLS nativo (Safari)
        } else {
          setStatus({
            key: activeKey,
            value: "error",
            message: "Este navegador não suporta reprodução HLS.",
          });
        }
      } catch {
        if (!destroyed) {
          setStatus({
            key: activeKey,
            value: "error",
            message: "Falha ao inicializar o player de vídeo.",
          });
        }
      }
    })();

    return () => {
      destroyed = true;
      usingHlsJsRef.current = false;
      clearTimeout(watchdog);
      hlsInstance?.destroy();
      video.removeAttribute("src");
      video.load();
    };
    // activeKey codifica nonce, idx e playUrl — sincronizado 1:1 com <video key={activeKey}>
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeKey]);

  if (sources.length === 0) {
    return (
      <div className="flex aspect-video w-full items-center justify-center rounded-xl border border-border/60 bg-black text-sm text-muted-foreground">
        Nenhuma fonte de vídeo disponível para este episódio.
      </div>
    );
  }

  return (
    <div className="space-y-2">
      <div
        ref={containerRef}
        onPointerUp={vc.onContainerPointerUp}
        className="relative overflow-hidden rounded-xl border border-border/60 bg-black"
      >
        <video
          ref={videoRef}
          key={activeKey}
          className="aspect-video w-full"
          controls
          autoPlay
          playsInline
          poster={poster ?? undefined}
          aria-label={`Player HLS — ${title}`}
          onTimeUpdate={handleTimeUpdate}
          onEnded={() => {
            onEnded?.();
            vc.triggerEndedAutoNext();
          }}
          onLoadedMetadata={handleLoadedMetadata}
          onPlaying={() => {
            vc.syncRateToVideo();
            setStatus({ key: activeKey, value: "ready" });
          }}
          onError={() => {
            // MP4 direto (Tomato) e HLS nativo (Safari); erros do hls.js vêm no Events.ERROR
            if (usingHlsJsRef.current) return;
            if (status.key === activeKey && status.value === "error") return;
            if (videoRef.current?.getAttribute("src")) {
              failAndAdvance(failKey, activeKey);
            }
          }}
        >
          {subtitleVttUrl ? (
            <track
              kind="subtitles"
              src={subtitleVttUrl}
              srcLang="pt"
              label="Português"
              default
            />
          ) : null}
        </video>

        {currentStatus === "loading" ? (
          <div className="pointer-events-none absolute inset-0 flex items-center justify-center bg-black/40">
            <div className="flex items-center gap-2 rounded-full bg-black/70 px-4 py-2 text-sm text-white">
              <Loader2 className="h-4 w-4 animate-spin" />
              Carregando vídeo...
            </div>
          </div>
        ) : null}

        <VideoOsdOverlay
          feedback={vc.activeFeedback}
          skipAction={vc.skipAction}
          onSkipClick={vc.triggerSkip}
          countdown={vc.countdown}
          nextLabel={nextLabel}
          onNextNow={onNextEpisode}
          onCancelNext={vc.cancelCountdown}
        />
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

      {/* Fontes: troca manual + honestidade sobre direto/proxy */}
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-[11px] font-semibold uppercase tracking-wide text-muted-foreground">
          Fonte:
        </span>
        {sources.map((s, i) => (
          <button
            key={`${i}|${s.playUrl}`}
            onClick={() => {
              if (i !== idx) setIdx(i);
            }}
            className={`flex items-center gap-1.5 rounded-lg border px-2.5 py-1 text-xs font-medium transition-colors ${
              i === idx
                ? "border-sky-500/70 bg-sky-950/50 text-sky-300"
                : "border-border/60 bg-card/60 text-muted-foreground hover:border-sky-500/40 hover:text-sky-300"
            }`}
            aria-label={`Trocar para ${s.label} (${s.provider})`}
          >
            {s.direct ? (
              <Wifi className="h-3 w-3" />
            ) : (
              <ServerCog className="h-3 w-3" />
            )}
            {s.label} · {s.provider}
            {s.direct ? (
              <span className="text-[9px] uppercase text-emerald-400">
                direto
              </span>
            ) : null}
          </button>
        ))}
        {currentStatus === "error" ? (
          <button
            onClick={() => {
              failedRef.current.delete(failKey);
              setStatus({ key: "", value: "loading" });
              setNonce((n) => n + 1); // remonta o <video> e refaz o effect
            }}
            className="ml-auto flex items-center gap-1.5 rounded-lg border border-amber-500/40 bg-amber-950/30 px-2.5 py-1 text-xs font-semibold text-amber-300 hover:bg-amber-950/60"
          >
            <RefreshCw className="h-3 w-3" /> Tentar novamente
          </button>
        ) : null}
      </div>

      {currentStatus === "error" && status.key === activeKey ? (
        <p className="rounded-lg border border-destructive/40 bg-destructive/10 px-3 py-2 text-xs text-destructive">
          {status.message ?? "Falha ao carregar o vídeo."}{" "}
          {isTomatoOnly
            ? "Tente outra qualidade acima, volte ao player principal ou teste a fonte HLS."
            : "Os players proxy do animesfhd (AniStream/AniTube) ficam instáveis às vezes — tente outro episódio ou volte mais tarde."}
        </p>
      ) : null}
    </div>
  );
}
