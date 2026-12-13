// Final-2/3 extra Firestore rules tests — the gaps Claude's
// REVIEW_FINAL_2 proved against the old rules, now as regression
// tests for the fixed rules:
//  - reports: anyone signed in could report any uid with a
//    made-up requestId, reportedUid had no length limit, and
//    there was no dedupe. Now: reporter must be a participant of
//    the named request, reportedUid must be the other
//    participant (<= 128 chars), and the doc id must be the
//    deterministic reporterUid + '_' + requestId (one report per
//    reporter per request; a repeat is a denied update).
//  - messages deleteAt: any timestamp was accepted, including
//    100 years ahead. Now: absent, exactly the parent request's
//    deleteAt, or (request.time, request.time + 30d].
// Run together with rules.test.mjs via `npm test` in this folder.
import { describe, it, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} from "@firebase/rules-unit-testing";
import {
  doc, setDoc, updateDoc, deleteDoc, getDoc,
  collection, addDoc, Timestamp, serverTimestamp,
} from "firebase/firestore";

const CREATOR = "creator-uid";
const OTHER = "other-uid";
const THIRD = "third-uid";
const DAY_MS = 24 * 60 * 60 * 1000;

let testEnv;

function validNow(overrides = {}) {
  const now = Date.now();
  const expiresAt = Timestamp.fromMillis(now + 30 * 60 * 1000);
  return {
    creatorUid: CREATOR,
    creatorName: "Mahmoud",
    creatorCity: "Giza",
    kind: "NOW",
    date: "2026-12-13",
    time: "18:00",
    area: "Dokki",
    durationMin: 45,
    rangeKm: 3,
    status: "OPEN",
    accepterUid: "",
    accepterName: "",
    createdAt: now,
    geohash6: "stq4y7",
    geohash5: "stq4y",
    district: "Dokki",
    districtSource: "geocoder",
    expiresAt,
    plannedAt: null,
    schemaVersion: 2,
    deleteAt: Timestamp.fromMillis(expiresAt.toMillis() + 7 * DAY_MS),
    ...overrides,
  };
}

function accepted(overrides = {}) {
  return validNow({
    status: "ACCEPTED", accepterUid: OTHER, accepterName: "Other",
    ...overrides,
  });
}

async function seedRequest(id, data) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), "walkRequests", id), data);
  });
}

function report(reporterUid, reportedUid, requestId, overrides = {}) {
  return {
    reporterUid, reportedUid, requestId,
    reason: "harassment", createdAt: serverTimestamp(),
    ...overrides,
  };
}

function reportDoc(db, reporterUid, requestId) {
  return doc(db, "reports", `${reporterUid}_${requestId}`);
}

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: "mashy-rules-test",
    firestore: {
      rules: readFileSync(new URL("../firestore.rules", import.meta.url), "utf8"),
      host: "127.0.0.1",
      port: 8080,
    },
  });
});

after(async () => {
  await testEnv.cleanup();
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

describe("reports anti-fabrication + dedupe (final-2 gaps)", () => {
  beforeEach(async () => {
    await seedRequest("r1", accepted());
  });

  it("allows creator reporting accepter and accepter reporting creator", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1")
    ));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(setDoc(
      reportDoc(other, OTHER, "r1"),
      report(OTHER, CREATOR, "r1", { reason: "unsafe" })
    ));
  });

  it("allows reporting after the walk completed/cancelled", async () => {
    await seedRequest("done1", accepted({ status: "COMPLETED" }));
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(
      reportDoc(creator, CREATOR, "done1"),
      report(CREATOR, OTHER, "done1")
    ));
  });

  it("denies a non-participant reporting a participant", async () => {
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertFails(setDoc(
      reportDoc(third, THIRD, "r1"),
      report(THIRD, OTHER, "r1")
    ));
    await assertFails(setDoc(
      reportDoc(third, THIRD, "r1"),
      report(THIRD, CREATOR, "r1")
    ));
  });

  it("denies a participant reporting a third party or themselves", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, THIRD, "r1")
    ));
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, CREATOR, "r1")
    ));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(setDoc(
      reportDoc(other, OTHER, "r1"),
      report(OTHER, THIRD, "r1")
    ));
  });

  it("denies a fabricated / nonexistent requestId", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "no-such-request"),
      report(CREATOR, OTHER, "no-such-request")
    ));
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, ""),
      report(CREATOR, OTHER, "")
    ));
  });

  it("denies reporting on an OPEN request with no accepter yet", async () => {
    await seedRequest("open1", validNow());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "open1"),
      report(CREATOR, OTHER, "open1")
    ));
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "open1"),
      report(CREATOR, "", "open1")
    ));
  });

  it("denies a random or wrong doc id (deterministic id enforced)", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    // addDoc = random id.
    await assertFails(addDoc(
      collection(creator, "reports"),
      report(CREATOR, OTHER, "r1")
    ));
    // Someone else's prefix, swapped parts, missing separator.
    await assertFails(setDoc(
      doc(creator, "reports", `${OTHER}_r1`),
      report(CREATOR, OTHER, "r1")
    ));
    await assertFails(setDoc(
      doc(creator, "reports", `r1_${CREATOR}`),
      report(CREATOR, OTHER, "r1")
    ));
    await assertFails(setDoc(
      doc(creator, "reports", `${CREATOR}r1`),
      report(CREATOR, OTHER, "r1")
    ));
  });

  it("dedupes: a second report for the same request is denied", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1")
    ));
    // Same doc id again = update, even with a different reason.
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1", { reason: "spam" })
    ));
    await assertFails(updateDoc(
      reportDoc(creator, CREATOR, "r1"), { reason: "spam" }
    ));
    // But a different request can still be reported.
    await seedRequest("r2", accepted());
    await assertSucceeds(setDoc(
      reportDoc(creator, CREATOR, "r2"),
      report(CREATOR, OTHER, "r2")
    ));
  });

  it("reports stay write-only: no client read or delete", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1")
    ));
    await assertFails(getDoc(reportDoc(creator, CREATOR, "r1")));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(getDoc(reportDoc(other, CREATOR, "r1")));
    await assertFails(deleteDoc(reportDoc(creator, CREATOR, "r1")));
  });

  it("enforces reportedUid length <= 128 (boundary)", async () => {
    const uid128 = "u".repeat(128);
    const uid129 = "u".repeat(129);
    await seedRequest("long128", accepted({ accepterUid: uid128 }));
    await seedRequest("long129", accepted({ accepterUid: uid129 }));
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(
      reportDoc(creator, CREATOR, "long128"),
      report(CREATOR, uid128, "long128")
    ));
    // The 129-char uid IS the other participant, so only the
    // length cap can deny this.
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "long129"),
      report(CREATOR, uid129, "long129")
    ));
  });

  it("denies bad reason, extra keys, forged reporter, anon", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1", { reason: "rude" })
    ));
    await assertFails(setDoc(
      reportDoc(creator, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1", { note: "free text" })
    ));
    // reporterUid in the doc is not the caller.
    await assertFails(setDoc(
      reportDoc(creator, OTHER, "r1"),
      report(OTHER, CREATOR, "r1")
    ));
    const anon = testEnv.unauthenticatedContext().firestore();
    await assertFails(setDoc(
      reportDoc(anon, CREATOR, "r1"),
      report(CREATOR, OTHER, "r1")
    ));
  });
});

describe("messages deleteAt bounds (final-2 gap)", () => {
  function send(db, requestId, overrides = {}) {
    return addDoc(collection(db, "walkRequests", requestId, "messages"), {
      senderUid: CREATOR, senderName: "Mahmoud", text: "hi",
      time: Date.now(), ...overrides,
    });
  }

  it("allows no deleteAt (current client) and parent deleteAt", async () => {
    const data = accepted();
    await seedRequest("r1", data);
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(send(creator, "r1"));
    await assertSucceeds(send(creator, "r1", { deleteAt: data.deleteAt }));
  });

  it("allows deleteAt up to request.time + 30d", async () => {
    await seedRequest("r1", accepted());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(send(creator, "r1", {
      deleteAt: Timestamp.fromMillis(Date.now() + 29 * DAY_MS),
    }));
    // Exactly +30d from client now is <= request.time + 30d.
    await assertSucceeds(send(creator, "r1", {
      deleteAt: Timestamp.fromMillis(Date.now() + 30 * DAY_MS),
    }));
  });

  it("denies deleteAt beyond 30d, including 100 years", async () => {
    await seedRequest("r1", accepted());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(send(creator, "r1", {
      deleteAt: Timestamp.fromMillis(Date.now() + 31 * DAY_MS),
    }));
    await assertFails(send(creator, "r1", {
      deleteAt: Timestamp.fromMillis(Date.now() + 100 * 365 * DAY_MS),
    }));
  });

  it("denies a past deleteAt that is not the parent's", async () => {
    await seedRequest("r1", accepted());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(send(creator, "r1", {
      deleteAt: Timestamp.fromMillis(Date.now() - DAY_MS),
    }));
  });

  it("allows parent deleteAt even when it is already past", async () => {
    // Old chat: request expired > 7d ago, so its deleteAt is
    // past. Copying it exactly is the intended TTL alignment.
    const past = Timestamp.fromMillis(Date.now() - 2 * DAY_MS);
    const data = accepted({
      expiresAt: Timestamp.fromMillis(past.toMillis() - 7 * DAY_MS),
      deleteAt: past,
    });
    await seedRequest("old1", data);
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(send(creator, "old1", { deleteAt: past }));
    // A different past time is still denied.
    await assertFails(send(creator, "old1", {
      deleteAt: Timestamp.fromMillis(Date.now() - DAY_MS),
    }));
  });

  it("denies non-timestamp deleteAt", async () => {
    await seedRequest("r1", accepted());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(send(creator, "r1", {
      deleteAt: Date.now() + DAY_MS,
    }));
    await assertFails(send(creator, "r1", {
      deleteAt: "tomorrow",
    }));
    await assertFails(send(creator, "r1", { deleteAt: null }));
  });

  it("pre-BZ parent without deleteAt: 30d branch still works", async () => {
    await seedRequest("legacy1", {
      creatorUid: CREATOR, creatorName: "Mahmoud",
      creatorCity: "Giza", kind: "NOW", date: "2026-12-01",
      time: "18:00", area: "Giza", durationMin: 45, rangeKm: 3,
      status: "ACCEPTED", accepterUid: OTHER,
      accepterName: "Other", createdAt: Date.now() - DAY_MS,
    });
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(send(creator, "legacy1", {
      deleteAt: Timestamp.fromMillis(Date.now() + 7 * DAY_MS),
    }));
    await assertFails(send(creator, "legacy1", {
      deleteAt: Timestamp.fromMillis(Date.now() + 31 * DAY_MS),
    }));
  });

  it("deleteAt does not widen who may send", async () => {
    const data = accepted();
    await seedRequest("r1", data);
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertFails(addDoc(
      collection(third, "walkRequests", "r1", "messages"), {
        senderUid: THIRD, senderName: "Third", text: "hi",
        time: Date.now(), deleteAt: data.deleteAt,
      }
    ));
  });
});
