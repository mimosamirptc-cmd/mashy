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
      rules: readFileSync(new URL("./firestore.rules", import.meta.url), "utf8"),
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


describe("Claude extra checks", () => {
  it("mine queries by creatorUid / accepterUid allowed for any status", async () => {
    await seedRequest("m1", validNow({ status: "ACCEPTED", accepterUid: OTHER, accepterName: "O" }));
    const c = testEnv.authenticatedContext(CREATOR).firestore();
    await assertSucceeds(getDocs(query(collection(c, "walkRequests"), where("creatorUid", "==", CREATOR))));
    const o = testEnv.authenticatedContext(OTHER).firestore();
    await assertSucceeds(getDocs(query(collection(o, "walkRequests"), where("accepterUid", "==", OTHER))));
    const s = testEnv.authenticatedContext("stranger").firestore();
    await assertFails(getDocs(query(collection(s, "walkRequests"), where("creatorUid", "==", CREATOR))));
  });
  it("second match write (overwrite) denied", async () => {
    const r = validNow({ status: "ACCEPTED", accepterUid: OTHER, accepterName: "O" });
    await seedRequest("m2", r);
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "walkRequests", "m2", "private", "match"), { acceptorDistrict: "a", approxDistanceKm: 1, deleteAt: r.deleteAt });
    });
    const o = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(setDoc(doc(o, "walkRequests", "m2", "private", "match"), { acceptorDistrict: "b", approxDistanceKm: 0.5, deleteAt: r.deleteAt }));
  });
});
