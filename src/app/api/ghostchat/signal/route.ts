import { NextRequest, NextResponse } from "next/server";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

/**
 * Relay efêmero de sinalização WebRTC + códigos curtos do GhostChat.
 *
 * Opera em modo híbrido:
 *  1. Faz ponte server-side via HTTPS para o Firebase RTDB (permitindo que
 *     clientes em redes corporativas/escolares que bloqueiam *.firebaseio.com
 *     conversem normalmente até mesmo com pares conectados direto no Firebase SDK).
 *  2. Mantém fila/mapa em memória com TTL curto (2 min para sinais, 10 min para
 *     códigos curtos) como fallback caso o próprio Firebase esteja indisponível.
 */

const FIREBASE_DB_URL = (
  process.env.FIREBASE_RTDB_URL ??
  "https://ghostapp-b5dfc-default-rtdb.firebaseio.com"
).replace(/\/+$/, "");
const KEY_RE = /^gh_[0-9a-f]{16}$/;
const CODE_RE = /^[A-Z0-9]{6}$/;
const MAX_BODY_BYTES = 28 * 1024;
const SIGNAL_TTL_MS = 2 * 60 * 1000;
const CODE_TTL_MS = 10 * 60 * 1000;

const NO_STORE_HEADERS = {
  "Cache-Control": "private, no-cache, no-store, must-revalidate",
  "Netlify-CDN-Cache-Control": "no-store",
  "CDN-Cache-Control": "no-store",
};

interface SignalEnvelope {
  id: string;
  from: string;
  data: Record<string, unknown>;
  ts: number;
}

interface ShortCodeEntry {
  target: string;
  exp: number;
}

const memoryInboxes = new Map<string, SignalEnvelope[]>();
const memoryCodes = new Map<string, ShortCodeEntry>();
const rateBuckets = new Map<string, { count: number; resetAt: number }>();

function getClientIp(req: NextRequest): string {
  return (
    req.headers.get("x-nf-client-connection-ip") ||
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ||
    "local"
  );
}

function checkRateLimit(ip: string, maxReq = 120, windowMs = 60_000): boolean {
  const now = Date.now();
  if (rateBuckets.size > 1000) {
    for (const [k, v] of rateBuckets) {
      if (now > v.resetAt) rateBuckets.delete(k);
    }
  }
  const bucket = rateBuckets.get(ip);
  if (!bucket || now > bucket.resetAt) {
    rateBuckets.set(ip, { count: 1, resetAt: now + windowMs });
    return true;
  }
  if (bucket.count >= maxReq) return false;
  bucket.count += 1;
  return true;
}

function gcMemory(): void {
  const now = Date.now();
  for (const [k, list] of memoryInboxes) {
    const alive = list.filter((m) => now - m.ts < SIGNAL_TTL_MS);
    if (alive.length === 0) memoryInboxes.delete(k);
    else if (alive.length !== list.length) memoryInboxes.set(k, alive);
  }
  for (const [c, entry] of memoryCodes) {
    if (now > entry.exp) memoryCodes.delete(c);
  }
}

function isValidInviteTarget(target: string): boolean {
  // Aceita "gh_xxxxxxxxxxxxxxxx" ou "gh_xxxxxxxxxxxxxxxx.<segredoBase64Url>"
  return /^gh_[0-9a-f]{16}(\.[A-Za-z0-9_-]{16,64})?$/.test(target);
}

async function fbPutJson(path: string, payload: unknown): Promise<boolean> {
  try {
    const res = await fetch(`${FIREBASE_DB_URL}/${path}.json`, {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
      cache: "no-store",
      signal: AbortSignal.timeout(4000),
    });
    return res.ok;
  } catch {
    return false;
  }
}

async function fbPostJson(path: string, payload: unknown): Promise<boolean> {
  try {
    const res = await fetch(`${FIREBASE_DB_URL}/${path}.json`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
      cache: "no-store",
      signal: AbortSignal.timeout(4000),
    });
    return res.ok;
  } catch {
    return false;
  }
}

async function fbGetJson<T>(path: string): Promise<T | null> {
  try {
    const res = await fetch(`${FIREBASE_DB_URL}/${path}.json`, {
      method: "GET",
      headers: { Accept: "application/json" },
      cache: "no-store",
      signal: AbortSignal.timeout(4000),
    });
    if (!res.ok) return null;
    return (await res.json()) as T | null;
  } catch {
    return null;
  }
}

async function fbDelete(path: string): Promise<void> {
  try {
    await fetch(`${FIREBASE_DB_URL}/${path}.json`, {
      method: "DELETE",
      cache: "no-store",
      signal: AbortSignal.timeout(3500),
    });
  } catch {
    // silencioso
  }
}

export async function GET(req: NextRequest) {
  const ip = getClientIp(req);
  if (!checkRateLimit(ip)) {
    return NextResponse.json(
      { error: "Muitas requisições, aguarde um instante." },
      { status: 429, headers: NO_STORE_HEADERS },
    );
  }
  gcMemory();

  const codeParam = (req.nextUrl.searchParams.get("code") ?? "")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9]/g, "");

  if (codeParam) {
    if (!CODE_RE.test(codeParam)) {
      return NextResponse.json(
        { error: "Código curto inválido" },
        { status: 400, headers: NO_STORE_HEADERS },
      );
    }
    const mem = memoryCodes.get(codeParam);
    if (mem && mem.exp > Date.now()) {
      return NextResponse.json(
        { target: mem.target },
        { status: 200, headers: NO_STORE_HEADERS },
      );
    }
    const fb = await fbGetJson<ShortCodeEntry>(`signals_codes/${codeParam}`);
    if (fb && fb.target && isValidInviteTarget(fb.target) && fb.exp > Date.now()) {
      memoryCodes.set(codeParam, fb);
      return NextResponse.json(
        { target: fb.target },
        { status: 200, headers: NO_STORE_HEADERS },
      );
    }
    return NextResponse.json(
      { error: "Código expirado ou não encontrado" },
      { status: 404, headers: NO_STORE_HEADERS },
    );
  }

  const key = (req.nextUrl.searchParams.get("key") ?? "").trim();
  if (!KEY_RE.test(key)) {
    return NextResponse.json(
      { error: "Chave inválida" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  const collected: SignalEnvelope[] = [];
  const seenIds = new Set<string>();

  const memQueue = memoryInboxes.get(key);
  if (memQueue && memQueue.length > 0) {
    memoryInboxes.delete(key);
    for (const item of memQueue) {
      seenIds.add(item.id);
      collected.push(item);
    }
  }

  const fbMap = await fbGetJson<
    Record<
      string,
      { id?: string; from?: string; data?: Record<string, unknown>; ts?: number }
    >
  >(`signals/${key}/inbox`);

  if (fbMap && typeof fbMap === "object") {
    const pushKeys = Object.keys(fbMap);
    if (pushKeys.length > 0) {
      await Promise.all(
        pushKeys.map((pk) => fbDelete(`signals/${key}/inbox/${pk}`)),
      );
      for (const pk of pushKeys) {
        const raw = fbMap[pk];
        if (!raw || !raw.from || !KEY_RE.test(raw.from) || !raw.data) continue;
        const msgId = typeof raw.id === "string" && raw.id ? raw.id : pk;
        if (seenIds.has(msgId)) continue;
        seenIds.add(msgId);
        collected.push({
          id: msgId,
          from: raw.from,
          data: raw.data,
          ts: typeof raw.ts === "number" ? raw.ts : Date.now(),
        });
      }
    }
  }

  return NextResponse.json(
    { messages: collected },
    { status: 200, headers: NO_STORE_HEADERS },
  );
}

export async function POST(req: NextRequest) {
  const ip = getClientIp(req);
  if (!checkRateLimit(ip)) {
    return NextResponse.json(
      { error: "Muitas requisições, aguarde um instante." },
      { status: 429, headers: NO_STORE_HEADERS },
    );
  }
  gcMemory();

  let rawText = "";
  try {
    rawText = await req.text();
  } catch {
    return NextResponse.json(
      { error: "Corpo inválido" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  if (!rawText || rawText.length > MAX_BODY_BYTES) {
    return NextResponse.json(
      { error: "Payload fora do limite permitido" },
      { status: 413, headers: NO_STORE_HEADERS },
    );
  }

  let body: Record<string, unknown>;
  try {
    body = JSON.parse(rawText) as Record<string, unknown>;
  } catch {
    return NextResponse.json(
      { error: "JSON inválido" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  const action = typeof body.action === "string" ? body.action : "";

  if (action === "register_code") {
    const code = (typeof body.code === "string" ? body.code : "")
      .trim()
      .toUpperCase()
      .replace(/[^A-Z0-9]/g, "");
    const target = (typeof body.target === "string" ? body.target : "").trim();
    if (!CODE_RE.test(code) || !isValidInviteTarget(target)) {
      return NextResponse.json(
        { error: "Código ou destino inválido" },
        { status: 400, headers: NO_STORE_HEADERS },
      );
    }
    const entry: ShortCodeEntry = { target, exp: Date.now() + CODE_TTL_MS };
    memoryCodes.set(code, entry);
    await fbPutJson(`signals_codes/${code}`, entry);
    return NextResponse.json(
      { ok: true, exp: entry.exp },
      { status: 200, headers: NO_STORE_HEADERS },
    );
  }

  if (action === "send") {
    const to = (typeof body.to === "string" ? body.to : "").trim();
    const from = (typeof body.from === "string" ? body.from : "").trim();
    const id =
      typeof body.id === "string" && body.id.length <= 48
        ? body.id
        : `${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
    const data =
      body.data && typeof body.data === "object" && !Array.isArray(body.data)
        ? (body.data as Record<string, unknown>)
        : null;

    if (!KEY_RE.test(to) || !KEY_RE.test(from) || !data) {
      return NextResponse.json(
        { error: "Parâmetros de sinalização inválidos" },
        { status: 400, headers: NO_STORE_HEADERS },
      );
    }

    const envelope: SignalEnvelope = { id, from, data, ts: Date.now() };
    const mirrored = await fbPostJson(`signals/${to}/inbox`, envelope);
    if (!mirrored) {
      const queue = memoryInboxes.get(to) ?? [];
      if (queue.length < 40) {
        queue.push(envelope);
        memoryInboxes.set(to, queue);
      }
    }

    return NextResponse.json(
      { ok: true, mirrored },
      { status: 200, headers: NO_STORE_HEADERS },
    );
  }

  if (action === "cleanup") {
    const key = (typeof body.key === "string" ? body.key : "").trim();
    if (KEY_RE.test(key)) {
      memoryInboxes.delete(key);
      await fbDelete(`signals/${key}`);
    }
    return NextResponse.json(
      { ok: true },
      { status: 200, headers: NO_STORE_HEADERS },
    );
  }

  return NextResponse.json(
    { error: "Ação desconhecida" },
    { status: 400, headers: NO_STORE_HEADERS },
  );
}
