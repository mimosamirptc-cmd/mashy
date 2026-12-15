// BP: POST /notify — the Worker's only route.
//
// Trust model (plan 4-B): the phone sends an event type + document
// ids + its Firebase ID token, and NOTHING else is believed. The
// token proves who is calling (401 when invalid); Firestore — read
// with the read-only service account — proves the event is real
// and the caller is the right person (403 when not). Names,
// district, range and recipient all come from Firestore documents.
//
// Payloads are data-only and minimal:
// - walk_now: requestId, kind, district, firstName, geohash6,
//   rangeKm, creatorUid, expiresAt. The geohash6 cell
//   (~1.1 x 0.6 km) and creatorUid are already on the public
//   request document every signed-in user can read; the receiving
//   phone needs the cell to drop pushes outside rangeKm (topic
//   fan-out is deliberately over-inclusive), creatorUid to drop
//   its OWN request and requests from people it blocked, and
//   expiresAt to drop a push FCM held past the request's life.
//   No finer location exists anywhere in the system to leak.
// - accepted: requestId, firstName (the accepter's), recipientUid.
// - message: requestId, firstName (the sender's), recipientUid —
//   never the message text; the app fetches it when opened.
// recipientUid lets the phone drop a push that landed on a device
// now signed in as someone else (stale token after sign-out /
// account switch) instead of showing another account's alert.
import { CONFIG, type EventType } from "./config";
import { AuthError, verifyIdToken } from "./auth";
import { getAccessToken } from "./googleAuth";
import {
  booleanField,
  districtOf,
  firstNameOf,
  getDocument,
  numberField,
  stringArrayField,
  stringField,
} from "./firestore";
import { sendDataMessage, type FcmResult } from "./fcm";
import { cellsCoveringRadius, isValidGeohash } from "./geohash";
import type { RateLimitStore } from "./rateLimit";

export interface Env {
  GOOGLE_SA_JSON: string;
  RATE_LIMITER: DurableObjectNamespace;
}

export interface HandlerDeps {
  fetchFn: typeof fetch;
  nowMs: () => number;
  rateLimiter: (env: Env) => RateLimitStore;
}

const defaultDeps: HandlerDeps = {
  fetchFn: fetch,
  nowMs: () => Date.now(),
  rateLimiter: (env) =>
    env.RATE_LIMITER.get(env.RATE_LIMITER.idFromName("global")) as unknown as RateLimitStore,
};

const ID_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;
const EVENT_TYPES: EventType[] = [
  "request_created",
  "request_accepted",
  "message_sent",
  "direct_message_sent",
  "friend_added",
  "request_ended",
];
// Direct chat id = two uids joined by "_", sorted. Each uid uses
// the same charset/length as other ids.
const DIRECT_CHAT_ID_PATTERN =
  /^([A-Za-z0-9-]{1,128})_([A-Za-z0-9-]{1,128})$/;
// The legit body is ~80 bytes of ids; cap before parsing.
const MAX_BODY_BYTES = 4096;
// FCM hold time for accept/message pushes to an offline phone.
const TOKEN_PUSH_TTL_SECONDS = 24 * 60 * 60;

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json" },
  });
}

interface NotifyBody {
  eventType: EventType;
  requestId: string;
  messageId?: string;
}

function parseBody(raw: unknown): NotifyBody | null {
  if (typeof raw !== "object" || raw === null) return null;
  const body = raw as Record<string, unknown>;
  if (!EVENT_TYPES.includes(body.eventType as EventType)) return null;
  if (typeof body.requestId !== "string") return null;
  if (body.eventType === "direct_message_sent") {
    const match = DIRECT_CHAT_ID_PATTERN.exec(body.requestId);
    // Sorted pair, distinct participants — same shape rules enforce.
    if (!match || match[1] >= match[2]) return null;
  } else if (!ID_PATTERN.test(body.requestId)) {
    return null;
  }
  const parsed: NotifyBody = {
    eventType: body.eventType as EventType,
    requestId: body.requestId,
  };
  if (
    parsed.eventType === "message_sent" ||
    parsed.eventType === "direct_message_sent"
  ) {
    if (typeof body.messageId !== "string" || !ID_PATTERN.test(body.messageId)) return null;
    parsed.messageId = body.messageId;
  }
  return parsed;
}

export async function handleNotify(
  request: Request,
  env: Env,
  deps: HandlerDeps = defaultDeps,
): Promise<Response> {
  const url = new URL(request.url);
  if (url.pathname !== "/notify") return json(404, { error: "not_found" });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  const authorization = request.headers.get("authorization") ?? "";
  const bearer = /^Bearer ([A-Za-z0-9._-]+)$/i.exec(authorization.trim());
  if (!bearer) return json(401, { error: "missing_token" });
  const token = bearer[1];

  const nowMs = deps.nowMs();
  let uid: string;
  try {
    uid = (await verifyIdToken(token, deps.fetchFn, nowMs)).uid;
  } catch (error) {
    if (error instanceof AuthError) return json(401, { error: "invalid_token" });
    throw error;
  }

  let body: NotifyBody | null;
  try {
    const text = await request.text();
    body = text.length > MAX_BODY_BYTES ? null : parseBody(JSON.parse(text));
  } catch {
    body = null;
  }
  if (!body) return json(400, { error: "bad_request" });

  const store = deps.rateLimiter(env);
  // Attempt budget BEFORE any Firestore read: a valid account
  // spamming wrong ids must not burn the Spark read quota with
  // unlimited 403s that never reach the event rate limits.
  if (!(await store.claimAttempt(uid, nowMs))) {
    return json(429, { error: "rate_limited", limit: "attempt" });
  }

  const accessToken = await getAccessToken(env.GOOGLE_SA_JSON, deps.fetchFn, nowMs);

  const requestDoc =
    body.eventType === "direct_message_sent" || body.eventType === "friend_added"
      ? null
      : await getDocument(
          `walkRequests/${body.requestId}`,
          accessToken,
          deps.fetchFn,
        );
  if (body.eventType !== "direct_message_sent" && body.eventType !== "friend_added" && !requestDoc) {
    return json(403, { error: "request_not_found" });
  }
  // Non-direct branches read req; direct branch never touches it.
  const req = requestDoc ?? {};

  // Resolve + authorise the event against Firestore truth, and
  // build the send plan. Nothing is claimed or sent before this
  // passes, so a wrong caller consumes no event rate budget.
  let targets: Array<{ topic: string } | { token: string }>;
  let data: Record<string, string>;
  let highPriority = false;
  let ttlSeconds = TOKEN_PUSH_TTL_SECONDS;

  if (body.eventType === "request_created") {
    if (stringField(req, "creatorUid") !== uid) {
      return json(403, { error: "not_creator" });
    }
    if (stringField(req, "status") !== "OPEN") {
      return json(403, { error: "not_open" });
    }
    const expiresAt = numberField(req, "expiresAt");
    if (expiresAt === null || expiresAt <= nowMs) {
      return json(403, { error: "expired" });
    }
    // Only Walk Now pushes to nearby topics. A PLANNED request is
    // discovered in-app; claiming dedupe/rate for it would burn
    // the creator's Walk Now budget, so it is a clean no-op.
    if (stringField(req, "kind") !== "NOW") {
      return json(200, { ok: true, skipped: "not_walk_now" });
    }
    const geohash6 = stringField(req, "geohash6").toLowerCase();
    if (geohash6.length !== 6 || !isValidGeohash(geohash6)) {
      return json(403, { error: "bad_geohash" });
    }
    const rawRange = numberField(req, "rangeKm");
    const rangeKm = Math.max(
      CONFIG.walkNowRangeKm.min,
      Math.min(
        CONFIG.walkNowRangeKm.max,
        rawRange !== null && Number.isFinite(rawRange)
          ? rawRange
          : CONFIG.walkNowRangeKm.min,
      ),
    );
    const firstName = await firstNameOf(
      uid,
      stringField(req, "creatorName"),
      accessToken,
      deps.fetchFn,
    );
    targets = cellsCoveringRadius(geohash6, rangeKm).map((cell) => ({
      topic: `wn_${cell}`,
    }));
    data = {
      type: "walk_now",
      requestId: body.requestId,
      kind: "NOW",
      district: districtOf(req),
      firstName,
      geohash6,
      rangeKm: String(rangeKm),
      creatorUid: uid,
      expiresAt: String(Math.floor(expiresAt)),
    };
    highPriority = true;
    // FCM may hold the push only until the request itself expires.
    ttlSeconds = Math.min(1800, Math.max(0, Math.floor((expiresAt - nowMs) / 1000)));
  } else if (body.eventType === "request_accepted") {
    if (stringField(req, "accepterUid") !== uid) {
      return json(403, { error: "not_accepter" });
    }
    if (stringField(req, "status") !== "ACCEPTED") {
      return json(403, { error: "not_accepted" });
    }
    // A delayed notify after the walk window (expiresAt covers
    // NOW +30 min and PLANNED slot+duration+30) is a stale alert.
    const expiresAt = numberField(req, "expiresAt");
    if (expiresAt !== null && expiresAt <= nowMs) {
      return json(403, { error: "expired" });
    }
    const creatorUid = stringField(req, "creatorUid");
    if (!ID_PATTERN.test(creatorUid) || creatorUid === uid) {
      return json(200, { ok: true, skipped: "no_recipient" });
    }
    // Blocked after accepting: the creator's block governs their
    // notifications (rules already refuse accept-while-blocked).
    const blockDoc = await getDocument(
      `profiles/${creatorUid}/blocked/${uid}`,
      accessToken,
      deps.fetchFn,
    );
    if (blockDoc) return json(200, { ok: true, skipped: "blocked" });
    const tokenDoc = await getDocument(
      `profiles/${creatorUid}/private/token`,
      accessToken,
      deps.fetchFn,
    );
    const recipientToken = tokenDoc ? stringField(tokenDoc, "fcmToken") : "";
    if (!recipientToken) return json(200, { ok: true, skipped: "no_recipient_token" });
    const firstName = await firstNameOf(
      uid,
      stringField(req, "accepterName"),
      accessToken,
      deps.fetchFn,
    );
    targets = [{ token: recipientToken }];
    data = {
      type: "accepted",
      requestId: body.requestId,
      firstName,
      recipientUid: creatorUid,
    };
  } else if (body.eventType === "friend_added" || body.eventType === "request_ended") {
    let otherUid = ""; let fallbackName = "";
    if (body.eventType === "friend_added") {
      otherUid = body.requestId;
      if (otherUid === uid) return json(403, { error: "self_friend" });
      const friendDoc = await getDocument(`profiles/${uid}/friends/${otherUid}`, accessToken, deps.fetchFn);
      if (!friendDoc) return json(403, { error: "friend_not_found" });
      const createdAt = numberField(friendDoc, "createdAt");
      if (createdAt === null || createdAt > nowMs + 5*60*1000 || nowMs-createdAt > 7*24*60*60*1000) return json(403,{error:"stale_friend"});
      // Dedupe per sender+recipient+day: the old key
      // (recipient+createdAt) omitted the sender, so two people
      // adding the same person in the same millisecond collided,
      // while remove + re-add spam re-notified every time. One
      // friend-added push per pair per day; a genuine re-add on a
      // later day can notify again.
      const day = Math.floor(nowMs / (24 * 60 * 60 * 1000));
      body.messageId = `${uid}-${otherUid}-${day}`;
    } else {
      const creatorUid = stringField(req,"creatorUid"), accepterUid = stringField(req,"accepterUid");
      if (uid !== creatorUid && uid !== accepterUid) return json(403,{error:"not_participant"});
      const status = stringField(req,"status");
      if (status !== "COMPLETED" && status !== "CANCELLED") return json(403,{error:"not_ended"});
      otherUid = uid === creatorUid ? accepterUid : creatorUid;
      fallbackName = uid === creatorUid ? stringField(req,"creatorName") : stringField(req,"accepterName");
      body.messageId = status;
    }
    if (!ID_PATTERN.test(otherUid) || otherUid === uid) return json(200,{ok:true,skipped:"no_recipient"});
    if (await getDocument(`profiles/${otherUid}/blocked/${uid}`,accessToken,deps.fetchFn)) return json(200,{ok:true,skipped:"blocked"});
    const tokenDoc = await getDocument(`profiles/${otherUid}/private/token`,accessToken,deps.fetchFn);
    const recipientToken = tokenDoc ? stringField(tokenDoc,"fcmToken") : "";
    if (!recipientToken) return json(200,{ok:true,skipped:"no_recipient_token"});
    targets=[{token:recipientToken}];
    data={type:body.eventType==="friend_added"?"friend_added":"partner_ended",requestId:body.requestId,senderUid:uid,firstName:await firstNameOf(uid,fallbackName,accessToken,deps.fetchFn),recipientUid:otherUid};
  } else if (body.eventType === "direct_message_sent") {
    // requestId carries the direct chat id (sorted uid pair).
    const chatDoc = await getDocument(
      `directChats/${body.requestId}`,
      accessToken,
      deps.fetchFn,
    );
    if (!chatDoc) return json(403, { error: "chat_not_found" });
    const participants = stringArrayField(chatDoc, "participantUids");
    const [firstUid, secondUid] = body.requestId.split("_");
    if (
      participants.length !== 2 ||
      participants[0] !== firstUid ||
      participants[1] !== secondUid ||
      (uid !== firstUid && uid !== secondUid)
    ) {
      return json(403, { error: "not_participant" });
    }
    const messageDoc = await getDocument(
      `directChats/${body.requestId}/messages/${body.messageId}`,
      accessToken,
      deps.fetchFn,
    );
    if (!messageDoc) return json(403, { error: "message_not_found" });
    if (stringField(messageDoc, "senderUid") !== uid) {
      return json(403, { error: "not_sender" });
    }
    const otherUid = uid === firstUid ? secondUid : firstUid;
    const blockDoc = await getDocument(
      `profiles/${otherUid}/blocked/${uid}`,
      accessToken,
      deps.fetchFn,
    );
    if (blockDoc) return json(200, { ok: true, skipped: "blocked" });
    const tokenDoc = await getDocument(
      `profiles/${otherUid}/private/token`,
      accessToken,
      deps.fetchFn,
    );
    const recipientToken = tokenDoc ? stringField(tokenDoc, "fcmToken") : "";
    if (!recipientToken) {
      return json(200, { ok: true, skipped: "no_recipient_token" });
    }
    // Recipient muted chat notifications: skip server-side. The
    // system-displayed payload below bypasses the phone's local
    // mute check when the app is killed, so the recipient's synced
    // preference on their private token doc governs. Absent field
    // (older app) defaults to enabled, matching the app default.
    if (tokenDoc && booleanField(tokenDoc, "notifChat") === false) {
      return json(200, { ok: true, skipped: "muted" });
    }
    const firstName = await firstNameOf(
      uid,
      stringField(messageDoc, "senderName"),
      accessToken,
      deps.fetchFn,
    );
    targets = [{ token: recipientToken }];
    // First name + sender uid only — never the message text. The
    // phone opens direct:<senderUid> and loads text from Firestore.
    data = {
      type: "direct_message",
      chatId: body.requestId,
      senderUid: uid,
      firstName,
      recipientUid: otherUid,
    };
  } else {
    // message_sent
    const creatorUid = stringField(req, "creatorUid");
    const accepterUid = stringField(req, "accepterUid");
    if (uid !== creatorUid && uid !== accepterUid) {
      return json(403, { error: "not_participant" });
    }
    const messageDoc = await getDocument(
      `walkRequests/${body.requestId}/messages/${body.messageId}`,
      accessToken,
      deps.fetchFn,
    );
    if (!messageDoc) return json(403, { error: "message_not_found" });
    if (stringField(messageDoc, "senderUid") !== uid) {
      return json(403, { error: "not_sender" });
    }
    const otherUid = uid === creatorUid ? accepterUid : creatorUid;
    if (!ID_PATTERN.test(otherUid) || otherUid === uid) {
      return json(200, { ok: true, skipped: "no_recipient" });
    }
    // The recipient blocked the sender (possibly after the walk
    // was accepted): no push. The message itself is governed by
    // Firestore rules / in-app block hiding, not by this Worker.
    const blockDoc = await getDocument(
      `profiles/${otherUid}/blocked/${uid}`,
      accessToken,
      deps.fetchFn,
    );
    if (blockDoc) return json(200, { ok: true, skipped: "blocked" });
    const tokenDoc = await getDocument(
      `profiles/${otherUid}/private/token`,
      accessToken,
      deps.fetchFn,
    );
    const recipientToken = tokenDoc ? stringField(tokenDoc, "fcmToken") : "";
    if (!recipientToken) return json(200, { ok: true, skipped: "no_recipient_token" });
    // Recipient muted chat notifications: skip server-side (see the
    // direct-chat branch — the system payload bypasses the local
    // mute check when the app is killed).
    if (tokenDoc && booleanField(tokenDoc, "notifChat") === false) {
      return json(200, { ok: true, skipped: "muted" });
    }
    const firstName = await firstNameOf(
      uid,
      stringField(messageDoc, "senderName"),
      accessToken,
      deps.fetchFn,
    );
    targets = [{ token: recipientToken }];
    // First name only — the message text never rides the push.
    data = {
      type: "message",
      requestId: body.requestId,
      firstName,
      recipientUid: otherUid,
    };
  }

  // Chat/accept/friend/ended alerts are user-visible and time-sensitive:
  // data-only NORMAL messages can sit in Doze and never wake a killed app.
  if (body.eventType !== "request_created") highPriority = true;
  const docId =
    body.messageId
      ? body.messageId
      : body.requestId;
  const claim = await store.claim({
    eventType: body.eventType,
    uid,
    docId,
    requestId: body.requestId,
    nowMs,
  });
  if (claim.outcome === "duplicate") return json(200, { ok: true, deduped: true });
  if (claim.outcome === "rate_limited") {
    return json(429, { error: "rate_limited", limit: claim.limit });
  }

  // Topic fan-out in parallel: up to ~10 cells, sequential sends
  // would stack FCM round-trips inside the request.
  const isChatAlert =
    body.eventType === "direct_message_sent" ||
    body.eventType === "message_sent";
  const results: FcmResult[] = await Promise.all(
    targets.map((target) =>
      sendDataMessage(
        target,
        data,
        highPriority,
        accessToken,
        deps.fetchFn,
        ttlSeconds,
        body.eventType === "direct_message_sent"
          ? `mashy_direct_message_${uid}`
          : `mashy_${data.type}_${body.requestId}`,
        // Generic bilingual text only — never the sender name or
        // message text in a system-displayed payload.
        isChatAlert
          ? {
              title: "ماشي · Mashy",
              body: "رسالة جديدة · New message",
              tag:
                body.eventType === "direct_message_sent"
                  ? `mashy_direct_${uid}`
                  : `mashy_chat_${body.requestId}`,
            }
          : undefined,
      ),
    ),
  );
  console.log(
    `notify event=${body.eventType} request=${body.requestId} ` +
      `targets=${targets.length} sent=${results.filter((r) => r.ok).length}`,
  );
  const sent = results.filter((r) => r.ok).length;
  for (const result of results) {
    if (!result.ok) {
      console.log(
        `FCM send failed: HTTP ${result.status} ${result.errorCode || "unknown"}` +
          ` event=${body.eventType} request=${body.requestId}`,
      );
    }
  }
  if (sent === 0) {
    // Total failure: release the dedupe claim so the client's one
    // retry can actually re-send. Rate counts stay (anti-abuse),
    // so retry spam is bounded by the event limits.
    await store.releaseDedupe(body.eventType, body.requestId, docId);
    return json(502, { error: "fcm_failed" });
  }
  // Partial topic failure keeps the claim: releasing it would
  // re-alert every cell that already got the push on retry.
  return json(200, { ok: true, sent, targets: targets.length });
}
