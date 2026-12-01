import { createHmac } from "node:crypto";
import { NextRequest, NextResponse } from "next/server";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";
export const revalidate = 0;

interface IceServerEntry {
  urls: string | string[];
  username?: string;
  credential?: string;
}

const DEFAULT_STUN_SERVERS: IceServerEntry[] = [
  {
    urls: [
      "stun:stun.l.google.com:19302",
      "stun:stun1.l.google.com:19302",
      "stun:stun2.l.google.com:19302",
      "stun:stun.cloudflare.com:3478",
    ],
  },
];

const NO_STORE_HEADERS = {
  "Cache-Control": "private, no-cache, no-store, must-revalidate",
  "Netlify-CDN-Cache-Control": "no-store",
  "CDN-Cache-Control": "no-store",
};

// Rate limit leve por IP para proteger geração de credenciais TURN externas
const ipBuckets = new Map<string, { count: number; resetAt: number }>();

function allowIp(ip: string, limit = 30, windowMs = 60_000): boolean {
  const now = Date.now();
  if (ipBuckets.size > 500) {
    for (const [k, v] of ipBuckets) {
      if (now > v.resetAt) ipBuckets.delete(k);
    }
  }
  const cur = ipBuckets.get(ip);
  if (!cur || now > cur.resetAt) {
    ipBuckets.set(ip, { count: 1, resetAt: now + windowMs });
    return true;
  }
  if (cur.count >= limit) return false;
  cur.count += 1;
  return true;
}

function parseTurnUrls(raw: string | undefined): string[] {
  if (!raw) return [];
  return raw
    .split(/[,\s]+/)
    .map((s) => s.trim())
    .filter((s) => /^(turns?|stuns?):/i.test(s));
}

async function fetchCloudflareTurn(): Promise<IceServerEntry | null> {
  const tokenId = process.env.CF_TURN_TOKEN_ID?.trim();
  const apiToken = process.env.CF_TURN_API_TOKEN?.trim();
  if (!tokenId || !apiToken) return null;

  try {
    const res = await fetch(
      `https://rtc.live.cloudflare.com/v1/turn/keys/${encodeURIComponent(tokenId)}/credentials/generate`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${apiToken}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ ttl: 7200 }),
        cache: "no-store",
        signal: AbortSignal.timeout(4000),
      },
    );
    if (!res.ok) return null;
    const json = (await res.json()) as {
      iceServers?: IceServerEntry | IceServerEntry[];
    };
    if (!json.iceServers) return null;
    const first = Array.isArray(json.iceServers)
      ? json.iceServers[0]
      : json.iceServers;
    if (!first?.urls) return null;
    return first;
  } catch {
    return null;
  }
}

function buildHmacTurn(urls: string[], secret: string): IceServerEntry {
  const expiry = Math.floor(Date.now() / 1000) + 7200; // 2h TTL
  const username = `${expiry}:ghostchat`;
  const credential = createHmac("sha1", secret)
    .update(username)
    .digest("base64");
  return { urls, username, credential };
}

export async function GET(req: NextRequest) {
  const ip =
    req.headers.get("x-nf-client-connection-ip") ||
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ||
    "local";

  const iceServers: IceServerEntry[] = [...DEFAULT_STUN_SERVERS];
  let hasTurn = false;

  if (allowIp(ip)) {
    const cfTurn = await fetchCloudflareTurn();
    if (cfTurn) {
      iceServers.push(cfTurn);
      hasTurn = true;
    } else {
      const turnUrls = parseTurnUrls(process.env.TURN_URLS);
      const turnSecret = process.env.TURN_SECRET?.trim();
      const turnUser = process.env.TURN_USERNAME?.trim();
      const turnCred = process.env.TURN_CREDENTIAL?.trim();

      if (turnUrls.length > 0 && turnSecret) {
        iceServers.push(buildHmacTurn(turnUrls, turnSecret));
        hasTurn = true;
      } else if (turnUrls.length > 0 && turnUser && turnCred) {
        iceServers.push({
          urls: turnUrls,
          username: turnUser,
          credential: turnCred,
        });
        hasTurn = true;
      }
    }
  }

  return NextResponse.json(
    {
      iceServers,
      hasTurn,
      ts: Date.now(),
    },
    { status: 200, headers: NO_STORE_HEADERS },
  );
}
