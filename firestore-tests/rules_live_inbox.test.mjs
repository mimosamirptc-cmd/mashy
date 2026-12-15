// Direct inbox + live location + direct report rules tests.
// Run via `npm test` in this folder (Firestore emulator).
import { describe, it, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} from "@firebase/rules-unit-testing";
import {
  doc, setDoc, updateDoc, deleteDoc, getDoc, getDocs,
  collection, collectionGroup, query, where, limit,
  writeBatch, serverTimestamp, Timestamp,
} from "firebase/firestore";

const AAA = "aaa";
const BBB = "bbb";
const CCC = "ccc";
const CHAT = "aaa_bbb";
let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: "mashy-rules-test",
    firestore: {
      rules: readFileSync(
        new URL("../firestore.rules", import.meta.url), "utf8"
      ),
      host: "127.0.0.1",
      port: 8080,
    },
  });
});
after(async () => { await testEnv.cleanup(); });
beforeEach(async () => { await testEnv.clearFirestore(); });

const db = (uid) => testEnv.authenticatedContext(uid).firestore();

async function seed(path, data) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), ...path), data);
  });
}

function directSendBatch(firestore, sender, text, overrides = {}) {
  const batch = writeBatch(firestore);
  const deleteAt = Timestamp.fromMillis(
    Date.now() + 29 * 24 * 60 * 60 * 1000
  );
  const readField = sender === AAA ? "readAt0" : "readAt1";
  batch.set(
    doc(firestore, "directChats", CHAT),
    {
      participantUids: [AAA, BBB],
      lastMessageId: "msg1",
      lastMessageText: text,
      lastSenderUid: sender,
      lastMessageAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
      deleteAt,
      [readField]: serverTimestamp(),
      ...overrides,
    },
    { merge: true }
  );
  batch.set(doc(firestore, "directChats", CHAT, "messages", "msg1"), {
    senderUid: sender,
    senderName: "Walker",
    text,
    time: Date.now(),
    deleteAt,
  });
  return batch.commit();
}

describe("direct inbox parent", () => {
  it("brand-new empty direct chat loads for participants only", async () => {
    const empty = await assertSucceeds(
      getDocs(query(
        collection(db(AAA), "directChats", CHAT, "messages")
      ))
    );
    if (!empty.empty) throw new Error("expected empty new chat");
    const parent = await assertSucceeds(
      getDoc(doc(db(BBB), "directChats", CHAT))
    );
    if (parent.exists()) throw new Error("expected no parent yet");
    await assertFails(
      getDocs(collection(db(CCC), "directChats", CHAT, "messages"))
    );
    await assertFails(getDoc(doc(db(CCC), "directChats", CHAT)));
  });

  it("atomic send succeeds; participants read, outsider cannot", async () => {
    await assertSucceeds(directSendBatch(db(AAA), AAA, "hello"));
    await assertSucceeds(getDoc(doc(db(BBB), "directChats", CHAT)));
    await assertFails(getDoc(doc(db(CCC), "directChats", CHAT)));
    await assertFails(
      getDoc(doc(db(CCC), "directChats", CHAT, "messages", "msg1"))
    );
  });

  it("forged preview and old parent-only shape are denied", async () => {
    await assertFails(
      directSendBatch(db(AAA), AAA, "real", {
        lastMessageText: "forged preview",
      })
    );
    await assertFails(
      setDoc(doc(db(AAA), "directChats", CHAT), {
        participantUids: [AAA, BBB],
        updatedAt: serverTimestamp(),
      })
    );
  });

  it("mark-read changes only the caller's own read field", async () => {
    await assertSucceeds(directSendBatch(db(AAA), AAA, "hello"));
    await assertSucceeds(
      updateDoc(doc(db(BBB), "directChats", CHAT), {
        readAt1: serverTimestamp(),
      })
    );
    await assertFails(
      updateDoc(doc(db(BBB), "directChats", CHAT), {
        readAt0: serverTimestamp(),
      })
    );
    await assertFails(
      updateDoc(doc(db(BBB), "directChats", CHAT), {
        lastMessageText: "tampered",
      })
    );
  });

  it("blocked pair cannot send", async () => {
    await seed(["profiles", BBB, "blocked", AAA], {
      createdAt: Timestamp.now(),
    });
    await assertFails(directSendBatch(db(AAA), AAA, "hello"));
  });
});

describe("walker ratings", () => {
  async function seedRatingSetup() {
    await seed(["walkRequests", "req-rate"], {
      creatorUid: AAA, accepterUid: BBB, status: "COMPLETED",
    });
    await seed(["profiles", AAA], { name: "Walker" });
    await seed(["profiles", BBB], { name: "Buddy" });
    await seed(["profiles", CCC], { name: "Third" });
  }
  const rating = () => ({
    raterUid: AAA, raterName: "Walker", requestId: "req-rate",
    stars: 5, comment: "Great", createdAt: serverTimestamp(),
  });

  it("participant rates completed walk once; outsider denied", async () => {
    await seedRatingSetup();
    await assertSucceeds(setDoc(
      doc(db(AAA), "profiles", BBB, "ratings", `${AAA}_req-rate`), rating()));
    await assertFails(setDoc(
      doc(db(CCC), "profiles", BBB, "ratings", `${CCC}_req-rate`),
      { ...rating(), raterUid: CCC, raterName: "Third" }));
    await assertSucceeds(getDoc(
      doc(db(CCC), "profiles", BBB, "ratings", `${AAA}_req-rate`)));
  });

  it("forged rater name denied; profile name required", async () => {
    await seedRatingSetup();
    await assertFails(setDoc(
      doc(db(AAA), "profiles", BBB, "ratings", `${AAA}_req-rate`),
      { ...rating(), raterName: "Buddy" }));
  });

  it("block either direction denies rating", async () => {
    await seedRatingSetup();
    await seed(["profiles", BBB, "blocked", AAA], {
      createdAt: Timestamp.now(),
    });
    await assertFails(setDoc(
      doc(db(AAA), "profiles", BBB, "ratings", `${AAA}_req-rate`), rating()));
  });

  it("rater blocked the rated walker also denies rating", async () => {
    await seedRatingSetup();
    await seed(["profiles", AAA, "blocked", BBB], {
      createdAt: Timestamp.now(),
    });
    await assertFails(setDoc(
      doc(db(AAA), "profiles", BBB, "ratings", `${AAA}_req-rate`), rating()));
  });

  it("list reads capped at limit 50; collection-group capped too", async () => {
    await seedRatingSetup();
    await assertSucceeds(setDoc(
      doc(db(AAA), "profiles", BBB, "ratings", `${AAA}_req-rate`), rating()));
    await assertSucceeds(getDocs(query(
      collection(db(CCC), "profiles", BBB, "ratings"), limit(50))));
    await assertFails(getDocs(query(
      collection(db(CCC), "profiles", BBB, "ratings"), limit(51))));
    await assertFails(getDocs(
      collection(db(CCC), "profiles", BBB, "ratings")));
    await assertSucceeds(getDocs(query(
      collectionGroup(db(AAA), "ratings"),
      where("raterUid", "==", AAA), limit(50))));
    await assertFails(getDocs(query(
      collectionGroup(db(AAA), "ratings"),
      where("raterUid", "==", AAA), limit(51))));
  });

  it("rater and profile owner can delete; outsider cannot", async () => {
    await seedRatingSetup();
    const path = ["profiles", BBB, "ratings", `${AAA}_req-rate`];
    await seed(path, { ...rating(), createdAt: Timestamp.now() });
    await assertFails(deleteDoc(doc(db(CCC), ...path)));
    await assertSucceeds(deleteDoc(doc(db(AAA), ...path)));
    await seed(path, { ...rating(), createdAt: Timestamp.now() });
    await assertSucceeds(deleteDoc(doc(db(BBB), ...path)));
  });

  it("rating comment report verified once; forgery denied", async () => {
    await seedRatingSetup();
    await seed(["profiles", BBB, "ratings", `${AAA}_req-rate`],
      { ...rating(), createdAt: Timestamp.now() });
    const report = {
      reporterUid: CCC, reportedUid: AAA,
      requestId: `${BBB}/${AAA}_req-rate`, contextType: "rating",
      reason: "harassment", createdAt: serverTimestamp(),
    };
    await assertSucceeds(setDoc(
      doc(db(CCC), "reports", `${CCC}_rating_${BBB}_${AAA}_req-rate`),
      report));
    await assertFails(setDoc(
      doc(db(CCC), "reports", `${CCC}_rating_${BBB}_${AAA}_req-rate`),
      report));
    // Wrong reported author is denied.
    await assertFails(setDoc(
      doc(db(BBB), "reports", `${BBB}_rating_${BBB}_${AAA}_req-rate`),
      { ...report, reporterUid: BBB, reportedUid: CCC }));
  });
});

describe("direct report", () => {
  it("participant reports other once; forgery denied", async () => {
    await seed(["directChats", CHAT], { participantUids: [AAA, BBB] });
    const report = {
      reporterUid: AAA,
      reportedUid: BBB,
      requestId: CHAT,
      contextType: "direct",
      reason: "spam",
      createdAt: serverTimestamp(),
    };
    await assertSucceeds(
      setDoc(doc(db(AAA), "reports", `${AAA}_direct_${CHAT}`), report)
    );
    // Duplicate is an update: denied.
    await assertFails(
      setDoc(doc(db(AAA), "reports", `${AAA}_direct_${CHAT}`), report)
    );
    await assertFails(
      setDoc(doc(db(CCC), "reports", `${CCC}_direct_${CHAT}`), {
        ...report,
        reporterUid: CCC,
      })
    );
  });
});

function liveDoc(overrides = {}) {
  const expiresAt = Timestamp.fromMillis(Date.now() + 35 * 60 * 1000);
  return {
    latitude: 30.04,
    longitude: 31.2,
    accuracyM: 12,
    updatedAt: serverTimestamp(),
    expiresAt,
    deleteAt: expiresAt,
    ...overrides,
  };
}

async function seedAccepted(overrides = {}) {
  await seed(["walkRequests", "req1"], {
    creatorUid: AAA,
    accepterUid: BBB,
    status: "ACCEPTED",
    kind: "NOW",
    durationMin: 45,
    plannedAt: null,
    ...overrides,
  });
}

describe("live locations", () => {
  it("non-existent partner doc reads empty for participant only", async () => {
    await seedAccepted();
    // Partner has not started sharing yet: the single-doc listener
    // must get an empty snapshot, not a permission error.
    const partnerPath = ["walkRequests", "req1", "liveLocations", BBB];
    const snap = await assertSucceeds(getDoc(doc(db(AAA), ...partnerPath)));
    if (snap.exists()) throw new Error("expected non-existent snapshot");
    // Outsider cannot probe existence; non-participant uid denied
    // even for a participant caller.
    await assertFails(getDoc(doc(db(CCC), ...partnerPath)));
    await assertFails(
      getDoc(doc(db(AAA), "walkRequests", "req1", "liveLocations", CCC))
    );
    // Once the partner shares, the same doc reads normally.
    await assertSucceeds(setDoc(doc(db(BBB), ...partnerPath), liveDoc()));
    await assertSucceeds(getDoc(doc(db(AAA), ...partnerPath)));
  });

  it("own doc write + partner read; outsider and other-doc denied", async () => {
    await seedAccepted();
    const path = ["walkRequests", "req1", "liveLocations", AAA];
    await assertSucceeds(setDoc(doc(db(AAA), ...path), liveDoc()));
    await assertSucceeds(getDoc(doc(db(BBB), ...path)));
    await assertFails(getDoc(doc(db(CCC), ...path)));
    await assertFails(setDoc(doc(db(BBB), ...path), liveDoc()));
  });

  it("accuracy, expiry, extra fields, terminal and planned-early denied", async () => {
    await seedAccepted();
    const path = ["walkRequests", "req1", "liveLocations", AAA];
    await assertFails(
      setDoc(doc(db(AAA), ...path), liveDoc({ accuracyM: 101 }))
    );
    const far = Timestamp.fromMillis(Date.now() + 2 * 60 * 60 * 1000);
    await assertFails(
      setDoc(
        doc(db(AAA), ...path),
        liveDoc({ expiresAt: far, deleteAt: far })
      )
    );
    await assertFails(
      setDoc(doc(db(AAA), ...path), liveDoc({ history: [] }))
    );
    await seedAccepted({ status: "COMPLETED" });
    await assertFails(setDoc(doc(db(AAA), ...path), liveDoc()));
    await seedAccepted({
      kind: "PLANNED",
      plannedAt: Timestamp.fromMillis(
        Date.now() + 24 * 60 * 60 * 1000
      ),
    });
    await assertFails(setDoc(doc(db(AAA), ...path), liveDoc()));
  });

  it("read denied once doc expired or request no longer ACCEPTED", async () => {
    await seedAccepted();
    const path = ["walkRequests", "req1", "liveLocations", AAA];
    await assertSucceeds(setDoc(doc(db(AAA), ...path), liveDoc()));
    await assertSucceeds(getDoc(doc(db(BBB), ...path)));
    // Leftover expired doc (failed delete / TTL pending): unreadable.
    const past = Timestamp.fromMillis(Date.now() - 60 * 1000);
    await seed(path, {
      latitude: 30.04, longitude: 31.2, accuracyM: 12,
      updatedAt: past, expiresAt: past, deleteAt: past,
    });
    await assertFails(getDoc(doc(db(BBB), ...path)));
    await assertFails(getDoc(doc(db(AAA), ...path)));
    // Fresh doc but walk ended: unreadable for both participants,
    // owner delete cleanup still works.
    await seed(path, {
      latitude: 30.04, longitude: 31.2, accuracyM: 12,
      updatedAt: Timestamp.now(),
      expiresAt: Timestamp.fromMillis(Date.now() + 35 * 60 * 1000),
      deleteAt: Timestamp.fromMillis(Date.now() + 35 * 60 * 1000),
    });
    for (const status of ["COMPLETED", "CANCELLED", "EXPIRED", "OPEN"]) {
      await seedAccepted({ status });
      await assertFails(getDoc(doc(db(BBB), ...path)));
    }
    await assertSucceeds(deleteDoc(doc(db(AAA), ...path)));
  });

  it("listing live locations is denied; single-doc read only", async () => {
    await seedAccepted();
    const path = ["walkRequests", "req1", "liveLocations", AAA];
    await assertSucceeds(setDoc(doc(db(AAA), ...path), liveDoc()));
    // The app reads only liveLocations/{partnerUid} as a single
    // document. Collection listing stays denied (the expiresAt >
    // request.time rule cannot be proven from a query filter), so
    // exact locations cannot be enumerated.
    await assertSucceeds(getDoc(doc(db(BBB), ...path)));
    const col = collection(db(BBB), "walkRequests", "req1", "liveLocations");
    await assertFails(
      getDocs(query(col, where("expiresAt", ">", Timestamp.now())))
    );
    await assertFails(getDocs(col));
  });

  it("block denies read/write but owner delete still cleans up", async () => {
    await seedAccepted();
    const path = ["walkRequests", "req1", "liveLocations", AAA];
    await assertSucceeds(setDoc(doc(db(AAA), ...path), liveDoc()));
    await seed(["profiles", BBB, "blocked", AAA], {
      createdAt: Timestamp.now(),
    });
    await assertFails(getDoc(doc(db(BBB), ...path)));
    await assertFails(setDoc(doc(db(AAA), ...path), liveDoc()));
    await assertSucceeds(deleteDoc(doc(db(AAA), ...path)));
  });
});

describe("leaderboard ranking", () => {
  const row = (overrides = {}) => ({
    name: "Mahmoud",
    city: "Cairo",
    avatarIndex: -1,
    level: 3,
    dayKey: "2026-12-15",
    dailySteps: 8000,
    weekKey: "2026-12-12",
    weeklySteps: 30000,
    monthKey: "2026-12",
    monthlySteps: 90000,
    updatedAt: serverTimestamp(),
    ...overrides,
  });

  it("owner joins, others read capped list, owner leaves", async () => {
    await assertSucceeds(setDoc(doc(db(AAA), "leaderboard", AAA), row()));
    await assertSucceeds(getDoc(doc(db(BBB), "leaderboard", AAA)));
    await assertSucceeds(
      getDocs(query(collection(db(BBB), "leaderboard"), limit(50)))
    );
    await assertFails(getDocs(collection(db(BBB), "leaderboard")));
    await assertFails(deleteDoc(doc(db(BBB), "leaderboard", AAA)));
    await assertSucceeds(deleteDoc(doc(db(AAA), "leaderboard", AAA)));
  });

  it("cannot write another user's row or absurd steps", async () => {
    await assertFails(setDoc(doc(db(BBB), "leaderboard", AAA), row()));
    await assertFails(
      setDoc(doc(db(AAA), "leaderboard", AAA), row({ dailySteps: 999999 }))
    );
    await assertFails(
      setDoc(doc(db(AAA), "leaderboard", AAA), row({ dayKey: "today" }))
    );
  });
});
