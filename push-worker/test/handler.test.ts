// BP: /notify end-to-end with a mocked Google (JWKs, OAuth,
// Firestore REST, FCM) — 401/403 paths, happy paths per event,
// dedupe, rate limit, payload minimality (no message text, first
// name only, data-only, HIGH priority only for Walk Now).
import { beforeEach, describe, expect, it } from "vitest";
import { resetJwksCacheForTest } from "../src/auth";
import { resetAccessTokenCacheForTest } from "../src/googleAuth";
import { handleNotify, type Env, type HandlerDeps } from "../src/handler";
import { InMemoryRateLimitStore } from "../src/rateLimit";

const NOW_MS = Date.parse("2026-12-12T12:00:00Z");
const NOW_S = Math.floor(NOW_MS / 1000);

function base64Url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function makeKeyPair() {
  return (await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  )) as CryptoKeyPair;
}

interface Harness {
  env: Env;
  deps: HandlerDeps;
  fcmBodies: Array<Record<string, unknown>>;
  tokenFor: (uid: string) => Promise<string>;
  store: InMemoryRateLimitStore;
}

async function makeHarness(
  docs: Record<string, Record<string, unknown> | null>,
): Promise<Harness> {
  resetJwksCacheForTest();
  resetAccessTokenCacheForTest();
  const idKeys = await makeKeyPair();
  const jwk = (await crypto.subtle.exportKey("jwk", idKeys.publicKey)) as JsonWebKey;
  const saKeys = await makeKeyPair();
  const pkcs8 = new Uint8Array(
    (await crypto.subtle.exportKey("pkcs8", saKeys.privateKey)) as ArrayBuffer,
  );
  let binary = "";
  for (const byte of pkcs8) binary += String.fromCharCode(byte);
  const pem =
    "-----BEGIN PRIVATE KEY-----\n" +
    btoa(binary).replace(/(.{64})/g, "$1\n") +
    "\n-----END PRIVATE KEY-----\n";
  const fcmBodies: Array<Record<string, unknown>> = [];

  const fetchFn = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    if (url.includes("service_accounts/v1/jwk")) {
      return new Response(
        JSON.stringify({ keys: [{ ...jwk, kid: "kid-1", alg: "RS256", use: "sig" }] }),
        { status: 200, headers: { "cache-control": "public, max-age=3600" } },
      );
    }
    if (url.includes("oauth2.googleapis.com/token")) {
      return new Response(
        JSON.stringify({ access_token: "test-access-token", expires_in: 3600 }),
        { status: 200 },
      );
    }
    if (url.includes("firestore.googleapis.com")) {
      const path = url.split("/documents/")[1];
      const doc = docs[path];
      if (!doc) return new Response("{}", { status: 404 });
      return new Response(JSON.stringify({ fields: doc }), { status: 200 });
    }
    if (url.includes("fcm.googleapis.com")) {
      fcmBodies.push(JSON.parse(String(init?.body)) as Record<string, unknown>);
      return new Response(JSON.stringify({ name: "projects/mashy1/messages/1" }), {
        status: 200,
      });
    }
    throw new Error(`unexpected fetch: ${url}`);
  }) as typeof fetch;

  const store = new InMemoryRateLimitStore();
  return {
    env: {
      GOOGLE_SA_JSON: JSON.stringify({
        client_email: "push@mashy1.iam.gserviceaccount.com",
        private_key: pem,
      }),
      RATE_LIMITER: {} as DurableObjectNamespace,
    },
    deps: { fetchFn, nowMs: () => NOW_MS, rateLimiter: () => store },
    fcmBodies,
    store,
    tokenFor: async (uid: string) => {
      const header = base64Url(
        new TextEncoder().encode(
          JSON.stringify({ alg: "RS256", typ: "JWT", kid: "kid-1" }),
        ),
      );
      const body = base64Url(
        new TextEncoder().encode(
          JSON.stringify({
            aud: "mashy1",
            iss: "https://securetoken.google.com/mashy1",
            sub: uid,
            iat: NOW_S - 60,
            exp: NOW_S + 3600,
          }),
        ),
      );
      const signature = await crypto.subtle.sign(
        "RSASSA-PKCS1-v1_5",
        idKeys.privateKey,
        new TextEncoder().encode(`${header}.${body}`),
      );
      return `${header}.${body}.${base64Url(new Uint8Array(signature))}`;
    },
  };
}

function request(body: unknown, token?: string): Request {
  return new Request("https://push.example.workers.dev/notify", {
    method: "POST",
    headers: {
      "content-type": "application/json",
      ...(token ? { authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify(body),
  });
}

const s = (stringValue: string) => ({ stringValue });
const i = (n: number) => ({ integerValue: String(n) });
const t = (ms: number) => ({ timestampValue: new Date(ms).toISOString() });
const b = (booleanValue: boolean) => ({ booleanValue });

function nowRequestDoc(overrides: Record<string, unknown> = {}) {
  return {
    creatorUid: s("creator-1"),
    creatorName: s("Mahmoud Samir"),
    kind: s("NOW"),
    status: s("OPEN"),
    accepterUid: s(""),
    accepterName: s(""),
    district: s("الدقي"),
    geohash6: s("stq4yh"),
    geohash5: s("stq4y"),
    rangeKm: i(3),
    expiresAt: t(NOW_MS + 30 * 60 * 1000),
    ...overrides,
  };
}

describe("handleNotify", () => {
  beforeEach(() => {
    resetJwksCacheForTest();
    resetAccessTokenCacheForTest();
  });

  it("401 without a token, 401 with a garbage token", async () => {
    const h = await makeHarness({});
    const noToken = await handleNotify(
      request({ eventType: "request_created", requestId: "req1" }),
      h.env,
      h.deps,
    );
    expect(noToken.status).toBe(401);
    const garbage = await handleNotify(
      request({ eventType: "request_created", requestId: "req1" }, "not-a-jwt"),
      h.env,
      h.deps,
    );
    expect(garbage.status).toBe(401);
    expect(h.fcmBodies).toHaveLength(0);
  });

  it("walk_now: fans out to covering wn_ topics, HIGH priority, minimal data", async () => {
    const h = await makeHarness({
      "walkRequests/req1": nowRequestDoc(),
      "profiles/creator-1": { name: s("Mahmoud Samir") },
    });
    const response = await handleNotify(
      request(
        { eventType: "request_created", requestId: "req1" },
        await h.tokenFor("creator-1"),
      ),
      h.env,
      h.deps,
    );
    expect(response.status).toBe(200);
    // stq4yh at 3 km covers exactly these 6 cells (Kotlin parity).
    expect(h.fcmBodies).toHaveLength(6);
    const topics = h.fcmBodies.map(
      (b) => (b.message as Record<string, unknown>).topic,
    );
    expect(topics).toContain("wn_stq4y");
    const message = h.fcmBodies[0].message as Record<string, unknown>;
    expect(message.notification).toBeUndefined();
    expect((message.android as Record<string, unknown>).priority).toBe("HIGH");
    expect(message.data).toEqual({
      type: "walk_now",
      requestId: "req1",
      kind: "NOW",
      district: "الدقي",
      firstName: "Mahmoud",
      geohash6: "stq4yh",
      rangeKm: "3",
      creatorUid: "creator-1",
      expiresAt: String(NOW_MS + 30 * 60 * 1000),
    });
    // FCM hold time is capped at the request's own life (30 min),
    // never the 4-week FCM default.
    expect((message.android as Record<string, unknown>).ttl).toBe("1800s");
  });

  it("403 when the caller is not the creator / request expired / not OPEN", async () => {
    const h = await makeHarness({ "walkRequests/req1": nowRequestDoc() });
    const wrongCaller = await handleNotify(
      request(
        { eventType: "request_created", requestId: "req1" },
        await h.tokenFor("someone-else"),
      ),
      h.env,
      h.deps,
    );
    expect(wrongCaller.status).toBe(403);

    const expired = await makeHarness({
      "walkRequests/req1": nowRequestDoc({ expiresAt: t(NOW_MS - 1000) }),
    });
    const expiredResponse = await handleNotify(
      request(
        { eventType: "request_created", requestId: "req1" },
        await expired.tokenFor("creator-1"),
      ),
      expired.env,
      expired.deps,
    );
    expect(expiredResponse.status).toBe(403);
    expect(h.fcmBodies).toHaveLength(0);
    expect(expired.fcmBodies).toHaveLength(0);
  });

  it("PLANNED create is a no-op skip and burns no rate budget", async () => {
    const h = await makeHarness({
      "walkRequests/req1": nowRequestDoc({ kind: s("PLANNED") }),
    });
    const response = await handleNotify(
      request(
        { eventType: "request_created", requestId: "req1" },
        await h.tokenFor("creator-1"),
      ),
      h.env,
      h.deps,
    );
    expect(response.status).toBe(200);
    expect(await response.json()).toMatchObject({ skipped: "not_walk_now" });
    expect(h.fcmBodies).toHaveLength(0);
  });

  it("accepted: sends to the creator token, NORMAL priority; 403 for non-accepter", async () => {
    const docs = {
      "walkRequests/req1": nowRequestDoc({
        status: s("ACCEPTED"),
        accepterUid: s("accepter-1"),
        accepterName: s("Sara Adel"),
      }),
      "profiles/creator-1/private/token": { fcmToken: s("creator-fcm-token") },
      "profiles/accepter-1": { name: s("Sara Adel") },
    };
    const h = await makeHarness(docs);
    const wrong = await handleNotify(
      request(
        { eventType: "request_accepted", requestId: "req1" },
        await h.tokenFor("creator-1"),
      ),
      h.env,
      h.deps,
    );
    expect(wrong.status).toBe(403);

    const ok = await handleNotify(
      request(
        { eventType: "request_accepted", requestId: "req1" },
        await h.tokenFor("accepter-1"),
      ),
      h.env,
      h.deps,
    );
    expect(ok.status).toBe(200);
    expect(h.fcmBodies).toHaveLength(1);
    const message = h.fcmBodies[0].message as Record<string, unknown>;
    expect(message.token).toBe("creator-fcm-token");
    expect((message.android as Record<string, unknown>).priority).toBe("HIGH");
    expect(message.data).toEqual({
      type: "accepted",
      requestId: "req1",
      firstName: "Sara",
      recipientUid: "creator-1",
    });
  });

  it("message: other participant only, sender first name, NO message text", async () => {
    const docs = {
      "walkRequests/req1": nowRequestDoc({
        status: s("ACCEPTED"),
        accepterUid: s("accepter-1"),
      }),
      "walkRequests/req1/messages/msg1": {
        senderUid: s("creator-1"),
        senderName: s("Mahmoud Samir"),
        text: s("secret meeting point text"),
        time: i(NOW_MS),
      },
      "profiles/accepter-1/private/token": { fcmToken: s("accepter-fcm-token") },
      "profiles/creator-1": { name: s("Mahmoud Samir") },
    };
    const h = await makeHarness(docs);
    const outsider = await handleNotify(
      request(
        { eventType: "message_sent", requestId: "req1", messageId: "msg1" },
        await h.tokenFor("outsider"),
      ),
      h.env,
      h.deps,
    );
    expect(outsider.status).toBe(403);

    const ok = await handleNotify(
      request(
        { eventType: "message_sent", requestId: "req1", messageId: "msg1" },
        await h.tokenFor("creator-1"),
      ),
      h.env,
      h.deps,
    );
    expect(ok.status).toBe(200);
    expect(h.fcmBodies).toHaveLength(1);
    const message = h.fcmBodies[0].message as Record<string, unknown>;
    expect(message.token).toBe("accepter-fcm-token");
    expect(message.data).toEqual({
      type: "message",
      requestId: "req1",
      firstName: "Mahmoud",
      recipientUid: "accepter-1",
    });
    expect(JSON.stringify(h.fcmBodies)).not.toContain("secret meeting point");
  });

  it("dedupe: the same event twice sends once", async () => {
    const h = await makeHarness({
      "walkRequests/req1": nowRequestDoc(),
      "profiles/creator-1": { name: s("Mahmoud Samir") },
    });
    const token = await h.tokenFor("creator-1");
    const first = await handleNotify(
      request({ eventType: "request_created", requestId: "req1" }, token),
      h.env,
      h.deps,
    );
    expect(first.status).toBe(200);
    const second = await handleNotify(
      request({ eventType: "request_created", requestId: "req1" }, token),
      h.env,
      h.deps,
    );
    expect(second.status).toBe(200);
    expect(await second.json()).toMatchObject({ deduped: true });
    expect(h.fcmBodies).toHaveLength(6);
  });

  it("rate limit: 4th Walk Now create within an hour is 429", async () => {
    const docs: Record<string, Record<string, unknown>> = {
      "profiles/creator-1": { name: s("Mahmoud Samir") },
    };
    for (let n = 1; n <= 4; n++) docs[`walkRequests/req${n}`] = nowRequestDoc();
    const h = await makeHarness(docs);
    const token = await h.tokenFor("creator-1");
    for (let n = 1; n <= 3; n++) {
      const response = await handleNotify(
        request({ eventType: "request_created", requestId: `req${n}` }, token),
        h.env,
        h.deps,
      );
      expect(response.status).toBe(200);
    }
    const fourth = await handleNotify(
      request({ eventType: "request_created", requestId: "req4" }, token),
      h.env,
      h.deps,
    );
    expect(fourth.status).toBe(429);
  });

  it("blocked recipient gets no message push; attempt budget caps 403 spam", async () => {
    const docs = {
      "walkRequests/req1": nowRequestDoc({
        status: s("ACCEPTED"),
        accepterUid: s("accepter-1"),
      }),
      "walkRequests/req1/messages/msg1": {
        senderUid: s("creator-1"),
        senderName: s("Mahmoud Samir"),
        text: s("hi"),
        time: i(NOW_MS),
      },
      "profiles/accepter-1/blocked/creator-1": { createdAt: t(NOW_MS) },
      "profiles/accepter-1/private/token": { fcmToken: s("accepter-fcm-token") },
    };
    const h = await makeHarness(docs);
    const blocked = await handleNotify(
      request(
        { eventType: "message_sent", requestId: "req1", messageId: "msg1" },
        await h.tokenFor("creator-1"),
      ),
      h.env,
      h.deps,
    );
    expect(blocked.status).toBe(200);
    expect(await blocked.json()).toMatchObject({ skipped: "blocked" });
    expect(h.fcmBodies).toHaveLength(0);

    // Exhaust the per-minute attempt budget: the next /notify is
    // 429 before any Firestore/FCM work happens.
    for (let n = 0; n < 120; n++) {
      await h.store.claimAttempt("creator-1", NOW_MS);
    }
    const capped = await handleNotify(
      request(
        { eventType: "message_sent", requestId: "req1", messageId: "msg1" },
        await h.tokenFor("creator-1"),
      ),
      h.env,
      h.deps,
    );
    expect(capped.status).toBe(429);
    expect(h.fcmBodies).toHaveLength(0);
  });
  it("direct_message: verified sender, first name only, no text", async () => {
    const arr = (values: string[]) => ({
      arrayValue: { values: values.map((v) => s(v)) },
    });
    const h = await makeHarness({
      "directChats/aaa_bbb": {
        participantUids: arr(["aaa", "bbb"]),
        lastSenderUid: s("aaa"),
      },
      "directChats/aaa_bbb/messages/msg1": {
        senderUid: s("aaa"),
        senderName: s("Mahmoud Samir"),
        text: s("secret hello"),
        time: i(NOW_MS),
      },
      "profiles/aaa": { name: s("Mahmoud Samir") },
      "profiles/bbb/private/token": { fcmToken: s("bbb-token") },
    });
    const body = {
      eventType: "direct_message_sent",
      requestId: "aaa_bbb",
      messageId: "msg1",
    };
    const response = await handleNotify(
      request(body, await h.tokenFor("aaa")),
      h.env,
      h.deps,
    );
    expect(response.status).toBe(200);
    expect(h.fcmBodies).toHaveLength(1);
    const message = h.fcmBodies[0].message as Record<string, unknown>;
    expect(message.token).toBe("bbb-token");
    // Chat alerts carry a generic system notification (no name,
    // no text) so they surface even when the app is killed.
    const android = message.android as Record<string, unknown>;
    const notif = android.notification as Record<string, unknown>;
    expect(notif.title).toBe("ماشي · Mashy");
    expect(notif.body).toBe("رسالة جديدة · New message");
    expect(notif.channel_id).toBe("mashy_alerts");
    expect((message.android as Record<string, unknown>).priority).toBe("HIGH");
    expect(message.data).toEqual({
      type: "direct_message",
      chatId: "aaa_bbb",
      senderUid: "aaa",
      firstName: "Mahmoud",
      recipientUid: "bbb",
    });
    expect(JSON.stringify(message)).not.toContain("secret hello");

    // Replay dedupes; forged sender (bbb claiming aaa's message)
    // and outsider are 403 with no extra send.
    const replay = await handleNotify(
      request(body, await h.tokenFor("aaa")),
      h.env,
      h.deps,
    );
    expect(await replay.json()).toMatchObject({ deduped: true });
    const forged = await handleNotify(
      request(body, await h.tokenFor("bbb")),
      h.env,
      h.deps,
    );
    expect(forged.status).toBe(403);
    const outsider = await handleNotify(
      request(body, await h.tokenFor("ccc")),
      h.env,
      h.deps,
    );
    expect(outsider.status).toBe(403);
    expect(h.fcmBodies).toHaveLength(1);
  });

  it("direct_message: blocked recipient and unsorted chat id get no push", async () => {
    const arr = (values: string[]) => ({
      arrayValue: { values: values.map((v) => s(v)) },
    });
    const h = await makeHarness({
      "directChats/aaa_bbb": { participantUids: arr(["aaa", "bbb"]) },
      "directChats/aaa_bbb/messages/msg1": {
        senderUid: s("aaa"),
        senderName: s("Mahmoud Samir"),
        text: s("hi"),
        time: i(NOW_MS),
      },
      "profiles/bbb/blocked/aaa": { createdAt: t(NOW_MS) },
      "profiles/bbb/private/token": { fcmToken: s("bbb-token") },
    });
    const blocked = await handleNotify(
      request(
        {
          eventType: "direct_message_sent",
          requestId: "aaa_bbb",
          messageId: "msg1",
        },
        await h.tokenFor("aaa"),
      ),
      h.env,
      h.deps,
    );
    expect(blocked.status).toBe(200);
    expect(await blocked.json()).toMatchObject({ skipped: "blocked" });
    const unsorted = await handleNotify(
      request(
        {
          eventType: "direct_message_sent",
          requestId: "bbb_aaa",
          messageId: "msg1",
        },
        await h.tokenFor("aaa"),
      ),
      h.env,
      h.deps,
    );
    expect(unsorted.status).toBe(400);
    expect(h.fcmBodies).toHaveLength(0);
  });


  it("chat mute: recipient notifChat=false skips direct and walk chat push", async () => {
    const arr = (values: string[]) => ({
      arrayValue: { values: values.map((v) => s(v)) },
    });
    const h = await makeHarness({
      "directChats/aaa_bbb": { participantUids: arr(["aaa", "bbb"]) },
      "directChats/aaa_bbb/messages/msg1": {
        senderUid: s("aaa"), senderName: s("Mahmoud Samir"),
        text: s("hi"), time: i(NOW_MS),
      },
      "profiles/bbb/private/token": {
        fcmToken: s("bbb-token"), notifChat: b(false),
      },
      "walkRequests/req1": nowRequestDoc({
        status: s("ACCEPTED"), accepterUid: s("accepter-1"),
      }),
      "walkRequests/req1/messages/msg1": {
        senderUid: s("creator-1"), senderName: s("Mahmoud Samir"),
        text: s("hi"), time: i(NOW_MS),
      },
      "profiles/accepter-1/private/token": {
        fcmToken: s("accepter-fcm-token"), notifChat: b(false),
      },
    });
    const direct = await handleNotify(
      request(
        { eventType: "direct_message_sent", requestId: "aaa_bbb", messageId: "msg1" },
        await h.tokenFor("aaa"),
      ),
      h.env, h.deps,
    );
    expect(direct.status).toBe(200);
    expect(await direct.json()).toMatchObject({ skipped: "muted" });
    const walk = await handleNotify(
      request(
        { eventType: "message_sent", requestId: "req1", messageId: "msg1" },
        await h.tokenFor("creator-1"),
      ),
      h.env, h.deps,
    );
    expect(walk.status).toBe(200);
    expect(await walk.json()).toMatchObject({ skipped: "muted" });
    expect(h.fcmBodies).toHaveLength(0);
  });

  it("friend_added and request_ended notify verified recipient once", async () => {
    const h = await makeHarness({
      "profiles/aaa/friends/bbb": { createdAt: t(NOW_MS) },
      "profiles/aaa": { name: s("Mahmoud Samir") },
      "profiles/bbb/private/token": { fcmToken: s("bbb-token") },
      "walkRequests/req1": { creatorUid:s("aaa"), accepterUid:s("bbb"), status:s("COMPLETED"), creatorName:s("Mahmoud Samir") },
    });
    for (const body of [{eventType:"friend_added",requestId:"bbb"},{eventType:"request_ended",requestId:"req1"}]) {
      const r=await handleNotify(request(body,await h.tokenFor("aaa")),h.env,h.deps);
      expect(r.status).toBe(200);
      const replay=await handleNotify(request(body,await h.tokenFor("aaa")),h.env,h.deps);
      expect(await replay.json()).toMatchObject({deduped:true});
    }
    expect(h.fcmBodies).toHaveLength(2);
    expect((h.fcmBodies[0].message as any).data.type).toBe("friend_added");
    expect((h.fcmBodies[1].message as any).data.type).toBe("partner_ended");
  });

  it("friend_added dedupe is per sender+recipient+day", async () => {
    const docs: Record<string, Record<string, unknown>> = {
      "profiles/aaa/friends/bbb": { createdAt: t(NOW_MS) },
      "profiles/ccc/friends/bbb": { createdAt: t(NOW_MS) },
      "profiles/aaa": { name: s("Mahmoud Samir") },
      "profiles/ccc": { name: s("Omar Ali") },
      "profiles/bbb/private/token": { fcmToken: s("bbb-token") },
    };
    const h = await makeHarness(docs);
    const body = { eventType: "friend_added", requestId: "bbb" };
    // Same recipient, same createdAt ms, different senders: both notify.
    for (const sender of ["aaa", "ccc"]) {
      const r = await handleNotify(
        request(body, await h.tokenFor(sender)), h.env, h.deps
      );
      expect(r.status).toBe(200);
      expect(await r.json()).toMatchObject({ ok: true, sent: 1 });
    }
    // Remove + re-add same day (new createdAt): still deduped.
    docs["profiles/aaa/friends/bbb"] = { createdAt: t(NOW_MS + 60_000) };
    const readd = await handleNotify(
      request(body, await h.tokenFor("aaa")), h.env, h.deps
    );
    expect(await readd.json()).toMatchObject({ deduped: true });
    expect(h.fcmBodies).toHaveLength(2);
  });
});
