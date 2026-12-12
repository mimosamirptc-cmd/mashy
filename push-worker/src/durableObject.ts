// BP: SQLite-backed Durable Object holding rate-limit counters
// and dedupe claims. A single global instance (idFromName("global"))
// serialises all claims, making check-and-record atomic. That is a
// deliberate scale trade: Mashy's volume is tiny, and one instance
// keeps dedupe exact; sharding by uid is the documented next step
// if request volume ever makes this a bottleneck.
//
// This file is the only one importing "cloudflare:workers", so the
// policy in rateLimit.ts and the handler stay unit-testable under
// plain vitest without a Workers runtime.
import { DurableObject } from "cloudflare:workers";
import { CONFIG } from "./config";
import type { Env } from "./handler";
import {
  attemptRulesFor,
  counterRulesFor,
  dedupeKey,
  type ClaimRequest,
  type ClaimResult,
} from "./rateLimit";

export class RateLimiter extends DurableObject {
  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    // One statement per exec: multi-statement exec is not part of
    // the documented SQLite storage API surface.
    ctx.storage.sql.exec(
      `CREATE TABLE IF NOT EXISTS counters (
         key TEXT PRIMARY KEY,
         count INTEGER NOT NULL,
         expires_at INTEGER NOT NULL
       )`,
    );
    ctx.storage.sql.exec(
      `CREATE TABLE IF NOT EXISTS dedupe (
         key TEXT PRIMARY KEY,
         expires_at INTEGER NOT NULL
       )`,
    );
  }

  // NOTE on atomicity: claim/claimAttempt bodies contain no await,
  // so each runs to completion inside the DO's input gate — the
  // check-and-record sequence cannot interleave with another claim.
  private tryIncrement(
    rules: ReturnType<typeof counterRulesFor>,
    nowMs: number,
  ): string | null {
    const sql = this.ctx.storage.sql;
    for (const rule of rules) {
      const rows = sql
        .exec<{ count: number }>(
          "SELECT count FROM counters WHERE key = ? AND expires_at > ?",
          rule.key,
          nowMs,
        )
        .toArray();
      if ((rows[0]?.count ?? 0) >= rule.limit) return rule.label;
    }
    for (const rule of rules) {
      sql.exec(
        `INSERT INTO counters (key, count, expires_at) VALUES (?, 1, ?)
         ON CONFLICT(key) DO UPDATE SET count = count + 1`,
        rule.key,
        rule.expiresAtMs,
      );
    }
    return null;
  }

  async claimAttempt(uid: string, nowMs: number): Promise<boolean> {
    const sql = this.ctx.storage.sql;
    sql.exec("DELETE FROM counters WHERE expires_at <= ?", nowMs);
    return this.tryIncrement(attemptRulesFor(uid, nowMs), nowMs) === null;
  }

  async claim(request: ClaimRequest): Promise<ClaimResult> {
    const sql = this.ctx.storage.sql;
    const nowMs = request.nowMs;
    // Opportunistic cleanup keeps the tables bounded; expiry is
    // also checked on read below, so correctness never depends on
    // this delete having run.
    sql.exec("DELETE FROM counters WHERE expires_at <= ?", nowMs);
    sql.exec("DELETE FROM dedupe WHERE expires_at <= ?", nowMs);

    const key = dedupeKey(request.eventType, request.requestId, request.docId);
    const seen = sql
      .exec("SELECT key FROM dedupe WHERE key = ? AND expires_at > ?", key, nowMs)
      .toArray();
    if (seen.length > 0) return { outcome: "duplicate" };

    const limited = this.tryIncrement(counterRulesFor(request), nowMs);
    if (limited) return { outcome: "rate_limited", limit: limited };
    sql.exec(
      "INSERT INTO dedupe (key, expires_at) VALUES (?, ?)",
      key,
      nowMs + CONFIG.dedupeTtlSeconds * 1000,
    );
    return { outcome: "claimed" };
  }

  async releaseDedupe(
    eventType: ClaimRequest["eventType"],
    requestId: string,
    docId: string,
  ): Promise<void> {
    this.ctx.storage.sql.exec(
      "DELETE FROM dedupe WHERE key = ?",
      dedupeKey(eventType, requestId, docId),
    );
  }
}
