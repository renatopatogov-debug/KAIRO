"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  useSyncExternalStore,
} from "react";
import {
  ChevronRight,
  FastForward,
  PictureInPicture2,
  Play,
  RotateCcw,
  RotateCw,
  SkipForward,
  X,
} from "lucide-react";
import type { SkipTimes } from "@/lib/aniskip";
import {
  useAutoNextPref,
  usePlaybackRatePref,
} from "@/lib/local-store";
import { cn } from "@/lib/utils";

export const PLAYBACK_RATES = [1, 1.25, 1.5, 2] as const;

const subscribeNoop = () => () => {};

function usePipSupported(): boolean {
  return useSyncExternalStore(
    subscribeNoop,
    () =>
      typeof document !== "undefined" &&
      Boolean(document.pictureInPictureEnabled),
    () => false,
  );
}

type FeedbackKind = {
  id: number;
  side: "left" | "center" | "right";
  label: string;
};

export interface SkipAction {
  label: string;
  to: number;
}

export function resolveSkipAction(
  skip: SkipTimes | null | undefined,
  currentTime: number,
): SkipAction | null {
  if (!skip) return null;
  if (
    skip.op &&
    currentTime >= skip.op.startTime &&
    currentTime < skip.op.endTime - 2
  ) {
    return { label: "Pular abertura", to: skip.op.endTime };
  }
  if (
    skip.ed &&
    currentTime >= skip.ed.startTime &&
    currentTime < skip.ed.endTime - 2
  ) {
    return { label: "Pular encerramento", to: skip.ed.endTime };
  }
  return null;
}

export function useVideoControls({
  epKey,
  videoRef,
  containerRef,
  skipTimes,
  enabled = true,
  onNextEpisode,
}: {
  epKey: string;
  videoRef: React.RefObject<HTMLVideoElement | null>;
  containerRef: React.RefObject<HTMLDivElement | null>;
  skipTimes?: SkipTimes | null;
  enabled?: boolean;
  onNextEpisode?: () => void;
}) {
  const [rate, setRate] = usePlaybackRatePref();
  const [autoNext, setAutoNext] = useAutoNextPref();
  const [feedback, setFeedback] = useState<{
    epKey: string;
    item: FeedbackKind;
  } | null>(null);
  const [countdownState, setCountdownState] = useState<{
    epKey: string;
    sec: number | null;
  }>({ epKey: "", sec: null });
  const [pipState, setPipState] = useState<{ epKey: string; active: boolean }>({
    epKey: "",
    active: false,
  });
  const [skipState, setSkipState] = useState<{
    epKey: string;
    action: SkipAction | null;
  }>({ epKey: "", action: null });

  const feedbackTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const lastTapRef = useRef<{ time: number; side: "left" | "right" } | null>(
    null,
  );
  const countdownTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const epKeyRef = useRef(epKey);

  useEffect(() => {
    epKeyRef.current = epKey;
    return () => {
      if (feedbackTimerRef.current) {
        clearTimeout(feedbackTimerRef.current);
        feedbackTimerRef.current = null;
      }
      if (countdownTimerRef.current) {
        clearTimeout(countdownTimerRef.current);
        countdownTimerRef.current = null;
      }
    };
  }, [epKey]);

  const showFeedback = useCallback(
    (side: "left" | "center" | "right", label: string) => {
      const targetKey = epKeyRef.current;
      if (feedbackTimerRef.current) clearTimeout(feedbackTimerRef.current);
      setFeedback({
        epKey: targetKey,
        item: { id: Date.now(), side, label },
      });
      feedbackTimerRef.current = setTimeout(() => {
        setFeedback((prev) => (prev?.epKey === targetKey ? null : prev));
      }, 650);
    },
    [],
  );

  const updateSkipForTime = useCallback(
    (currentTime: number) => {
      const next = resolveSkipAction(skipTimes, currentTime);
      setSkipState((prev) => {
        if (
          prev.epKey === epKey &&
          prev.action?.label === next?.label &&
          prev.action?.to === next?.to
        ) {
          return prev;
        }
        return { epKey, action: next };
      });
    },
    [skipTimes, epKey],
  );

  const skipAction = skipState.epKey === epKey ? skipState.action : null;

  const triggerSkip = useCallback((): boolean => {
    if (!skipAction) return false;
    const v = videoRef.current;
    if (v) v.currentTime = skipAction.to;
    setSkipState({ epKey: epKeyRef.current, action: null });
    showFeedback("center", skipAction.label);
    return true;
  }, [skipAction, videoRef, showFeedback]);

  const seekBy = useCallback(
    (delta: number) => {
      const v = videoRef.current;
      if (!v) return;
      const dur =
        Number.isFinite(v.duration) && v.duration > 0 ? v.duration : Infinity;
      const next = Math.max(0, Math.min(dur, (v.currentTime || 0) + delta));
      v.currentTime = next;
      showFeedback(
        delta < 0 ? "left" : "right",
        delta < 0 ? `${delta}s` : `+${delta}s`,
      );
    },
    [videoRef, showFeedback],
  );

  const applyRate = useCallback(
    (nextRate: number) => {
      setRate(nextRate);
      const v = videoRef.current;
      if (v) v.playbackRate = nextRate;
      showFeedback("center", `${nextRate}x`);
    },
    [setRate, videoRef, showFeedback],
  );

  const syncRateToVideo = useCallback(() => {
    const v = videoRef.current;
    if (v && v.playbackRate !== rate) {
      v.playbackRate = rate;
    }
  }, [videoRef, rate]);

  useEffect(() => {
    if (enabled) syncRateToVideo();
  }, [enabled, syncRateToVideo]);

  const togglePiP = useCallback(async () => {
    const v = videoRef.current;
    if (!v || typeof document === "undefined") return;
    try {
      if (document.pictureInPictureElement) {
        await document.exitPictureInPicture();
        setPipState({ epKey: epKeyRef.current, active: false });
      } else if (
        document.pictureInPictureEnabled &&
        typeof v.requestPictureInPicture === "function"
      ) {
        await v.requestPictureInPicture();
        setPipState({ epKey: epKeyRef.current, active: true });
      }
    } catch {
      // ignora restrição de gesto/browser
    }
  }, [videoRef]);

  useEffect(() => {
    if (!enabled) return;
    const v = videoRef.current;
    if (!v) return;
    const onEnter = () =>
      setPipState({ epKey: epKeyRef.current, active: true });
    const onLeave = () =>
      setPipState({ epKey: epKeyRef.current, active: false });
    v.addEventListener("enterpictureinpicture", onEnter);
    v.addEventListener("leavepictureinpicture", onLeave);
    return () => {
      v.removeEventListener("enterpictureinpicture", onEnter);
      v.removeEventListener("leavepictureinpicture", onLeave);
    };
  }, [enabled, videoRef, epKey]);

  const toggleFullscreen = useCallback(async () => {
    if (typeof document === "undefined") return;
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen();
        return;
      }
      const target = containerRef.current ?? videoRef.current;
      if (target && typeof target.requestFullscreen === "function") {
        await target.requestFullscreen();
      }
    } catch {
      // ignora restrição
    }
  }, [containerRef, videoRef]);

  // Atalhos globais de teclado no player
  useEffect(() => {
    if (!enabled) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      const t = e.target as HTMLElement | null;
      if (
        t &&
        (t.tagName === "INPUT" ||
          t.tagName === "TEXTAREA" ||
          t.tagName === "SELECT" ||
          t.isContentEditable)
      ) {
        return;
      }
      const v = videoRef.current;
      if (!v) return;
      const k = e.key.toLowerCase();
      if (k === " " || k === "k") {
        if (k === " " && t && (t.tagName === "BUTTON" || t.tagName === "A")) {
          return;
        }
        e.preventDefault();
        if (v.paused) {
          v.play().catch(() => {});
          showFeedback("center", "Play");
        } else {
          v.pause();
          showFeedback("center", "Pausa");
        }
      } else if (k === "f") {
        e.preventDefault();
        void toggleFullscreen();
      } else if (k === "m") {
        e.preventDefault();
        v.muted = !v.muted;
        showFeedback("center", v.muted ? "Mudo" : "Som ativo");
      } else if (e.key === "ArrowRight" || k === "l") {
        e.preventDefault();
        seekBy(10);
      } else if (e.key === "ArrowLeft" || k === "j") {
        e.preventDefault();
        seekBy(-10);
      } else if (k === "s") {
        if (triggerSkip()) {
          e.preventDefault();
        }
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [enabled, videoRef, seekBy, showFeedback, toggleFullscreen, triggerSkip]);

  // Duplo-toque lateral (±10s) no celular/tablet
  const onContainerPointerUp = useCallback(
    (e: React.PointerEvent<HTMLDivElement>) => {
      if (!enabled || e.pointerType !== "touch") return;
      const el = containerRef.current;
      if (!el) return;
      const rect = el.getBoundingClientRect();
      if (rect.width <= 0 || rect.height <= 0) return;
      const relY = e.clientY - rect.top;
      if (relY > rect.height - 56) return;
      const relX = (e.clientX - rect.left) / rect.width;
      if (relX > 0.35 && relX < 0.65) return;
      const side: "left" | "right" = relX <= 0.35 ? "left" : "right";
      const now = Date.now();
      const prev = lastTapRef.current;
      if (prev && prev.side === side && now - prev.time < 300) {
        lastTapRef.current = null;
        seekBy(side === "left" ? -10 : 10);
      } else {
        lastTapRef.current = { time: now, side };
      }
    },
    [enabled, containerRef, seekBy],
  );

  // Contagem regressiva automática (5s) ao terminar episódio
  const countdown = countdownState.epKey === epKey ? countdownState.sec : null;

  const cancelCountdown = useCallback(() => {
    if (countdownTimerRef.current) {
      clearTimeout(countdownTimerRef.current);
      countdownTimerRef.current = null;
    }
    setCountdownState({ epKey: epKeyRef.current, sec: null });
  }, []);

  const triggerEndedAutoNext = useCallback(() => {
    if (!enabled || !onNextEpisode || !autoNext) return;
    const keyAtStart = epKeyRef.current;
    if (countdownTimerRef.current) clearTimeout(countdownTimerRef.current);
    let remaining = 5;
    setCountdownState({ epKey: keyAtStart, sec: remaining });
    const tick = () => {
      if (epKeyRef.current !== keyAtStart) return;
      remaining -= 1;
      if (remaining <= 0) {
        countdownTimerRef.current = null;
        setCountdownState({ epKey: keyAtStart, sec: null });
        onNextEpisode();
        return;
      }
      setCountdownState({ epKey: keyAtStart, sec: remaining });
      countdownTimerRef.current = setTimeout(tick, 1000);
    };
    countdownTimerRef.current = setTimeout(tick, 1000);
  }, [enabled, onNextEpisode, autoNext]);

  const activeFeedback =
    feedback && feedback.epKey === epKey ? feedback.item : null;
  const pipActive = pipState.epKey === epKey && pipState.active;
  const pipSupported = usePipSupported();

  return {
    rate,
    applyRate,
    syncRateToVideo,
    autoNext,
    setAutoNext,
    activeFeedback,
    countdown,
    cancelCountdown,
    triggerEndedAutoNext,
    onContainerPointerUp,
    togglePiP,
    pipActive,
    pipSupported,
    skipAction,
    updateSkipForTime,
    triggerSkip,
  };
}

export function VideoOsdOverlay({
  feedback,
  skipAction,
  onSkipClick,
  countdown,
  nextLabel,
  onNextNow,
  onCancelNext,
}: {
  feedback: FeedbackKind | null;
  skipAction?: SkipAction | null;
  onSkipClick?: () => void;
  countdown: number | null;
  nextLabel?: string | null;
  onNextNow?: () => void;
  onCancelNext?: () => void;
}) {
  return (
    <>
      {feedback ? (
        <div
          key={feedback.id}
          className={cn(
            "pointer-events-none absolute top-1/2 z-20 -translate-y-1/2 rounded-full bg-black/75 px-3.5 py-2 text-xs font-bold text-white shadow-xl backdrop-blur",
            feedback.side === "left"
              ? "left-5 flex items-center gap-1.5"
              : feedback.side === "right"
                ? "right-5 flex items-center gap-1.5"
                : "left-1/2 -translate-x-1/2",
          )}
        >
          {feedback.side === "left" ? (
            <RotateCcw className="h-3.5 w-3.5" />
          ) : null}
          <span>{feedback.label}</span>
          {feedback.side === "right" ? (
            <RotateCw className="h-3.5 w-3.5" />
          ) : null}
        </div>
      ) : null}

      {skipAction && onSkipClick ? (
        <button
          type="button"
          onClick={onSkipClick}
          className="absolute bottom-16 right-4 z-20 inline-flex items-center gap-1.5 rounded-lg border border-white/25 bg-black/85 px-4 py-2 text-sm font-semibold text-white backdrop-blur transition-colors hover:bg-fuchsia-600/90 md:bottom-20"
          title="Pular (atalho S)"
        >
          {skipAction.label}
          <span className="rounded bg-white/15 px-1 text-[10px] font-bold">
            S
          </span>
          <SkipForward className="h-4 w-4" />
        </button>
      ) : null}

      {countdown != null && onNextNow ? (
        <div className="absolute bottom-14 right-3 z-30 flex items-center gap-2.5 rounded-xl border border-white/20 bg-black/85 px-3.5 py-2.5 text-white shadow-2xl backdrop-blur-md sm:bottom-16 sm:right-4">
          <div className="min-w-0">
            <p className="text-[11px] font-medium text-zinc-300">
              {nextLabel ? `Próximo: ${nextLabel}` : "Próximo episódio"}
            </p>
            <p className="text-xs font-bold text-fuchsia-300">
              Iniciando em {countdown}s…
            </p>
          </div>
          <button
            type="button"
            onClick={() => {
              onCancelNext?.();
              onNextNow();
            }}
            className="inline-flex items-center gap-1 rounded-lg bg-fuchsia-600 px-3 py-1.5 text-xs font-bold text-white transition-colors hover:bg-fuchsia-500"
          >
            <Play className="h-3 w-3" fill="currentColor" /> Ir agora
          </button>
          <button
            type="button"
            onClick={onCancelNext}
            className="rounded-lg border border-white/20 p-1.5 text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            aria-label="Cancelar próximo episódio automático"
            title="Cancelar"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      ) : null}
    </>
  );
}

export function VideoExtraBar({
  rate,
  onRateChange,
  pipSupported,
  pipActive,
  onTogglePiP,
  autoNext,
  onAutoNextChange,
  nextLabel,
  onNextEpisode,
}: {
  rate: number;
  onRateChange: (r: number) => void;
  pipSupported: boolean;
  pipActive: boolean;
  onTogglePiP: () => void;
  autoNext: boolean;
  onAutoNextChange: (v: boolean) => void;
  nextLabel?: string | null;
  onNextEpisode?: () => void;
}) {
  return (
    <div className="flex flex-wrap items-center gap-2 border-t border-border/40 bg-zinc-950/60 px-3 py-2 text-xs">
      <div
        className="flex items-center gap-1 rounded-lg bg-secondary/70 p-0.5"
        role="group"
        aria-label="Velocidade de reprodução"
      >
        <FastForward
          className="ml-1.5 h-3 w-3 text-muted-foreground"
          aria-hidden
        />
        {PLAYBACK_RATES.map((r) => (
          <button
            key={r}
            type="button"
            onClick={() => onRateChange(r)}
            aria-pressed={rate === r}
            className={cn(
              "rounded-md px-2 py-0.5 text-[11px] font-bold transition-colors",
              rate === r
                ? "bg-fuchsia-600 text-white"
                : "text-muted-foreground hover:text-foreground",
            )}
          >
            {r}x
          </button>
        ))}
      </div>

      {pipSupported ? (
        <button
          type="button"
          onClick={onTogglePiP}
          aria-pressed={pipActive}
          className={cn(
            "inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-[11px] font-semibold transition-colors",
            pipActive
              ? "border-fuchsia-500/60 bg-fuchsia-950/40 text-fuchsia-300"
              : "border-border/70 bg-card/60 text-muted-foreground hover:text-foreground",
          )}
          title="Picture-in-Picture"
        >
          <PictureInPicture2 className="h-3.5 w-3.5" />
          PiP
        </button>
      ) : null}

      <span className="hidden text-[10px] text-muted-foreground/80 lg:inline">
        Atalhos: Espaço/K · J/L ou ←/→ (±10s) · F (tela cheia) · M (mudo)
      </span>

      {onNextEpisode ? (
        <div className="ml-auto flex items-center gap-1.5">
          <button
            type="button"
            onClick={() => onAutoNextChange(!autoNext)}
            aria-pressed={autoNext}
            className={cn(
              "rounded-lg border px-2 py-1 text-[11px] font-semibold transition-colors",
              autoNext
                ? "border-emerald-500/50 bg-emerald-950/40 text-emerald-300"
                : "border-border/70 bg-card/60 text-muted-foreground hover:text-foreground",
            )}
            title="Iniciar próximo episódio automaticamente após 5 segundos"
          >
            Auto-próx: {autoNext ? "ON" : "OFF"}
          </button>
          <button
            type="button"
            onClick={onNextEpisode}
            className="inline-flex items-center gap-1 rounded-lg bg-gradient-to-r from-fuchsia-600 to-violet-600 px-3 py-1 text-[11px] font-bold text-white shadow transition-transform hover:scale-[1.02]"
          >
            {nextLabel ? `Próximo (${nextLabel})` : "Próximo EP"}
            <ChevronRight className="h-3.5 w-3.5" />
          </button>
        </div>
      ) : null}
    </div>
  );
}
