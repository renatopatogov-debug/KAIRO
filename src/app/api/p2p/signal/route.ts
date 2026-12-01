import { NextRequest, NextResponse } from "next/server";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

/**
 * Relay efêmero de sinalização de salas WebRTC e códigos curtos do Pure P2P Share.
 *
 * Opera em modo híbrido:
 *  1. Faz ponte server-side via HTTPS para o Firebase RTDB (`p2p_rooms/{roomId}` e
 *     `p2p_codes/{code}`), permitindo transferência entre pares mesmo quando um
 *     dos lados está em rede escolar/corporativa que bloqueia `*.firebaseio.com`.
 *  2. Mantém estado em memória com TTL curto (5 min para salas, 10 min para códigos)
 *     como fallback caso o próprio Firebase esteja indisponível.
 */

const FIREBASE_DB_URL = (
  process.env.FIREBASE_RTDB_URL ??
  "https://ghostapp-b5dfc-default-rtdb.firebaseio.com"
).replace(/\/+$/, "");
const ROOM_ID_RE = /^[a-zA-Z0-9_-]{6,48}$/;
const CLIENT_ID_RE = /^cli_[a-zA-Z0-9_-]{6,32}$/;
const CODE_RE = /^[A-Z0-9]{6}$/;
const MAX_BODY_BYTES = 28 * 1024;
const ROOM_TTL_MS = 5 * 60 * 1000;
const CODE_TTL_MS = 10 * 60 * 1000;

const NO_STORE_HEADERS = {
  "Cache-Control": "private, no-cache, no-store, must-revalidate",
  "Netlify-CDN-Cache-Control": "no-store",
  "CDN-Cache-Control": "no-store",
};

interface RoomSignalItem {
  id: string;
  senderId: string;
  payload: Record<string, unknown>;
  ts: number;
}

interface ShortCodeEntry {
  target: string;
  exp: number;
}

const memoryRooms = new Map<string, RoomSignalItem[]>();
const memoryCodes = new Map<string, ShortCodeEntry>();
const rateBuckets = new Map<string, { count: number; resetAt: number }>();

function getClientIp(req: NextRequest): string {
  return (
    req.headers.get("x-nf-client-connection-ip") ||
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ||
    "local"
  );
}

function checkRateLimit(ip: string, maxReq = 140, windowMs = 60_000): boolean {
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
  for (const [room, list] of memoryRooms) {
    const alive = list.filter((m) => now - m.ts < ROOM_TTL_MS);
    if (alive.length === 0) memoryRooms.delete(room);
    else if (alive.length !== list.length) memoryRooms.set(room, alive);
  }
  for (const [code, entry] of memoryCodes) {
    if (now > entry.exp) memoryCodes.delete(code);
  }
}

function isValidRoomTarget(target: string): boolean {
  // Aceita "room_xxx" ou "room_xxx.<segredoBase64Url>"
  return /^[a-zA-Z0-9_-]{6,48}(\.[A-Za-z0-9_-]{16,64})?$/.test(target);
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
    const fb = await fbGetJson<ShortCodeEntry>(`p2p_codes/${codeParam}`);
    if (fb && fb.target && isValidRoomTarget(fb.target) && fb.exp > Date.now()) {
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

  const room = (req.nextUrl.searchParams.get("room") ?? "").trim();
  const clientId = (req.nextUrl.searchParams.get("clientId") ?? "").trim();

  if (!ROOM_ID_RE.test(room) || !CLIENT_ID_RE.test(clientId)) {
    return NextResponse.json(
      { error: "Parâmetros de sala inválidos" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }

  const collected: Record<string, unknown>[] = [];
  const seenIds = new Set<string>();

  const memList = memoryRooms.get(room);
  if (memList && memList.length > 0) {
    const remaining: RoomSignalItem[] = [];
    for (const item of memList) {
      if (item.senderId === clientId) {
        remaining.push(item);
      } else {
        seenIds.add(item.id);
        collected.push({ ...item.payload, _sigId: item.id, senderId: item.senderId });
      }
    }
    if (remaining.length === 0) memoryRooms.delete(room);
    else memoryRooms.set(room, remaining);
  }

  const fbMap = await fbGetJson<Record<string, Record<string, unknown>>>(
    `p2p_rooms/${room}`,
  );
  if (fbMap && typeof fbMap === "object") {
    const keysToDelete: string[] = [];
    for (const [pk, raw] of Object.entries(fbMap)) {
      if (!raw || typeof raw !== "object") continue;
      const senderId = typeof raw.senderId === "string" ? raw.senderId : "";
      if (!senderId || senderId === clientId) continue;
      keysToDelete.push(pk);
      const sigId = typeof raw._sigId === "string" ? raw._sigId : pk;
      if (seenIds.has(sigId)) continue;
      seenIds.add(sigId);
      collected.push({ ...raw, _sigId: sigId });
    }
    if (keysToDelete.length > 0) {
      await Promise.all(
        keysToDelete.map((pk) => fbDelete(`p2p_rooms/${room}/${pk}`)),
      );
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
    if (!CODE_RE.test(code) || !isValidRoomTarget(target)) {
      return NextResponse.json(
        { error: "Código ou sala inválida" },
        { status: 400, headers: NO_STORE_HEADERS },
      );
    }
    const entry: ShortCodeEntry = { target, exp: Date.now() + CODE_TTL_MS };
    memoryCodes.set(code, entry);
    await fbPutJson(`p2p_codes/${code}`, entry);
    return NextResponse.json(
      { ok: true, exp: entry.exp },
      { status: 200, headers: NO_STORE_HEADERS },
    );
  }

  if (action === "send") {
    const room = (typeof body.room === "string" ? body.room : "").trim();
    const senderId = (typeof body.senderId === "string" ? body.senderId : "").trim();
    const payload =
      body.payload && typeof body.payload === "object" && !Array.isArray(body.payload)
        ? (body.payload as Record<string, unknown>)
        : null;

    if (!ROOM_ID_RE.test(room) || !CLIENT_ID_RE.test(senderId) || !payload) {
      return NextResponse.json(
        { error: "Dados de sinalização inválidos" },
        { status: 400, headers: NO_STORE_HEADERS },
      );
    }

    const sigId =
      typeof payload._sigId === "string" && payload._sigId.length <= 48
        ? payload._sigId
        : `${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;

    const fbItem = { ...payload, senderId, _sigId: sigId, ts: Date.now() };
    const mirrored = await fbPostJson(`p2p_rooms/${room}`, fbItem);
    if (!mirrored) {
      const list = memoryRooms.get(room) ?? [];
      if (list.length < 50) {
        list.push({ id: sigId, senderId, payload: fbItem, ts: Date.now() });
        memoryRooms.set(room, list);
      }
    }

    return NextResponse.json(
      { ok: true, mirrored },
      { status: 200, headers: NO_STORE_HEADERS },
    );
  }

  if (action === "cleanup") {
    const room = (typeof body.room === "string" ? body.room : "").trim();
    const code = (typeof body.code === "string" ? body.code : "")
      .trim()
      .toUpperCase()
      .replace(/[^A-Z0-9]/g, "");
    if (ROOM_ID_RE.test(room)) {
      memoryRooms.delete(room);
      await fbDelete(`p2p_rooms/${room}`);
    }
    if (CODE_RE.test(code)) {
      memoryCodes.delete(code);
      await fbDelete(`p2p_codes/${code}`);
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
