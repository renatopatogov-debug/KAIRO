"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  Camera,
  Check,
  CheckCircle2,
  Copy,
  Loader2,
  QrCode,
  RefreshCw,
  Send,
  Smartphone,
  CircleStop,
} from "lucide-react";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import {
  exportLibraryBackup,
  importLibraryBackup,
} from "@/lib/local-store";
import { cn } from "@/lib/utils";

const SHORT_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function randomHex(bytesLen: number): string {
  const arr = crypto.getRandomValues(new Uint8Array(bytesLen));
  return Array.from(arr, (b) => b.toString(16).padStart(2, "0")).join("");
}

function randomSecret(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  let bin = "";
  bytes.forEach((b) => {
    bin += String.fromCharCode(b);
  });
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function randomShortCode(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(6));
  return Array.from(bytes, (b) => SHORT_CHARS[b % SHORT_CHARS.length]).join("");
}

function formatCode(c: string): string {
  return c.length === 6 ? `${c.slice(0, 3)}-${c.slice(3)}` : c;
}

async function deriveAesKey(secret: string): Promise<CryptoKey | null> {
  if (!secret || !crypto?.subtle) return null;
  const hash = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(`p2p-share-v2:${secret}`),
  );
  return crypto.subtle.importKey(
    "raw",
    hash,
    { name: "AES-GCM" },
    false,
    ["encrypt", "decrypt"],
  );
}

async function encryptPayload(
  secret: string,
  obj: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const key = await deriveAesKey(secret);
  if (!key) return obj;
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const plain = new TextEncoder().encode(JSON.stringify(obj));
  const cipher = new Uint8Array(
    await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, plain),
  );
  const toB64 = (arr: Uint8Array) => {
    let s = "";
    arr.forEach((b) => {
      s += String.fromCharCode(b);
    });
    return btoa(s);
  };
  return { _e2e: 1, iv: toB64(iv), ct: toB64(cipher) };
}

async function decryptPayload(
  secret: string,
  payload: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  if (payload._e2e !== 1) return payload;
  const key = await deriveAesKey(secret);
  if (!key) throw new Error("WebCrypto indisponível neste navegador.");
  const fromB64 = (b64: string) =>
    Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
  const buf = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: fromB64(String(payload.iv ?? "")) },
    key,
    fromB64(String(payload.ct ?? "")),
  );
  return JSON.parse(new TextDecoder().decode(buf)) as Record<string, unknown>;
}

function loadScriptOnce(srcs: string[], check: () => boolean): Promise<boolean> {
  if (check()) return Promise.resolve(true);
  return new Promise((resolve) => {
    let idx = 0;
    const tryNext = () => {
      if (check()) {
        resolve(true);
        return;
      }
      if (idx >= srcs.length) {
        resolve(false);
        return;
      }
      const s = document.createElement("script");
      s.src = srcs[idx++];
      s.async = true;
      s.onload = () => resolve(check());
      s.onerror = tryNext;
      document.head.appendChild(s);
    };
    tryNext();
  });
}

function parseSyncInput(
  raw: string,
): { kind: "room"; roomId: string; secret: string } | { kind: "code"; code: string } | null {
  const txt = raw.trim();
  if (!txt) return null;
  if (txt.includes("sync=")) {
    try {
      const url = new URL(txt, window.location.origin);
      const param = url.searchParams.get("sync");
      if (param) return parseSyncInput(param);
    } catch {
      const m = txt.match(/[?&]sync=([^&#\s]+)/i);
      if (m) return parseSyncInput(decodeURIComponent(m[1]));
    }
  }
  const mToken = txt.match(/^([a-zA-Z0-9_-]{6,48})\.([A-Za-z0-9_-]{16,64})$/);
  if (mToken) {
    return { kind: "room", roomId: mToken[1], secret: mToken[2] };
  }
  const cleanCode = txt.toUpperCase().replace(/[^A-Z0-9]/g, "");
  if (/^[A-Z0-9]{6}$/.test(cleanCode)) {
    return { kind: "code", code: cleanCode };
  }
  return null;
}

type SyncPhase =
  | { state: "idle" }
  | {
      state: "waiting-peer";
      code: string;
      shareUrl: string;
    }
  | { state: "connecting"; label: string }
  | { state: "done"; message: string }
  | { state: "error"; message: string };

export function LibrarySyncDialog({
  open,
  onOpenChange,
  initialSyncToken,
}: {
  open: boolean;
  onOpenChange: (o: boolean) => void;
  initialSyncToken?: string | null;
}) {
  const [tab, setTab] = useState<"send" | "receive">(
    initialSyncToken ? "receive" : "send",
  );
  const [mergeMode, setMergeMode] = useState<"merge" | "replace">("merge");
  const [manualInput, setManualInput] = useState(initialSyncToken ?? "");
  const [phase, setPhase] = useState<SyncPhase>({ state: "idle" });
  const [copiedCode, setCopiedCode] = useState(false);
  const [copiedLink, setCopiedLink] = useState(false);
  const [scanningQr, setScanningQr] = useState(false);

  const qrBoxRef = useRef<HTMLDivElement>(null);
  const qrVideoRef = useRef<HTMLVideoElement>(null);
  const qrCanvasRef = useRef<HTMLCanvasElement>(null);
  const scanTimerRef = useRef<number | null>(null);
  const scanStreamRef = useRef<MediaStream | null>(null);

  const activeSessionRef = useRef<{
    cleanup: () => void;
  } | null>(null);

  const stopQrCamera = useCallback(() => {
    if (scanTimerRef.current !== null) {
      cancelAnimationFrame(scanTimerRef.current);
      scanTimerRef.current = null;
    }
    if (scanStreamRef.current) {
      scanStreamRef.current.getTracks().forEach((t) => t.stop());
      scanStreamRef.current = null;
    }
    if (qrVideoRef.current) {
      qrVideoRef.current.srcObject = null;
    }
    setScanningQr(false);
  }, []);

  const stopSession = useCallback(() => {
    activeSessionRef.current?.cleanup();
    activeSessionRef.current = null;
    stopQrCamera();
  }, [stopQrCamera]);

  useEffect(() => {
    if (!open) {
      stopSession();
    }
    return () => {
      stopSession();
    };
  }, [open, stopSession]);

  const handleDialogOpenChange = (nextOpen: boolean) => {
    if (!nextOpen) {
      stopSession();
      setPhase({ state: "idle" });
    }
    onOpenChange(nextOpen);
  };

  const fetchIceServers = async (): Promise<RTCIceServer[]> => {
    try {
      const r = await fetch("/api/ghostchat/ice", { cache: "no-store" });
      const json = (await r.json()) as { iceServers?: RTCIceServer[] };
      if (json.iceServers?.length) return json.iceServers;
    } catch {
      /* fallback STUN padrão */
    }
    return [{ urls: "stun:stun.l.google.com:19302" }];
  };

  const startSender = useCallback(async () => {
    stopSession();
    const roomId = `lib_${randomHex(8)}`;
    const secret = randomSecret();
    const code = randomShortCode();
    const clientId = `cli_${randomHex(6)}`;
    const target = `${roomId}.${secret}`;
    const shareUrl = `${window.location.origin}/?v=favorites&sync=${encodeURIComponent(target)}`;

    let closed = false;
    let pc: RTCPeerConnection | null = null;
    let pollId: ReturnType<typeof setInterval> | null = null;
    const seenIds = new Set<string>();
    const pendingIce: RTCIceCandidateInit[] = [];
    let signalQueue = Promise.resolve();

    const cleanup = () => {
      closed = true;
      if (pollId) clearInterval(pollId);
      pc?.close();
      fetch("/api/p2p/signal", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ action: "cleanup", room: roomId, code }),
      }).catch(() => {});
    };
    activeSessionRef.current = { cleanup };

    try {
      setPhase({ state: "waiting-peer", code, shareUrl });
      const regRes = await fetch("/api/p2p/signal", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ action: "register_code", code, target }),
      });
      if (!regRes.ok) throw new Error("Falha ao registrar sala temporária.");
      if (closed) return;

      const iceServers = await fetchIceServers();
      if (closed) return;

      const sendSignal = async (obj: Record<string, unknown>) => {
        const encrypted = await encryptPayload(secret, obj);
        await fetch("/api/p2p/signal", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            action: "send",
            room: roomId,
            senderId: clientId,
            payload: encrypted,
          }),
        });
      };

      const startPeerOffer = async () => {
        if (closed || pc) return;
        setPhase({ state: "connecting", label: "Estabelecendo túnel WebRTC criptografado..." });
        pc = new RTCPeerConnection({ iceServers, iceCandidatePoolSize: 4 });
        const dc = pc.createDataChannel("otv-sync", { ordered: true });

        dc.onopen = () => {
          if (closed) return;
          setPhase({ state: "connecting", label: "Enviando favoritos e histórico..." });
          const payload = exportLibraryBackup();
          dc.send(JSON.stringify(payload));
        };

        dc.onmessage = (ev) => {
          try {
            const msg = JSON.parse(String(ev.data)) as {
              type?: string;
              favsImported?: number;
              historyImported?: number;
            };
            if (msg.type === "ack") {
              setPhase({
                state: "done",
                message: `Biblioteca enviada com sucesso! (${msg.favsImported ?? 0} favoritos · ${msg.historyImported ?? 0} históricos)`,
              });
              setTimeout(cleanup, 300);
            }
          } catch {
            /* ignora */
          }
        };

        pc.onicecandidate = (e) => {
          if (e.candidate && !closed) {
            void sendSignal({
              type: "ice",
              candidate: e.candidate.toJSON(),
            });
          }
        };

        pc.onconnectionstatechange = () => {
          if (!pc || closed) return;
          if (pc.connectionState === "failed") {
            setPhase({
              state: "error",
              message: "Conexão direta falhou (NAT restritivo). Tente novamente.",
            });
            cleanup();
          }
        };

        const offer = await pc.createOffer();
        await pc.setLocalDescription(offer);
        await sendSignal({ type: "offer", sdp: pc.localDescription?.sdp });
      };

      const handleSignal = (raw: Record<string, unknown>) => {
        signalQueue = signalQueue.then(async () => {
          if (closed) return;
          const sigId = typeof raw._sigId === "string" ? raw._sigId : "";
          if (sigId && seenIds.has(sigId)) return;
          if (sigId) seenIds.add(sigId);

          const msg = await decryptPayload(secret, raw);
          if (msg.type === "hello") {
            await startPeerOffer();
          } else if (msg.type === "answer" && pc && typeof msg.sdp === "string") {
            await pc.setRemoteDescription({ type: "answer", sdp: msg.sdp });
            for (const c of pendingIce.splice(0)) {
              await pc.addIceCandidate(c).catch(() => {});
            }
          } else if (msg.type === "ice" && msg.candidate) {
            const cand = msg.candidate as RTCIceCandidateInit;
            if (pc?.remoteDescription) {
              await pc.addIceCandidate(cand).catch(() => {});
            } else {
              pendingIce.push(cand);
            }
          }
        });
      };

      pollId = setInterval(async () => {
        if (closed) return;
        try {
          const r = await fetch(
            `/api/p2p/signal?room=${encodeURIComponent(roomId)}&clientId=${encodeURIComponent(clientId)}`,
            { cache: "no-store" },
          );
          if (!r.ok) return;
          const json = (await r.json()) as {
            messages?: Record<string, unknown>[];
          };
          for (const m of json.messages ?? []) {
            handleSignal(m);
          }
        } catch {
          /* retry no próximo ciclo */
        }
      }, 850);
    } catch (e) {
      if (!closed) {
        setPhase({
          state: "error",
          message: e instanceof Error ? e.message : "Falha ao iniciar sincronização.",
        });
        cleanup();
      }
    }
  }, [stopSession]);

  const startReceiver = useCallback(
    async (rawInput: string) => {
      stopSession();
      const parsed = parseSyncInput(rawInput);
      if (!parsed) {
        setPhase({
          state: "error",
          message: "Código ou link inválido. Use os 6 dígitos ou escaneie o QR Code.",
        });
        return;
      }

      let closed = false;
      let pc: RTCPeerConnection | null = null;
      let pollId: ReturnType<typeof setInterval> | null = null;
      let resolvedRoomId = "";
      let resolvedCode: string | undefined;

      const cleanup = () => {
        closed = true;
        if (pollId) clearInterval(pollId);
        pc?.close();
        if (resolvedRoomId) {
          fetch("/api/p2p/signal", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              action: "cleanup",
              room: resolvedRoomId,
              code: resolvedCode,
            }),
          }).catch(() => {});
        }
      };
      activeSessionRef.current = { cleanup };

      try {
        setPhase({ state: "connecting", label: "Localizando sala segura..." });
        let roomId = "";
        let secret = "";
        if (parsed.kind === "code") {
          resolvedCode = parsed.code;
          const r = await fetch(
            `/api/p2p/signal?code=${encodeURIComponent(parsed.code)}`,
            { cache: "no-store" },
          );
          if (!r.ok) throw new Error("Código expirado ou não encontrado.");
          const json = (await r.json()) as { target?: string };
          const targetParsed = json.target ? parseSyncInput(json.target) : null;
          if (!targetParsed || targetParsed.kind !== "room") {
            throw new Error("Alvo do código inválido.");
          }
          roomId = targetParsed.roomId;
          secret = targetParsed.secret;
        } else {
          roomId = parsed.roomId;
          secret = parsed.secret;
        }
        resolvedRoomId = roomId;
        if (closed) return;

        const clientId = `cli_${randomHex(6)}`;
        const iceServers = await fetchIceServers();
        if (closed) return;

        pc = new RTCPeerConnection({ iceServers, iceCandidatePoolSize: 4 });
        const seenIds = new Set<string>();
        const pendingIce: RTCIceCandidateInit[] = [];
        let signalQueue = Promise.resolve();

        const sendSignal = async (obj: Record<string, unknown>) => {
          const encrypted = await encryptPayload(secret, obj);
          await fetch("/api/p2p/signal", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              action: "send",
              room: roomId,
              senderId: clientId,
              payload: encrypted,
            }),
          });
        };

        pc.ondatachannel = (ev) => {
          const dc = ev.channel;
          dc.onmessage = (msgEv) => {
            try {
              const payload = JSON.parse(String(msgEv.data)) as unknown;
              const stats = importLibraryBackup(payload, mergeMode);
              dc.send(JSON.stringify({ type: "ack", ...stats }));
              setPhase({
                state: "done",
                message: `Biblioteca sincronizada! (${stats.favsImported} favoritos · ${stats.historyImported} itens no histórico)`,
              });
              setTimeout(cleanup, 400);
            } catch (err) {
              setPhase({
                state: "error",
                message:
                  err instanceof Error
                    ? err.message
                    : "Falha ao importar biblioteca recebida.",
              });
              cleanup();
            }
          };
        };

        pc.onicecandidate = (e) => {
          if (e.candidate && !closed) {
            void sendSignal({
              type: "ice",
              candidate: e.candidate.toJSON(),
            });
          }
        };

        pc.onconnectionstatechange = () => {
          if (!pc || closed) return;
          if (pc.connectionState === "failed") {
            setPhase({
              state: "error",
              message: "Conexão direta falhou. Tente aproximar os aparelhos ou usar JSON.",
            });
            cleanup();
          }
        };

        const handleSignal = (raw: Record<string, unknown>) => {
          signalQueue = signalQueue.then(async () => {
            if (closed || !pc) return;
            const sigId = typeof raw._sigId === "string" ? raw._sigId : "";
            if (sigId && seenIds.has(sigId)) return;
            if (sigId) seenIds.add(sigId);

            const msg = await decryptPayload(secret, raw);
            if (msg.type === "offer" && typeof msg.sdp === "string") {
              setPhase({
                state: "connecting",
                label: "Recebendo biblioteca via WebRTC...",
              });
              await pc.setRemoteDescription({ type: "offer", sdp: msg.sdp });
              for (const c of pendingIce.splice(0)) {
                await pc.addIceCandidate(c).catch(() => {});
              }
              const answer = await pc.createAnswer();
              await pc.setLocalDescription(answer);
              await sendSignal({ type: "answer", sdp: pc.localDescription?.sdp });
            } else if (msg.type === "ice" && msg.candidate) {
              const cand = msg.candidate as RTCIceCandidateInit;
              if (pc.remoteDescription) {
                await pc.addIceCandidate(cand).catch(() => {});
              } else {
                pendingIce.push(cand);
              }
            }
          });
        };

        setPhase({ state: "connecting", label: "Conectando ao dispositivo de origem..." });
        await sendSignal({ type: "hello" });

        pollId = setInterval(async () => {
          if (closed) return;
          try {
            const r = await fetch(
              `/api/p2p/signal?room=${encodeURIComponent(roomId)}&clientId=${encodeURIComponent(clientId)}`,
              { cache: "no-store" },
            );
            if (!r.ok) return;
            const json = (await r.json()) as {
              messages?: Record<string, unknown>[];
            };
            for (const m of json.messages ?? []) {
              handleSignal(m);
            }
          } catch {
            /* retry */
          }
        }, 850);
      } catch (e) {
        if (!closed) {
          setPhase({
            state: "error",
            message: e instanceof Error ? e.message : "Erro ao conectar.",
          });
          cleanup();
        }
      }
    },
    [mergeMode, stopSession],
  );

  // Renderiza o QR Code no container sempre que shareUrl estiver ativo
  const qrShareUrl = phase.state === "waiting-peer" ? phase.shareUrl : "";
  useEffect(() => {
    if (!qrShareUrl || !qrBoxRef.current) return;
    let alive = true;
    const box = qrBoxRef.current;
    box.innerHTML = "";
    loadScriptOnce(
      [
        "/arcade/vendor/qrcode.min.js",
        "https://cdnjs.cloudflare.com/ajax/libs/qrcodejs/1.0.0/qrcode.min.js",
      ],
      () => typeof (window as unknown as { QRCode?: unknown }).QRCode === "function",
    ).then((ok) => {
      if (!alive || !ok || !qrBoxRef.current) return;
      const QrCtor = (
        window as unknown as {
          QRCode: new (
            el: HTMLElement,
            opts: { text: string; width: number; height: number },
          ) => unknown;
        }
      ).QRCode;
      qrBoxRef.current.innerHTML = "";
      new QrCtor(qrBoxRef.current, {
        text: qrShareUrl,
        width: 176,
        height: 176,
      });
    });
    return () => {
      alive = false;
    };
  }, [qrShareUrl]);

  // Abre automaticamente ao abrir com ?v=favorites&sync=...
  useEffect(() => {
    if (!open || !initialSyncToken) return;
    const t = setTimeout(() => {
      void startReceiver(initialSyncToken);
    }, 0);
    return () => clearTimeout(t);
  }, [open, initialSyncToken, startReceiver]);

  // Leitor de QR via câmera (BarcodeDetector nativo ou jsQR)
  const startQrCamera = async () => {
    stopQrCamera();
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: "environment" },
      });
      scanStreamRef.current = stream;
      setScanningQr(true);
      await loadScriptOnce(
        [
          "/arcade/vendor/jsQR.min.js",
          "https://cdn.jsdelivr.net/npm/jsqr@1.4.0/dist/jsQR.min.js",
        ],
        () =>
          typeof (window as unknown as { jsQR?: unknown }).jsQR === "function",
      );

      requestAnimationFrame(() => {
        const video = qrVideoRef.current;
        if (!video) return;
        video.srcObject = stream;
        void video.play().catch(() => {});

        const DetectorCtor = (
          window as unknown as {
            BarcodeDetector?: new (opts: { formats: string[] }) => {
              detect: (v: HTMLVideoElement) => Promise<{ rawValue?: string }[]>;
            };
          }
        ).BarcodeDetector;
        const detector = DetectorCtor
          ? new DetectorCtor({ formats: ["qr_code"] })
          : null;

        const tick = async () => {
          if (!scanStreamRef.current || !qrVideoRef.current) return;
          const v = qrVideoRef.current;
          if (v.readyState >= 2) {
            if (detector) {
              try {
                const hits = await detector.detect(v);
                if (hits[0]?.rawValue) {
                  stopQrCamera();
                  setManualInput(hits[0].rawValue);
                  void startReceiver(hits[0].rawValue);
                  return;
                }
              } catch {
                /* tenta jsQR */
              }
            }
            const jsQrFn = (
              window as unknown as {
                jsQR?: (
                  data: Uint8ClampedArray,
                  w: number,
                  h: number,
                ) => { data?: string } | null;
              }
            ).jsQR;
            const canvas = qrCanvasRef.current;
            if (jsQrFn && canvas && v.videoWidth > 0) {
              canvas.width = v.videoWidth;
              canvas.height = v.videoHeight;
              const ctx = canvas.getContext("2d");
              if (ctx) {
                ctx.drawImage(v, 0, 0, canvas.width, canvas.height);
                const img = ctx.getImageData(0, 0, canvas.width, canvas.height);
                const decoded = jsQrFn(img.data, canvas.width, canvas.height);
                if (decoded?.data) {
                  stopQrCamera();
                  setManualInput(decoded.data);
                  void startReceiver(decoded.data);
                  return;
                }
              }
            }
          }
          scanTimerRef.current = requestAnimationFrame(() => {
            void tick();
          });
        };
        scanTimerRef.current = requestAnimationFrame(() => {
          void tick();
        });
      });
    } catch {
      stopQrCamera();
      setPhase({
        state: "error",
        message: "Não foi possível abrir a câmera. Digite o código de 6 dígitos.",
      });
    }
  };

  return (
    <Dialog open={open} onOpenChange={handleDialogOpenChange}>
      <DialogContent className="sm:max-w-md border-border/80 bg-card text-foreground">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <Smartphone className="h-5 w-5 text-fuchsia-400" />
            Sincronizar Dispositivos (P2P)
          </DialogTitle>
          <DialogDescription>
            Transfira favoritos e histórico direto entre PC e celular com
            criptografia WebRTC, sem servidor ou login.
          </DialogDescription>
        </DialogHeader>

        <div className="grid grid-cols-2 gap-1.5 rounded-xl border border-border/60 bg-secondary/60 p-1">
          <button
            type="button"
            onClick={() => {
              stopSession();
              setPhase({ state: "idle" });
              setTab("send");
            }}
            className={cn(
              "rounded-lg py-1.5 text-xs font-semibold transition-colors",
              tab === "send"
                ? "bg-fuchsia-600 text-white"
                : "text-muted-foreground hover:text-foreground",
            )}
          >
            Enviar deste aparelho
          </button>
          <button
            type="button"
            onClick={() => {
              stopSession();
              setPhase({ state: "idle" });
              setTab("receive");
            }}
            className={cn(
              "rounded-lg py-1.5 text-xs font-semibold transition-colors",
              tab === "receive"
                ? "bg-emerald-600 text-white"
                : "text-muted-foreground hover:text-foreground",
            )}
          >
            Receber aqui
          </button>
        </div>

        {tab === "send" ? (
          <div className="space-y-3">
            {phase.state === "idle" ? (
              <button
                type="button"
                onClick={startSender}
                className="flex w-full items-center justify-center gap-2 rounded-xl bg-gradient-to-r from-fuchsia-600 to-violet-600 py-3 text-sm font-bold text-white shadow hover:opacity-95"
              >
                <QrCode className="h-4 w-4" /> Gerar QR Code e Código Rápido
              </button>
            ) : phase.state === "waiting-peer" ? (
              <div className="space-y-3 text-center">
                <div className="flex items-center justify-between rounded-xl border border-fuchsia-500/40 bg-fuchsia-950/20 px-4 py-2.5 text-left">
                  <div>
                    <p className="text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
                      Código rápido (6 dígitos)
                    </p>
                    <p className="font-mono text-xl font-extrabold tracking-widest text-fuchsia-300">
                      {formatCode(phase.code)}
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={async () => {
                      try {
                        await navigator.clipboard?.writeText(phase.code);
                        setCopiedCode(true);
                        setTimeout(() => setCopiedCode(false), 1500);
                      } catch {
                        /* clipboard indisponível */
                      }
                    }}
                    className="inline-flex items-center gap-1 rounded-lg border border-border px-2.5 py-1 text-xs font-semibold hover:bg-secondary"
                  >
                    {copiedCode ? (
                      <Check className="h-3.5 w-3.5 text-emerald-400" />
                    ) : (
                      <Copy className="h-3.5 w-3.5" />
                    )}
                    {copiedCode ? "Copiado" : "Copiar"}
                  </button>
                </div>

                <div className="inline-flex rounded-xl bg-white p-2.5 shadow">
                  <div ref={qrBoxRef} className="min-h-[176px] min-w-[176px]" />
                </div>

                <p className="text-xs text-muted-foreground">
                  Aponte a câmera do celular para o QR Code ou digite o código
                  acima na aba <strong>Receber aqui</strong>.
                </p>

                <div className="flex gap-2">
                  <button
                    type="button"
                    onClick={async () => {
                      try {
                        await navigator.clipboard?.writeText(phase.shareUrl);
                        setCopiedLink(true);
                        setTimeout(() => setCopiedLink(false), 1500);
                      } catch {
                        /* clipboard indisponível */
                      }
                    }}
                    className="flex flex-1 items-center justify-center gap-1.5 rounded-lg border border-border bg-secondary/70 py-2 text-xs font-semibold hover:bg-secondary"
                  >
                    <Copy className="h-3.5 w-3.5" />
                    {copiedLink ? "Link copiado!" : "Copiar link"}
                  </button>
                  <button
                    type="button"
                    onClick={startSender}
                    className="inline-flex items-center gap-1 rounded-lg border border-border px-3 py-2 text-xs hover:bg-secondary"
                    title="Gerar novo código"
                  >
                    <RefreshCw className="h-3.5 w-3.5" />
                  </button>
                </div>
              </div>
            ) : null}
          </div>
        ) : (
          <div className="space-y-3">
            <div className="flex items-center justify-between gap-2 text-xs">
              <span className="text-muted-foreground">Ao importar:</span>
              <div className="flex gap-1 rounded-lg bg-secondary p-0.5">
                <button
                  type="button"
                  onClick={() => setMergeMode("merge")}
                  className={cn(
                    "rounded px-2.5 py-1 text-[11px] font-semibold",
                    mergeMode === "merge"
                      ? "bg-emerald-600 text-white"
                      : "text-muted-foreground",
                  )}
                >
                  Mesclar
                </button>
                <button
                  type="button"
                  onClick={() => setMergeMode("replace")}
                  className={cn(
                    "rounded px-2.5 py-1 text-[11px] font-semibold",
                    mergeMode === "replace"
                      ? "bg-rose-600 text-white"
                      : "text-muted-foreground",
                  )}
                >
                  Substituir
                </button>
              </div>
            </div>

            {scanningQr ? (
              <div className="space-y-2">
                <div className="relative aspect-square max-h-60 w-full overflow-hidden rounded-xl border border-border bg-black">
                  <video
                    ref={qrVideoRef}
                    playsInline
                    muted
                    autoPlay
                    className="h-full w-full object-cover"
                  />
                  <canvas ref={qrCanvasRef} className="hidden" />
                </div>
                <button
                  type="button"
                  onClick={stopQrCamera}
                  className="flex w-full items-center justify-center gap-1.5 rounded-lg border border-rose-500/50 bg-rose-950/30 py-2 text-xs font-semibold text-rose-300"
                >
                  <CircleStop className="h-4 w-4" /> Fechar câmera
                </button>
              </div>
            ) : (
              <button
                type="button"
                onClick={startQrCamera}
                className="flex w-full items-center justify-center gap-2 rounded-xl border border-emerald-500/40 bg-emerald-950/30 py-2.5 text-xs font-bold text-emerald-300 hover:bg-emerald-950/50"
              >
                <Camera className="h-4 w-4" /> Escanear QR Code pela câmera
              </button>
            )}

            <div className="flex gap-2">
              <input
                value={manualInput}
                onChange={(e) => setManualInput(e.target.value)}
                placeholder="Código (ex: K7M-9P2) ou link..."
                className="h-10 min-w-0 flex-1 rounded-lg border border-input bg-background px-3 text-sm"
                aria-label="Código rápido ou link de sincronização"
              />
              <button
                type="button"
                onClick={() => startReceiver(manualInput)}
                disabled={!manualInput.trim()}
                className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-3.5 text-xs font-bold text-white hover:bg-emerald-500 disabled:opacity-50"
              >
                <Send className="h-3.5 w-3.5" /> Conectar
              </button>
            </div>
          </div>
        )}

        {phase.state === "connecting" ? (
          <div className="flex items-center gap-2 rounded-lg border border-amber-500/40 bg-amber-950/20 px-3 py-2 text-xs text-amber-300">
            <Loader2 className="h-4 w-4 shrink-0 animate-spin" />
            <span>{phase.label}</span>
          </div>
        ) : phase.state === "done" ? (
          <div className="flex items-center gap-2 rounded-lg border border-emerald-500/50 bg-emerald-950/30 px-3 py-2.5 text-xs font-semibold text-emerald-300">
            <CheckCircle2 className="h-4 w-4 shrink-0" />
            <span>{phase.message}</span>
          </div>
        ) : phase.state === "error" ? (
          <p className="rounded-lg border border-destructive/50 bg-destructive/10 px-3 py-2 text-xs text-destructive">
            {phase.message}
          </p>
        ) : null}
      </DialogContent>
    </Dialog>
  );
}
