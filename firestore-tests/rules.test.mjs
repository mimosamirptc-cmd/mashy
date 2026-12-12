// BZ Firestore rules tests — @firebase/rules-unit-testing against the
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
  doc, setDoc, updateDoc, deleteDoc, getDoc, collection, addDoc,
  Timestamp,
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
