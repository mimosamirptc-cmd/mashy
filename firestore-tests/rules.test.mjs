// BZ/BZ2 Firestore rules tests — @firebase/rules-unit-testing against the
// Firestore emulator. Run with `npm test` in this folder (see README).
// Covers Claude's BZ list: create without geohash denied; extra
// lat/lng key denied; bad deleteAt denied; accept expired denied;
// accept by blocked denied; early OPEN->EXPIRED denied; 1001-char
// message denied; and the valid paths allowed (create NOW/PLANNED,
// accept, expire after expiry, cancel, message, profile+stats,
// blocked mirror owner-only).
import { describe, it, before, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} from "@firebase/rules-unit-testing";
import {
  doc, setDoc, updateDoc, deleteDoc, getDoc, getDocs, query, where,
  collection, addDoc, runTransaction, Timestamp,
} from "firebase/firestore";

const CREATOR = "creator-uid";
const OTHER = "other-uid";
const BLOCKED = "blocked-uid";

let testEnv;

function validNow(overrides = {}) {
  const now = Date.now();
  const expiresAt = Timestamp.fromMillis(now + 30 * 60 * 1000);
  return {
    creatorUid: CREATOR,
    creatorName: "Mahmoud",
    creatorCity: "Giza",
    kind: "NOW",
    date: "2026-12-12",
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
    deleteAt: Timestamp.fromMillis(expiresAt.toMillis() + 7 * 24 * 60 * 60 * 1000),
    ...overrides,
  };
}

function validPlanned(overrides = {}) {
  const now = Date.now();
  const plannedAt = Timestamp.fromMillis(now + 24 * 60 * 60 * 1000);
  const expiresAt = Timestamp.fromMillis(plannedAt.toMillis() + (45 + 30) * 60 * 1000);
  return validNow({
    kind: "PLANNED",
    expiresAt,
    plannedAt,
    deleteAt: Timestamp.fromMillis(expiresAt.toMillis() + 7 * 24 * 60 * 60 * 1000),
    ...overrides,
  });
}

async function seedRequest(id, data) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), "walkRequests", id), data);
  });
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

describe("walkRequests create (schemaVersion 2)", () => {
  it("allows a valid NOW request", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(addDoc(collection(db, "walkRequests"), validNow()));
  });

  it("allows a valid PLANNED request", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(addDoc(collection(db, "walkRequests"), validPlanned()));
  });

  it("denies create without geohash (old client)", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    const data = validNow();
    delete data.geohash6;
    delete data.geohash5;
    await assertFails(addDoc(collection(db, "walkRequests"), data));
  });

  it("denies an extra lat/lng key (exact coordinates never stored)", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(addDoc(collection(db, "walkRequests"), validNow({ lat: 30.05, lng: 31.2 })));
    await assertFails(addDoc(collection(db, "walkRequests"), validNow({ accuracy: 12 })));
  });

  it("denies a bad deleteAt (must equal expiresAt + 7d)", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    const data = validNow();
    data.deleteAt = Timestamp.fromMillis(data.expiresAt.toMillis() + 24 * 60 * 60 * 1000);
    await assertFails(addDoc(collection(db, "walkRequests"), data));
  });

  it("denies geohash5 that is not the geohash6 prefix", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(addDoc(collection(db, "walkRequests"), validNow({ geohash5: "stq4z" })));
  });

  it("denies creating for someone else / already accepted", async () => {
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(addDoc(collection(db, "walkRequests"), validNow()));
    const creatorDb = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(addDoc(collection(creatorDb, "walkRequests"),
      validNow({ status: "ACCEPTED", accepterUid: OTHER })));
  });
});

describe("walkRequests transitions", () => {
  it("allows accept before expiry by a non-creator", async () => {
    await seedRequest("r1", validNow());
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(updateDoc(doc(db, "walkRequests", "r1"), {
      status: "ACCEPTED", accepterUid: OTHER, accepterName: "Other",
    }));
  });

  it("denies accept after expiry", async () => {
    const past = Timestamp.fromMillis(Date.now() - 60 * 1000);
    await seedRequest("r1", validNow({
      expiresAt: past,
      deleteAt: Timestamp.fromMillis(past.toMillis() + 7 * 24 * 60 * 60 * 1000),
    }));
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(updateDoc(doc(db, "walkRequests", "r1"), {
      status: "ACCEPTED", accepterUid: OTHER, accepterName: "Other",
    }));
  });

  it("denies accept by someone the creator blocked", async () => {
    await seedRequest("r1", validNow());
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "profiles", CREATOR, "blocked", BLOCKED), {
        createdAt: Timestamp.now(),
      });
    });
    const db = testEnv.authenticatedContext(BLOCKED).firestore();
    await assertFails(updateDoc(doc(db, "walkRequests", "r1"), {
      status: "ACCEPTED", accepterUid: BLOCKED, accepterName: "Blocked",
    }));
  });

  it("denies early OPEN->EXPIRED, allows it after expiry", async () => {
    await seedRequest("r1", validNow());
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(updateDoc(doc(db, "walkRequests", "r1"), { status: "EXPIRED" }));

    const past = Timestamp.fromMillis(Date.now() - 60 * 1000);
    await seedRequest("r2", validNow({
      expiresAt: past,
      deleteAt: Timestamp.fromMillis(past.toMillis() + 7 * 24 * 60 * 60 * 1000),
    }));
    await assertSucceeds(updateDoc(doc(db, "walkRequests", "r2"), { status: "EXPIRED" }));
    // Status only: smuggling another field change is denied.
    await seedRequest("r3", validNow({
      expiresAt: past,
      deleteAt: Timestamp.fromMillis(past.toMillis() + 7 * 24 * 60 * 60 * 1000),
    }));
    await assertFails(updateDoc(doc(db, "walkRequests", "r3"), {
      status: "EXPIRED", district: "Elsewhere",
    }));
  });

  it("allows creator cancel of OPEN, denies stranger cancel", async () => {
    await seedRequest("r1", validNow());
    const stranger = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(updateDoc(doc(stranger, "walkRequests", "r1"), { status: "CANCELLED" }));
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(updateDoc(doc(creator, "walkRequests", "r1"), { status: "CANCELLED" }));
  });
});

describe("messages", () => {
  beforeEach(async () => {
    await seedRequest("r1", validNow({ status: "ACCEPTED", accepterUid: OTHER, accepterName: "Other" }));
  });

  it("allows a participant message up to 1000 chars", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(addDoc(collection(db, "walkRequests", "r1", "messages"), {
      senderUid: CREATOR, senderName: "Mahmoud", text: "x".repeat(1000), time: Date.now(),
    }));
  });

  it("denies a 1001-char message", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(addDoc(collection(db, "walkRequests", "r1", "messages"), {
      senderUid: CREATOR, senderName: "Mahmoud", text: "x".repeat(1001), time: Date.now(),
    }));
  });

  it("denies impersonation and non-participants", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(addDoc(collection(db, "walkRequests", "r1", "messages"), {
      senderUid: OTHER, senderName: "Other", text: "hi", time: Date.now(),
    }));
    const stranger = testEnv.authenticatedContext(BLOCKED).firestore();
    await assertFails(addDoc(collection(stranger, "walkRequests", "r1", "messages"), {
      senderUid: BLOCKED, senderName: "Blocked", text: "hi", time: Date.now(),
    }));
  });
});

describe("profiles, stats, blocked mirror", () => {
  const profile = {
    name: "Mahmoud", city: "Giza", goal: 8000, avatarIndex: 1,
    updatedAt: Timestamp.now(),
    stats: { totalKm: 8, level: 2, bestStreak: 3, badges: 4, updatedAt: Timestamp.now() },
  };

  it("allows owner profile + stats write, denies location/extra keys", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(doc(db, "profiles", CREATOR), profile));
    await assertFails(setDoc(doc(db, "profiles", CREATOR), { ...profile, lat: 30.05 }));
    await assertFails(setDoc(doc(db, "profiles", CREATOR), { ...profile, fcmToken: "secret" }));
    await assertFails(setDoc(doc(db, "profiles", CREATOR), {
      ...profile, stats: { ...profile.stats, totalKm: -1 },
    }));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(setDoc(doc(other, "profiles", CREATOR), profile));
  });

  it("private token doc carries notification prefs, owner-only, booleans only", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    const ref = doc(db, "profiles", CREATOR, "private", "token");
    await assertSucceeds(setDoc(ref, {
      fcmToken: "tok", updatedAt: Timestamp.now(),
      notifChat: false, notifFriends: true,
      notifAchievements: true, notifWalks: false,
    }));
    // Prefs-only merge (toggle flip) keeps the stored token shape.
    await assertSucceeds(setDoc(ref, {
      notifChat: true, updatedAt: Timestamp.now(),
    }, { merge: true }));
    await assertFails(setDoc(ref, {
      fcmToken: "tok", updatedAt: Timestamp.now(), notifChat: "no",
    }));
    await assertFails(setDoc(ref, {
      fcmToken: "tok", updatedAt: Timestamp.now(), extra: true,
    }));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(getDoc(doc(other, "profiles", CREATOR, "private", "token")));
    await assertFails(setDoc(doc(other, "profiles", CREATOR, "private", "token"), {
      fcmToken: "tok", updatedAt: Timestamp.now(), notifChat: false,
    }));
  });

  it("blocked mirror is owner-only", async () => {
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(doc(db, "profiles", CREATOR, "blocked", BLOCKED), {
      createdAt: Timestamp.now(),
    }));
    const blocked = testEnv.authenticatedContext(BLOCKED).firestore();
    await assertFails(getDoc(doc(blocked, "profiles", CREATOR, "blocked", BLOCKED)));
    await assertFails(setDoc(doc(blocked, "profiles", CREATOR, "blocked", OTHER), {
      createdAt: Timestamp.now(),
    }));
    await assertSucceeds(deleteDoc(doc(db, "profiles", CREATOR, "blocked", BLOCKED)));
  });
});

describe("legacy + merge shapes (BZ round 2)", () => {
  it("merge write deleting legacy fcmToken is allowed (upsertMyProfile shape)", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "profiles", CREATOR), {
        name: "Mahmoud", city: "Giza", goal: 8000, avatarIndex: 1,
        fcmToken: "legacy-secret", updatedAt: Timestamp.now(),
      });
    });
    const { deleteField } = await import("firebase/firestore");
    const db = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(setDoc(doc(db, "profiles", CREATOR), {
      name: "Mahmoud", city: "Giza", goal: 8000, avatarIndex: 1,
      fcmToken: deleteField(), updatedAt: Timestamp.now(),
      stats: { totalKm: 8, level: 2, bestStreak: 3, badges: 4, updatedAt: Timestamp.now() },
    }, { merge: true }));
  });

  it("pre-BZ doc: creator cancel allowed, accept/expire denied", async () => {
    await seedRequest("old1", {
      creatorUid: CREATOR, creatorName: "Mahmoud", creatorCity: "Giza",
      kind: "NOW", date: "2026-12-01", time: "18:00", area: "Giza",
      durationMin: 45, rangeKm: 3, status: "OPEN", accepterUid: "",
      accepterName: "", createdAt: Date.now() - 86400000,
    });
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(updateDoc(doc(other, "walkRequests", "old1"), {
      status: "ACCEPTED", accepterUid: OTHER, accepterName: "Other",
    }));
    await assertFails(updateDoc(doc(other, "walkRequests", "old1"), { status: "EXPIRED" }));
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(updateDoc(doc(creator, "walkRequests", "old1"), { status: "CANCELLED" }));
  });

  it("accepting your own request is denied; unauthenticated read denied", async () => {
    await seedRequest("r1", validNow());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(updateDoc(doc(creator, "walkRequests", "r1"), {
      status: "ACCEPTED", accepterUid: CREATOR, accepterName: "Mahmoud",
    }));
    const anon = testEnv.unauthenticatedContext().firestore();
    await assertFails(getDoc(doc(anon, "walkRequests", "r1")));
  });
});

// ---- BZ2: private match doc, read narrowing, block gate ----

const THIRD = "third-uid";

function validMatch(request, overrides = {}) {
  return {
    acceptorDistrict: "المعادي",
    approxDistanceKm: 1.5,
    deleteAt: request.deleteAt,
    ...overrides,
  };
}

// The exact app shape: accept update + private/match create in
// ONE transaction (rules see the accept via getAfter).
async function acceptWithMatch(db, id, uid, match) {
  await runTransaction(db, async (tx) => {
    const ref = doc(db, "walkRequests", id);
    const snap = await tx.get(ref);
    if (!snap.exists()) throw new Error("missing");
    tx.update(ref, {
      status: "ACCEPTED", accepterUid: uid, accepterName: "Other",
    });
    if (match !== null) {
      tx.set(doc(db, "walkRequests", id, "private", "match"), match);
    }
  });
}

describe("BZ2 private/match", () => {
  it("allows match create in the same transaction as accept", async () => {
    const data = validNow();
    await seedRequest("r1", data);
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(
      acceptWithMatch(db, "r1", OTHER, validMatch(data))
    );
    // Both participants can read it.
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(
      getDoc(doc(creator, "walkRequests", "r1", "private", "match"))
    );
    await assertSucceeds(
      getDoc(doc(db, "walkRequests", "r1", "private", "match"))
    );
  });

  it("allows empty district and 0 / 10 km boundaries", async () => {
    const data = validNow();
    await seedRequest("r1", data);
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(acceptWithMatch(db, "r1", OTHER,
      validMatch(data, { acceptorDistrict: "", approxDistanceKm: 0 })));
    const data2 = validNow();
    await seedRequest("r2", data2);
    await assertSucceeds(acceptWithMatch(db, "r2", OTHER,
      validMatch(data2, { approxDistanceKm: 10 })));
  });

  it("denies match create without an accept (not accepted)", async () => {
    const data = validNow();
    await seedRequest("r1", data);
    const db = testEnv.authenticatedContext(OTHER).firestore();
    // Plain create while the request stays OPEN.
    await assertFails(setDoc(
      doc(db, "walkRequests", "r1", "private", "match"),
      validMatch(data)
    ));
  });

  it("denies match create by the wrong user", async () => {
    const data = validNow();
    await seedRequest("r1", data);
    // Creator tries to plant a match doc on their own request.
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertFails(setDoc(
      doc(creator, "walkRequests", "r1", "private", "match"),
      validMatch(data)
    ));
    // Third user accepts as OTHER (impersonation) + match.
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertFails(
      acceptWithMatch(third, "r1", OTHER, validMatch(data))
    );
  });

  it("denies extra keys (accepter cell / coordinates never stored)", async () => {
    const data = validNow();
    await seedRequest("r1", data);
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(acceptWithMatch(db, "r1", OTHER,
      validMatch(data, { geohash6: "stq4y7" })));
    await seedRequest("r2", data);
    await assertFails(acceptWithMatch(db, "r2", OTHER,
      validMatch(data, { lat: 30.05 })));
  });

  it("denies non-0.5-multiple, over-10, negative distance", async () => {
    const db = testEnv.authenticatedContext(OTHER).firestore();
    for (const [id, km] of [["r1", 1.3], ["r2", 10.5], ["r3", -0.5]]) {
      const data = validNow();
      await seedRequest(id, data);
      await assertFails(acceptWithMatch(db, id, OTHER,
        validMatch(data, { approxDistanceKm: km })));
    }
  });

  it("denies district over 60 chars and deleteAt mismatch", async () => {
    const db = testEnv.authenticatedContext(OTHER).firestore();
    const data = validNow();
    await seedRequest("r1", data);
    await assertFails(acceptWithMatch(db, "r1", OTHER,
      validMatch(data, { acceptorDistrict: "x".repeat(61) })));
    const data2 = validNow();
    await seedRequest("r2", data2);
    await assertFails(acceptWithMatch(db, "r2", OTHER,
      validMatch(data2, {
        deleteAt: Timestamp.fromMillis(
          data2.deleteAt.toMillis() + 1000),
      })));
  });

  it("third user cannot read match; no update/delete", async () => {
    const data = validNow();
    await seedRequest("r1", data);
    const db = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(
      acceptWithMatch(db, "r1", OTHER, validMatch(data))
    );
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertFails(
      getDoc(doc(third, "walkRequests", "r1", "private", "match"))
    );
    const anon = testEnv.unauthenticatedContext().firestore();
    await assertFails(
      getDoc(doc(anon, "walkRequests", "r1", "private", "match"))
    );
    // Participants still cannot update or delete it.
    await assertFails(updateDoc(
      doc(db, "walkRequests", "r1", "private", "match"),
      { approxDistanceKm: 0 }
    ));
    await assertFails(deleteDoc(
      doc(db, "walkRequests", "r1", "private", "match")
    ));
    // Other private doc ids are denied outright.
    await assertFails(setDoc(
      doc(db, "walkRequests", "r1", "private", "other"),
      validMatch(data)
    ));
  });
});

describe("BZ2 walkRequests read narrowing", () => {
  it("third user reads OPEN, cannot read ACCEPTED/CANCELLED", async () => {
    await seedRequest("open1", validNow());
    await seedRequest("acc1", validNow({
      status: "ACCEPTED", accepterUid: OTHER,
      accepterName: "Other",
    }));
    await seedRequest("can1", validNow({ status: "CANCELLED" }));
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertSucceeds(getDoc(doc(third, "walkRequests", "open1")));
    await assertFails(getDoc(doc(third, "walkRequests", "acc1")));
    await assertFails(getDoc(doc(third, "walkRequests", "can1")));
    // Participants read their accepted request.
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(getDoc(doc(creator, "walkRequests", "acc1")));
    await assertSucceeds(getDoc(doc(other, "walkRequests", "acc1")));
  });

  it("queries: OPEN query allowed, unfiltered query denied", async () => {
    await seedRequest("open1", validNow());
    await seedRequest("acc1", validNow({
      status: "ACCEPTED", accepterUid: OTHER,
      accepterName: "Other",
    }));
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertSucceeds(getDocs(query(
      collection(third, "walkRequests"),
      where("status", "==", "OPEN")
    )));
    // Rules are not filters: a query that could return a
    // non-OPEN third-party doc is denied as a whole.
    await assertFails(getDocs(collection(third, "walkRequests")));
    // Mine queries (creatorUid == me / accepterUid == me).
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(getDocs(query(
      collection(creator, "walkRequests"),
      where("creatorUid", "==", CREATOR)
    )));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(getDocs(query(
      collection(other, "walkRequests"),
      where("accepterUid", "==", OTHER)
    )));
  });
});

describe("BZ2 blocked message gate", () => {
  beforeEach(async () => {
    await seedRequest("r1", validNow({
      status: "ACCEPTED", accepterUid: OTHER,
      accepterName: "Other",
    }));
  });

  async function seedBlock(owner, blocked) {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(
        doc(ctx.firestore(), "profiles", owner, "blocked", blocked),
        { createdAt: Timestamp.now() }
      );
    });
  }

  function send(db, uid) {
    return addDoc(collection(db, "walkRequests", "r1", "messages"), {
      senderUid: uid, senderName: "X", text: "hi",
      time: Date.now(),
    });
  }

  it("denies send when creator blocked accepter (both senders)", async () => {
    await seedBlock(CREATOR, OTHER);
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(send(creator, CREATOR));
    await assertFails(send(other, OTHER));
  });

  it("denies send when accepter blocked creator (both senders)", async () => {
    await seedBlock(OTHER, CREATOR);
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(send(creator, CREATOR));
    await assertFails(send(other, OTHER));
  });

  it("allows send again when nobody is blocked", async () => {
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(send(creator, CREATOR));
  });
});

describe("BZ2 private/match extra shapes", () => {
  it("district exactly 60 allowed; missing key / wrong types denied", async () => {
    const db = testEnv.authenticatedContext(OTHER).firestore();
    const data = validNow();
    await seedRequest("r1", data);
    await assertSucceeds(acceptWithMatch(db, "r1", OTHER,
      validMatch(data, { acceptorDistrict: "x".repeat(60) })));
    const missing = validMatch(data);
    delete missing.approxDistanceKm;
    await seedRequest("r2", data);
    await assertFails(acceptWithMatch(db, "r2", OTHER, missing));
    await seedRequest("r3", data);
    await assertFails(acceptWithMatch(db, "r3", OTHER,
      validMatch(data, { approxDistanceKm: "1.5" })));
    await seedRequest("r4", data);
    await assertFails(acceptWithMatch(db, "r4", OTHER,
      validMatch(data, { acceptorDistrict: 5 })));
    await seedRequest("r5", data);
    await assertFails(acceptWithMatch(db, "r5", OTHER,
      validMatch(data, { deleteAt: Date.now() })));
  });

  it("standalone match create after ACCEPTED by accepter only", async () => {
    const data = validNow({
      status: "ACCEPTED", accepterUid: OTHER,
      accepterName: "Other",
    });
    await seedRequest("r1", data);
    const third = testEnv.authenticatedContext(THIRD).firestore();
    await assertFails(setDoc(
      doc(third, "walkRequests", "r1", "private", "match"),
      validMatch(data)
    ));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(setDoc(
      doc(other, "walkRequests", "r1", "private", "match"),
      validMatch(data)
    ));
  });

  it("creator message on own OPEN request still allowed (pre-existing)", async () => {
    await seedRequest("r1", validNow());
    const creator = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(addDoc(
      collection(creator, "walkRequests", "r1", "messages"),
      { senderUid: CREATOR, senderName: "Mahmoud",
        text: "hi", time: Date.now() }
    ));
  });
});
