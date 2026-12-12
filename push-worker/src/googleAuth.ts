// BP: Google OAuth access token from the service-account secret
// (JWT bearer grant, RS256 signed with WebCrypto). The secret is
// the whole service-account JSON, put by Mahmoud with
// `wrangler secret put GOOGLE_SA_JSON` — it is never in the repo,
// never logged, and only its client_email / private_key fields are
// read here. The access token is cached in module scope until
// near expiry (it lives ~1 hour), so a warm isolate pays no
// signing cost per request — part of staying inside the free
// plan's 10 ms CPU budget (network wait does not count as CPU).
import { CONFIG } from "./config";

interface ServiceAccount {
  client_email: string;
  private_key: string;
}

interface CachedToken {
  accessToken: string;
  expiresAtMs: number;
  clientEmail: string;
}

let cached: CachedToken | null = null;

/** Test seam: drop the cached access token. */
export function resetAccessTokenCacheForTest(): void {
  cached = null;
}

function base64UrlEncode(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemToPkcs8(pem: string): Uint8Array {
  const base64 = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

export async function getAccessToken(
  serviceAccountJson: string,
  fetchFn: typeof fetch = fetch,
  nowMs: number = Date.now(),
): Promise<string> {
  let account: ServiceAccount;
  try {
    account = JSON.parse(serviceAccountJson) as ServiceAccount;
  } catch {
    throw new Error("GOOGLE_SA_JSON secret is not valid JSON");
  }
  if (!account.client_email || !account.private_key) {
    throw new Error("GOOGLE_SA_JSON secret is missing client_email/private_key");
  }
  if (
    cached &&
    cached.clientEmail === account.client_email &&
    cached.expiresAtMs - CONFIG.oauthRefreshMarginSeconds * 1000 > nowMs
  ) {
    return cached.accessToken;
  }

  const nowSeconds = Math.floor(nowMs / 1000);
  const header = base64UrlEncode(
    new TextEncoder().encode(JSON.stringify({ alg: "RS256", typ: "JWT" })),
  );
  const claims = base64UrlEncode(
    new TextEncoder().encode(
      JSON.stringify({
        iss: account.client_email,
        scope: CONFIG.oauthScopes.join(" "),
        aud: CONFIG.oauthTokenUrl,
        iat: nowSeconds,
        exp: nowSeconds + 3600,
      }),
    ),
  );
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToPkcs8(account.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(`${header}.${claims}`),
  );
  const assertion = `${header}.${claims}.${base64UrlEncode(new Uint8Array(signature))}`;

  const response = await fetchFn(CONFIG.oauthTokenUrl, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }).toString(),
  });
  if (!response.ok) {
    // Status only — the body could echo request details; never log
    // anything derived from the secret.
    throw new Error(`OAuth token exchange failed: HTTP ${response.status}`);
  }
  const body = (await response.json()) as { access_token?: string; expires_in?: number };
  if (!body.access_token) throw new Error("OAuth response has no access_token");
  cached = {
    accessToken: body.access_token,
    // Cap the claimed lifetime: a bogus huge expires_in must not
    // pin a dead token in the cache.
    expiresAtMs: nowMs + Math.min(body.expires_in ?? 3600, 3600) * 1000,
    clientEmail: account.client_email,
  };
  return cached.accessToken;
}
