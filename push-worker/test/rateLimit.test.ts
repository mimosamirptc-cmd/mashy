// BP: rate-limit windows + dedupe semantics (the Durable Object
// runs this same policy over SQLite; see durableObject.ts).
import { describe, expect, it } from "vitest";
import { InMemoryRateLimitStore, type ClaimRequest } from "../src/rateLimit";

const T0 = Date.parse("2026-12-12T12:00:00Z");

function claim(
  store: InMemoryRateLimitStore,
  partial: Partial<ClaimRequest> & Pick<ClaimRequest, "eventType" | "docId">,
) {
  return store.claim({
    uid: "user-1",
    requestId: "req1",
    nowMs: T0,
    ...partial,
  });
}

describe("rate limits", () => {
  it("request_created: 3/hour, then the next hour frees budget", async () => {
    const store = new InMemoryRateLimitStore();
    for (let n = 1; n <= 3; n++) {
      expect(
        (await claim(store, { eventType: "request_created", docId: `r${n}` })).outcome,
      ).toBe("claimed");
    }
    expect(
      (await claim(store, { eventType: "request_created", docId: "r4" })).outcome,
    ).toBe("rate_limited");
    expect(
      (
        await claim(store, {
          eventType: "request_created",
          docId: "r5",
          nowMs: T0 + 61 * 60 * 1000,
        })
      ).outcome,
    ).toBe("claimed");
  });

  it("request_created: 10/day caps even across hours", async () => {
    const store = new InMemoryRateLimitStore();
    let n = 0;
    for (let hour = 0; hour < 4; hour++) {
      for (let k = 0; k < 3 && n < 10; k++, n++) {
        const result = await claim(store, {
          eventType: "request_created",
          docId: `r${n}`,
          nowMs: T0 + hour * 60 * 60 * 1000,
        });
        expect(result.outcome).toBe("claimed");
      }
    }
    const eleventh = await claim(store, {
      eventType: "request_created",
      docId: "r10",
      nowMs: T0 + 5 * 60 * 60 * 1000,
    });
    expect(eleventh.outcome).toBe("rate_limited");
  });

  it("request_accepted: 20/day per uid", async () => {
    const store = new InMemoryRateLimitStore();
    for (let n = 0; n < 20; n++) {
      expect(
        (await claim(store, { eventType: "request_accepted", docId: `r${n}` })).outcome,
      ).toBe("claimed");
    }
    expect(
      (await claim(store, { eventType: "request_accepted", docId: "r20" })).outcome,
    ).toBe("rate_limited");
    // A different uid has its own budget.
    expect(
      (
        await claim(store, {
          eventType: "request_accepted",
          docId: "r21",
          uid: "user-2",
        })
      ).outcome,
    ).toBe("claimed");
  });

  it("message_sent: 30/minute per request, independent per request", async () => {
    const store = new InMemoryRateLimitStore();
    for (let n = 0; n < 30; n++) {
      expect(
        (await claim(store, { eventType: "message_sent", docId: `m${n}` })).outcome,
      ).toBe("claimed");
    }
    expect(
      (await claim(store, { eventType: "message_sent", docId: "m30" })).outcome,
    ).toBe("rate_limited");
    expect(
      (
        await claim(store, {
          eventType: "message_sent",
          docId: "m31",
          requestId: "req2",
        })
      ).outcome,
    ).toBe("claimed");
    expect(
      (
        await claim(store, {
          eventType: "message_sent",
          docId: "m32",
          nowMs: T0 + 61 * 1000,
        })
      ).outcome,
    ).toBe("claimed");
  });

  it("dedupe: same eventType+docId once; release allows one re-claim", async () => {
    const store = new InMemoryRateLimitStore();
    expect(
      (await claim(store, { eventType: "request_created", docId: "r1" })).outcome,
    ).toBe("claimed");
    expect(
      (await claim(store, { eventType: "request_created", docId: "r1" })).outcome,
    ).toBe("duplicate");
    // Same docId under another event type is a different event.
    expect(
      (await claim(store, { eventType: "request_accepted", docId: "r1" })).outcome,
    ).toBe("claimed");
    await store.releaseDedupe("request_created", "req1", "r1");
    expect(
      (await claim(store, { eventType: "request_created", docId: "r1" })).outcome,
    ).toBe("claimed");
  });

  it("message dedupe is scoped by request; attempt budget caps spam", async () => {
    const store = new InMemoryRateLimitStore();
    expect(
      (await claim(store, { eventType: "message_sent", docId: "m1", requestId: "req1" }))
        .outcome,
    ).toBe("claimed");
    // Same messageId in a DIFFERENT request is a different event.
    expect(
      (await claim(store, { eventType: "message_sent", docId: "m1", requestId: "req2" }))
        .outcome,
    ).toBe("claimed");
    expect(
      (await claim(store, { eventType: "message_sent", docId: "m1", requestId: "req1" }))
        .outcome,
    ).toBe("duplicate");

    for (let n = 0; n < 120; n++) {
      expect(await store.claimAttempt("user-1", T0)).toBe(true);
    }
    expect(await store.claimAttempt("user-1", T0)).toBe(false);
    expect(await store.claimAttempt("user-2", T0)).toBe(true);
    expect(await store.claimAttempt("user-1", T0 + 61_000)).toBe(true);
  });
});
