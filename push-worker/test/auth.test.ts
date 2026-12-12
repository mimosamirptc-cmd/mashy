// BP: ID-token verification with generated test keys — valid,
// expired, wrong aud, wrong iss, bad signature, unknown kid.
import { beforeEach, describe, expect, it } from "vitest";
import { AuthError, resetJwksCacheForTest, verifyIdToken } from "../src/auth";

const NOW_MS = Date.parse("2026-12-12T12:00:00Z");
const NOW_S = Math.floor(NOW_MS / 1000);

function base64Url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function makeKeys(kid: string) {
  const pair = (await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  )) as CryptoKeyPair;
  const jwk = (await crypto.subtle.exportKey("jwk", pair.publicKey)) as JsonWebKey;
  return { pair, jwk: { ...jwk, kid, alg: "RS256", use: "sig" } };
}

async function sign(
  privateKey: CryptoKey,
  kid: string,
  payload: Record<string, unknown>,
): Promise<string> {
  const header = base64Url(
    new TextEncoder().encode(JSON.stringify({ alg: "RS256", typ: "JWT", kid })),
  );
  const body = base64Url(new TextEncoder().encode(JSON.stringify(payload)));
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    new TextEncoder().encode(`${header}.${body}`),
  );
  return `${header}.${body}.${base64Url(new Uint8Array(signature))}`;
}

function jwksFetch(jwks: unknown[]): typeof fetch {
  return (async () =>
    new Response(JSON.stringify({ keys: jwks }), {
      status: 200,
      headers: { "cache-control": "public, max-age=3600" },
    })) as typeof fetch;
}

function validPayload(): Record<string, unknown> {
  return {
    aud: "mashy1",
    iss: "https://securetoken.google.com/mashy1",
    sub: "user-123",
    iat: NOW_S - 60,
    exp: NOW_S + 3600,
  };
}

describe("verifyIdToken", () => {
  beforeEach(() => resetJwksCacheForTest());

  it("accepts a valid token and returns the uid", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    const token = await sign(pair.privateKey, "kid-1", validPayload());
    await expect(verifyIdToken(token, jwksFetch([jwk]), NOW_MS)).resolves.toEqual({
      uid: "user-123",
    });
  });

  it("rejects an expired token", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    const token = await sign(pair.privateKey, "kid-1", {
      ...validPayload(),
      iat: NOW_S - 7200,
      exp: NOW_S - 3600,
    });
    await expect(verifyIdToken(token, jwksFetch([jwk]), NOW_MS)).rejects.toBeInstanceOf(
      AuthError,
    );
  });

  it("rejects a wrong audience", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    const token = await sign(pair.privateKey, "kid-1", {
      ...validPayload(),
      aud: "someone-elses-project",
    });
    await expect(verifyIdToken(token, jwksFetch([jwk]), NOW_MS)).rejects.toBeInstanceOf(
      AuthError,
    );
  });

  it("rejects a wrong issuer", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    const token = await sign(pair.privateKey, "kid-1", {
      ...validPayload(),
      iss: "https://securetoken.google.com/other",
    });
    await expect(verifyIdToken(token, jwksFetch([jwk]), NOW_MS)).rejects.toBeInstanceOf(
      AuthError,
    );
  });

  it("rejects a token signed by a different key (bad signature)", async () => {
    const trusted = await makeKeys("kid-1");
    const attacker = await makeKeys("kid-1");
    const token = await sign(attacker.pair.privateKey, "kid-1", validPayload());
    await expect(
      verifyIdToken(token, jwksFetch([trusted.jwk]), NOW_MS),
    ).rejects.toBeInstanceOf(AuthError);
  });

  it("rejects an unknown kid and an empty sub", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    const unknownKid = await sign(pair.privateKey, "kid-unknown", validPayload());
    await expect(
      verifyIdToken(unknownKid, jwksFetch([jwk]), NOW_MS),
    ).rejects.toBeInstanceOf(AuthError);
    resetJwksCacheForTest();
    const emptySub = await sign(pair.privateKey, "kid-1", {
      ...validPayload(),
      sub: "",
    });
    await expect(verifyIdToken(emptySub, jwksFetch([jwk]), NOW_MS)).rejects.toBeInstanceOf(
      AuthError,
    );
  });

  it("caches JWKs per Cache-Control (one fetch for two verifies)", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    let fetches = 0;
    const countingFetch = (async () => {
      fetches++;
      return new Response(JSON.stringify({ keys: [jwk] }), {
        status: 200,
        headers: { "cache-control": "public, max-age=3600" },
      });
    }) as typeof fetch;
    const token = await sign(pair.privateKey, "kid-1", validPayload());
    await verifyIdToken(token, countingFetch, NOW_MS);
    await verifyIdToken(token, countingFetch, NOW_MS + 60_000);
    expect(fetches).toBe(1);
  });

  it("rejects alg confusion (none / HS256), aud array, malformed segments", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    const fetchFn = jwksFetch([jwk]);
    const enc = (value: unknown) =>
      base64Url(new TextEncoder().encode(JSON.stringify(value)));
    // alg=none with empty signature, and HS256 signed with the
    // public key material as HMAC secret (classic confusion).
    const noneToken = `${enc({ alg: "none", typ: "JWT", kid: "kid-1" })}.${enc(validPayload())}.`;
    await expect(verifyIdToken(noneToken, fetchFn, NOW_MS)).rejects.toBeInstanceOf(AuthError);
    const hsHeader = enc({ alg: "HS256", typ: "JWT", kid: "kid-1" });
    const hsBody = enc(validPayload());
    const hsToken = `${hsHeader}.${hsBody}.${base64Url(new Uint8Array([1, 2, 3]))}`;
    await expect(verifyIdToken(hsToken, fetchFn, NOW_MS)).rejects.toBeInstanceOf(AuthError);
    // aud as an array containing the right value still fails:
    // Firebase aud is a plain string and equality is strict.
    resetJwksCacheForTest();
    const audArray = await sign(pair.privateKey, "kid-1", {
      ...validPayload(),
      aud: ["mashy1"],
    });
    await expect(verifyIdToken(audArray, fetchFn, NOW_MS)).rejects.toBeInstanceOf(AuthError);
    // Header/payload that parse to JSON null or an array, and a
    // signature segment with illegal characters: AuthError (401),
    // never a TypeError (500).
    const nullHeader = `${enc(null)}.${enc(validPayload())}.AAAA`;
    await expect(verifyIdToken(nullHeader, fetchFn, NOW_MS)).rejects.toBeInstanceOf(AuthError);
    const arrayPayload = `${enc({ alg: "RS256", typ: "JWT", kid: "kid-1" })}.${enc([1, 2])}.AAAA`;
    await expect(verifyIdToken(arrayPayload, fetchFn, NOW_MS)).rejects.toBeInstanceOf(AuthError);
    const good = await sign(pair.privateKey, "kid-1", validPayload());
    const badSigChars = `${good.split(".").slice(0, 2).join(".")}.!!!`;
    await expect(verifyIdToken(badSigChars, fetchFn, NOW_MS)).rejects.toBeInstanceOf(AuthError);
  });

  it("unknown-kid flood cannot force a JWK fetch per request", async () => {
    const { pair, jwk } = await makeKeys("kid-1");
    let fetches = 0;
    const countingFetch = (async () => {
      fetches++;
      return new Response(JSON.stringify({ keys: [jwk] }), {
        status: 200,
        headers: { "cache-control": "public, max-age=3600" },
      });
    }) as typeof fetch;
    for (let n = 0; n < 5; n++) {
      const token = await sign(pair.privateKey, `kid-random-${n}`, validPayload());
      await expect(
        verifyIdToken(token, countingFetch, NOW_MS + n * 1000),
      ).rejects.toBeInstanceOf(AuthError);
    }
    // First verify fills the cache; the throttled refetch allows
    // at most one extra fetch inside the window, not one per token.
    expect(fetches).toBeLessThanOrEqual(2);
  });
});
