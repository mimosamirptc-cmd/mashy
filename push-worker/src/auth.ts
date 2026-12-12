// BP: Firebase ID-token verification, RS256 against Google's
// securetoken JWKs. No library: WebCrypto verify + explicit claim
// checks (aud / iss / exp / iat / sub), so every rejection reason
// is visible and unit-tested with generated keys. The JWK set is
// cached per its Cache-Control max-age (bounded, see below); an
// unknown kid forces one refetch (key rotation) before rejecting,
// throttled so random-kid garbage cannot make the Worker fetch
// Google's JWK endpoint once per request.
import { CONFIG } from "./config";

export interface VerifiedToken {
  uid: string;
}

export class AuthError extends Error {}

type Jwk = JsonWebKey & { kid?: string };

interface JwksCache {
  keys: Map<string, CryptoKey>;
  expiresAtMs: number;
  fetchedAtMs: number;
}

let jwksCache: JwksCache | null = null;
let jwksFetchInFlight: Promise<JwksCache> | null = null;

/** Test seam: drop the module-level JWK cache. */
export function resetJwksCacheForTest(): void {
  jwksCache = null;
  jwksFetchInFlight = null;
}

// A Firebase ID token is ~1 KB; anything far larger is garbage and
// is refused before any decoding work.
const MAX_TOKEN_LENGTH = 8192;
// Unknown-kid refetches are at most this frequent per isolate.
const MIN_JWK_REFETCH_INTERVAL_MS = 10_000;
// Cache-Control is honoured only inside these bounds: a max-age of
// 0 must not turn every verify into a Google fetch, and a huge
// max-age must not keep a rotated-out key trusted for days.
const MIN_JWK_TTL_MS = 60_000;
const MAX_JWK_TTL_MS = 6 * 60 * 60 * 1000;

const SEGMENT_PATTERN = /^[A-Za-z0-9_-]+$/;

function base64UrlDecode(segment: string): Uint8Array {
  if (!SEGMENT_PATTERN.test(segment)) throw new AuthError("malformed token segment");
  const padded = segment.replace(/-/g, "+").replace(/_/g, "/") +
    "=".repeat((4 - (segment.length % 4)) % 4);
  let binary: string;
  try {
    binary = atob(padded);
  } catch {
    throw new AuthError("malformed token segment");
  }
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function parseJsonSegment(segment: string): Record<string, unknown> {
  let parsed: unknown;
  try {
    parsed = JSON.parse(new TextDecoder().decode(base64UrlDecode(segment)));
  } catch (error) {
    if (error instanceof AuthError) throw error;
    throw new AuthError("malformed token segment");
  }
  // JSON that parses to null / an array / a scalar is not a JWT
  // header or payload; refuse it as an auth failure (401), never
  // let it become a TypeError further down (500).
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
    throw new AuthError("malformed token segment");
  }
  return parsed as Record<string, unknown>;
}

async function fetchJwks(fetchFn: typeof fetch, nowMs: number): Promise<JwksCache> {
  // One in-flight fetch per isolate: a cold burst shares it instead
  // of stampeding Google once per concurrent request.
  if (jwksFetchInFlight) return jwksFetchInFlight;
  jwksFetchInFlight = (async () => {
    const response = await fetchFn(CONFIG.jwksUrl);
    if (!response.ok) throw new AuthError(`JWK fetch failed: HTTP ${response.status}`);
    const body = (await response.json()) as { keys?: Jwk[] };
    const keys = new Map<string, CryptoKey>();
    for (const jwk of body.keys ?? []) {
      if (!jwk.kid || typeof jwk.kid !== "string") continue;
      // Only RSA signing keys for RS256 may enter the cache; one
      // unexpected key must not poison the whole set.
      if (jwk.kty !== undefined && jwk.kty !== "RSA") continue;
      if (jwk.use !== undefined && jwk.use !== "sig") continue;
      if (jwk.alg !== undefined && jwk.alg !== "RS256") continue;
      try {
        keys.set(
          jwk.kid,
          await crypto.subtle.importKey(
            "jwk",
            jwk,
            { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
            false,
            ["verify"],
          ),
        );
      } catch {
        // Skip the unusable key; the rest of the set still works.
      }
    }
    if (keys.size === 0) throw new AuthError("JWK set is empty");
    // Honour Cache-Control max-age inside sane bounds (Google
    // normally sends several hours).
    const cacheControl = response.headers.get("cache-control") ?? "";
    const maxAge = /max-age=(\d+)/.exec(cacheControl);
    const ttlMs = Math.min(
      MAX_JWK_TTL_MS,
      Math.max(MIN_JWK_TTL_MS, (maxAge ? Number(maxAge[1]) : 3600) * 1000),
    );
    jwksCache = { keys, expiresAtMs: nowMs + ttlMs, fetchedAtMs: nowMs };
    return jwksCache;
  })();
  try {
    return await jwksFetchInFlight;
  } finally {
    jwksFetchInFlight = null;
  }
}

/**
 * Verify a Firebase ID token. Throws AuthError on ANY problem —
 * the handler maps every AuthError to 401 and never distinguishes
 * reasons to the caller.
 */
export async function verifyIdToken(
  token: string,
  fetchFn: typeof fetch = fetch,
  nowMs: number = Date.now(),
): Promise<VerifiedToken> {
  if (token.length === 0 || token.length > MAX_TOKEN_LENGTH) {
    throw new AuthError("token length out of bounds");
  }
  const parts = token.split(".");
  if (parts.length !== 3) throw new AuthError("token is not a JWT");
  const header = parseJsonSegment(parts[0]);
  const payload = parseJsonSegment(parts[1]);
  // Exact-match alg: "none", HS256 (key-confusion), RS384 etc. all
  // die here, before any key is touched.
  if (header.alg !== "RS256") throw new AuthError("alg is not RS256");
  if (header.typ !== undefined && header.typ !== "JWT") {
    throw new AuthError("typ is not JWT");
  }
  const kid = header.kid;
  if (typeof kid !== "string" || kid.length === 0 || kid.length > 128) {
    throw new AuthError("missing kid");
  }

  let cache = jwksCache;
  if (!cache || cache.expiresAtMs <= nowMs) cache = await fetchJwks(fetchFn, nowMs);
  let key = cache.keys.get(kid);
  if (!key) {
    // Unknown kid: keys may have rotated since the cache filled —
    // refetch once, but at most once per 10 s per isolate, so a
    // flood of random-kid tokens cannot amplify into a flood of
    // JWK fetches.
    if (nowMs - cache.fetchedAtMs >= MIN_JWK_REFETCH_INTERVAL_MS) {
      cache = await fetchJwks(fetchFn, nowMs);
      key = cache.keys.get(kid);
    }
    if (!key) throw new AuthError("unknown kid");
  }

  const signed = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const signature = base64UrlDecode(parts[2]);
  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    key,
    signature,
    signed,
  );
  if (!valid) throw new AuthError("bad signature");

  const nowSeconds = Math.floor(nowMs / 1000);
  const skew = CONFIG.tokenClockSkewSeconds;
  // Strict string equality: an aud ARRAY (or any non-string) fails.
  if (payload.aud !== CONFIG.audience) throw new AuthError("wrong aud");
  if (payload.iss !== CONFIG.issuer) throw new AuthError("wrong iss");
  if (
    typeof payload.exp !== "number" ||
    !Number.isFinite(payload.exp) ||
    payload.exp <= nowSeconds - skew
  ) {
    throw new AuthError("expired");
  }
  if (
    typeof payload.iat !== "number" ||
    !Number.isFinite(payload.iat) ||
    payload.iat > nowSeconds + skew ||
    payload.iat > payload.exp
  ) {
    throw new AuthError("iat in the future");
  }
  if (
    typeof payload.sub !== "string" ||
    payload.sub.length === 0 ||
    payload.sub.length > 128 ||
    /[\u0000-\u001f\u007f/\\:]/.test(payload.sub)
  ) {
    throw new AuthError("empty sub");
  }
  return { uid: payload.sub };
}
