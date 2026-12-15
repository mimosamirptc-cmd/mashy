// BP: rate-limit + dedupe policy (pure, unit-tested) and the
// storage contract the SQLite Durable Object implements. KV was
// rejected for this: the free plan allows only 1,000 KV writes a
// day, while a SQLite-backed Durable Object allows 100,000 row
// writes a day (plan 4-B). One global DO instance serialises every
// claim, so check-and-record is atomic without transactions.
import { CONFIG, type EventType } from "./config";

export interface ClaimRequest {
  eventType: EventType;
  uid: string;
  /** requestId, or messageId for message_sent (dedupe docId). */
  docId: string;
  /** requestId — scopes the per-request message limit. */
  requestId: string;
  nowMs: number;
}

export type ClaimResult =
  | { outcome: "claimed" }
  | { outcome: "duplicate" }
  | { outcome: "rate_limited"; limit: string };

/** Implemented by the Durable Object (SQLite) and by test fakes. */
export interface RateLimitStore {
  claim(request: ClaimRequest): Promise<ClaimResult>;
  /**
   * Count one /notify attempt for this uid BEFORE any Firestore
   * read; false = attempt budget exhausted (429). Bounds 403-spam
   * quota burn by a single valid account.
   */
  claimAttempt(uid: string, nowMs: number): Promise<boolean>;
  /** Undo a dedupe claim after a total send failure (rate counts stay). */
  releaseDedupe(eventType: EventType, requestId: string, docId: string): Promise<void>;
}

export interface CounterRule {
  key: string;
  limit: number;
  /** Bucket end (epoch ms); the counter row may be dropped after it. */
  expiresAtMs: number;
  label: string;
}

const HOUR_MS = 60 * 60 * 1000;
const DAY_MS = 24 * HOUR_MS;
const MINUTE_MS = 60 * 1000;

function bucketStart(nowMs: number, sizeMs: number): number {
  return Math.floor(nowMs / sizeMs) * sizeMs;
}

/** The counter rules one event must pass, from CONFIG.limits. */
export function counterRulesFor(request: ClaimRequest): CounterRule[] {
  const { limits } = CONFIG;
  const hour = bucketStart(request.nowMs, HOUR_MS);
  const day = bucketStart(request.nowMs, DAY_MS);
  const minute = bucketStart(request.nowMs, MINUTE_MS);
  switch (request.eventType) {
    case "request_created":
      return [
        {
          key: `created:h:${request.uid}:${hour}`,
          limit: limits.requestCreatedPerHour,
          expiresAtMs: hour + HOUR_MS,
          label: "request_created/hour",
        },
        {
          key: `created:d:${request.uid}:${day}`,
          limit: limits.requestCreatedPerDay,
          expiresAtMs: day + DAY_MS,
          label: "request_created/day",
        },
      ];
    case "request_accepted":
      return [
        {
          key: `accepted:d:${request.uid}:${day}`,
          limit: limits.requestAcceptedPerDay,
          expiresAtMs: day + DAY_MS,
          label: "request_accepted/day",
        },
      ];
    case "friend_added":
      return [{key:`friend:d:${request.uid}:${day}`,limit:limits.friendAddedPerDay,expiresAtMs:day+DAY_MS,label:"friend_added/day"}];
    case "request_ended":
      return [{key:`ended:d:${request.uid}:${day}`,limit:limits.requestEndedPerDay,expiresAtMs:day+DAY_MS,label:"request_ended/day"}];
    case "message_sent":
    case "direct_message_sent":
      // Same budgets; requestId scopes per conversation (walk
      // request id or direct chat id).
      return [
        {
          key: `message:m:${request.uid}:${request.requestId}:${minute}`,
          limit: limits.messagePerMinutePerRequest,
          expiresAtMs: minute + MINUTE_MS,
          label: "message_sent/minute/request",
        },
        {
          key: `message:d:${request.uid}:${day}`,
          limit: limits.messagePerDay,
          expiresAtMs: day + DAY_MS,
          label: "message_sent/day",
        },
      ];
  }
}

/**
 * Dedupe identity. requestId is part of the key: a messageId is
 * only unique inside its request's subcollection, so keying on
 * messageId alone would let one request's message suppress (or be
 * suppressed by) a same-id message in another request.
 */
export function dedupeKey(eventType: EventType, requestId: string, docId: string): string {
  return `${eventType}:${requestId}:${docId}`;
}

/** Counter rules for the overall per-uid attempt budget. */
export function attemptRulesFor(uid: string, nowMs: number): CounterRule[] {
  const { limits } = CONFIG;
  const minute = bucketStart(nowMs, MINUTE_MS);
  const day = bucketStart(nowMs, DAY_MS);
  return [
    {
      key: `attempt:m:${uid}:${minute}`,
      limit: limits.attemptsPerMinute,
      expiresAtMs: minute + MINUTE_MS,
      label: "attempt/minute",
    },
    {
      key: `attempt:d:${uid}:${day}`,
      limit: limits.attemptsPerDay,
      expiresAtMs: day + DAY_MS,
      label: "attempt/day",
    },
  ];
}

/**
 * In-memory store with the same semantics as the Durable Object.
 * Used by unit tests; production always goes through SQLite.
 */
export class InMemoryRateLimitStore implements RateLimitStore {
  private counters = new Map<string, number>();
  private deduped = new Set<string>();

  async claimAttempt(uid: string, nowMs: number): Promise<boolean> {
    const rules = attemptRulesFor(uid, nowMs);
    for (const rule of rules) {
      if ((this.counters.get(rule.key) ?? 0) >= rule.limit) return false;
    }
    for (const rule of rules) {
      this.counters.set(rule.key, (this.counters.get(rule.key) ?? 0) + 1);
    }
    return true;
  }

  async claim(request: ClaimRequest): Promise<ClaimResult> {
    const key = dedupeKey(request.eventType, request.requestId, request.docId);
    if (this.deduped.has(key)) return { outcome: "duplicate" };
    const rules = counterRulesFor(request);
    for (const rule of rules) {
      if ((this.counters.get(rule.key) ?? 0) >= rule.limit) {
        return { outcome: "rate_limited", limit: rule.label };
      }
    }
    for (const rule of rules) {
      this.counters.set(rule.key, (this.counters.get(rule.key) ?? 0) + 1);
    }
    this.deduped.add(key);
    return { outcome: "claimed" };
  }

  async releaseDedupe(
    eventType: EventType,
    requestId: string,
    docId: string,
  ): Promise<void> {
    this.deduped.delete(dedupeKey(eventType, requestId, docId));
  }
}
